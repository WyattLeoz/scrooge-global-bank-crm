package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.Role;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.notification.NotificationKey;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutbox;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutboxRepository;
import com.scrooge.crm.usermanagement.domain.notification.NotificationType;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Starts a verified email-change request and commits its delivery instruction atomically. */
@Service
public class EmailChangeRequestService {

    private static final long CODE_VALIDITY_SECONDS = 30 * 60;
    private static final long ROOT_FRESHNESS_SECONDS = 5 * 60;

    private final MutationAuthorizationService authorization;
    private final EmailChangeRequestRepository requests;
    private final CrmEmailReservationRepository reservations;
    private final NotificationOutboxRepository notifications;
    private final EmailChangeCodes codes;
    private final AuditAppendService audit;
    private final Clock clock;

    public EmailChangeRequestService(MutationAuthorizationService authorization, EmailChangeRequestRepository requests,
            CrmEmailReservationRepository reservations, NotificationOutboxRepository notifications,
            EmailChangeCodes codes, AuditAppendService audit, Clock clock) {
        this.authorization = authorization;
        this.requests = requests;
        this.reservations = reservations;
        this.notifications = notifications;
        this.codes = codes;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public EmailChangeRequest request(Actor actor, UUID targetId, String email, String requestKey, CorrelationId correlation) {
        AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.REQUEST_EMAIL_CHANGE, targetId);
        CrmUser target = authorized.target();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (authorized.actor().role() == Role.ROOT_ADMIN
                && authorized.actor().id().equals(target.id())
                && !actor.session().authenticatedAt().plusSeconds(ROOT_FRESHNESS_SECONDS).isAfter(now)) {
            throw new ProblemException(Problem.REAUTHENTICATION_REQUIRED);
        }
        if (target.status() != AccountStatus.ACTIVE || target.credentialTransitionId() != null) {
            throw new IllegalStateException("email changes require an active target without a credential transition");
        }
        String normalized = CrmUser.normalizeEmail(email);
        AuditIdempotencyKey auditKey = AuditIdempotencyKey.forRequest(AuditAction.USER_EMAIL_CHANGE_REQUESTED, requestKey);
        var replay = requests.findByUserIdAndInitiationIdempotencyKeyForUpdate(target.id(), auditKey.value());
        if (replay.isPresent()) {
            return replay.get();
        }
        if (normalized.equals(target.emailNormalized())) {
            throw new IllegalArgumentException("email change must use a different address");
        }
        Instant expiresAt = now.plusSeconds(CODE_VALIDITY_SECONDS);
        var current = requests.findCurrentByUserIdForUpdate(target.id());
        if (current.isPresent()) {
            EmailChangeRequest existing = current.get();
            if (existing.status() == EmailChangeStatus.PENDING && existing.expiresAt().isAfter(now)
                    && normalized.equals(existing.proposedEmailNormalized())) {
                String code = codes.codeFor(existing.id(), expiresAt);
                existing.reissue(codes.verificationHash(existing.id(), code), expiresAt, now);
                notifications.saveAndFlush(NotificationOutbox.pending(
                        NotificationType.EMAIL_CHANGE_CODE, existing.id(), NotificationKey.codeFor(existing.id(), expiresAt), now));
                audit.append(auditKey,
                        AuditAction.USER_EMAIL_CHANGE_REQUESTED, AuditOutcome.SUCCEEDED, authorized.actor().id(), target.id(),
                        correlation, AuditPayload.empty());
                return existing;
            }
            if (existing.status() == EmailChangeStatus.PENDING) {
                existing.expire(now);
                releasePendingReservation(existing.id());
            } else {
                throw new IllegalStateException("an email change is already in progress");
            }
        }
        var existingReservation = reservations.findByEmailNormalizedForUpdate(normalized);
        if (existingReservation.isPresent() && existingReservation.get().pendingRequestId() != null) {
            CrmEmailReservation reservation = existingReservation.get();
            requests.findByIdForUpdate(reservation.pendingRequestId())
                    .filter(other -> other.status() == EmailChangeStatus.PENDING && !other.expiresAt().isAfter(now))
                    .ifPresent(other -> {
                        other.expire(now);
                        releasePendingReservation(other.id());
                    });
            existingReservation = reservations.findByEmailNormalizedForUpdate(normalized);
        }
        if (existingReservation.isPresent() && (!existingReservation.get().userId().equals(target.id())
                || existingReservation.get().pendingRequestId() != null)) {
            throw new ProblemException(Problem.EMAIL_UNAVAILABLE);
        }

        UUID requestId = UUID.randomUUID();
        String code = codes.codeFor(requestId, expiresAt);
        EmailChangeRequest request = requests.saveAndFlush(EmailChangeRequest.pending(
                requestId, target.id(), authorized.actor().id(), email, codes.verificationHash(requestId, code), expiresAt, now, auditKey));
        if (existingReservation.isPresent()) {
            existingReservation.get().claimRetainedFor(request.id());
        } else {
            reservations.saveAndFlush(CrmEmailReservation.pending(normalized, target.id(), request.id(), now));
        }
        notifications.saveAndFlush(NotificationOutbox.pending(
                NotificationType.EMAIL_CHANGE_CODE, request.id(), NotificationKey.codeFor(request.id(), expiresAt), now));
        audit.append(auditKey,
                AuditAction.USER_EMAIL_CHANGE_REQUESTED, AuditOutcome.SUCCEEDED, authorized.actor().id(), target.id(),
                correlation, AuditPayload.empty());
        return request;
    }

    private void releasePendingReservation(UUID requestId) {
        reservations.findByPendingRequestIdForUpdate(requestId).ifPresent(reservation -> {
            if (reservation.retainedBeforePending()) {
                reservation.releasePending(requestId);
            } else {
                reservations.delete(reservation);
            }
        });
    }
}
