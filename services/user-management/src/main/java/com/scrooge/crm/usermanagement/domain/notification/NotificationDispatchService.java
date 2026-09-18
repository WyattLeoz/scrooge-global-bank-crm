package com.scrooge.crm.usermanagement.domain.notification;

import com.scrooge.crm.usermanagement.domain.*;

import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeCodes;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequest;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequestRepository;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeStatus;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Claims notifications in short transactions and calls the notifier with no transaction open. */
@Service
public class NotificationDispatchService {
    private final NotificationClaimService claims;
    private final EmailChangeRequestRepository requests;
    private final EmailChangeCodes codes;
    private final NotificationPort notifier;
    private final Clock clock;

    public NotificationDispatchService(NotificationClaimService claims, EmailChangeRequestRepository requests,
            EmailChangeCodes codes, NotificationPort notifier, Clock clock) {
        this.claims = claims;
        this.requests = requests;
        this.codes = codes;
        this.notifier = notifier;
        this.clock = clock;
    }

    public void dispatchBatch() {
        claims.recoverStaleClaims();
        String token = UUID.randomUUID().toString();
        List<NotificationOutbox> batch = claims.claimBatch(token);
        for (NotificationOutbox row : batch) {
            dispatch(row, token);
        }
    }

    private void dispatch(NotificationOutbox row, String token) {
        EmailChangeRequest request = requests.findById(row.emailChangeRequestId()).orElse(null);
        Instant now = clock.instant();
        NotificationResult result = switch (row.notificationType()) {
            case EMAIL_CHANGE_CODE -> sendCode(request, now, row, token);
            case EMAIL_CHANGED_NOTICE -> sendChangedNotice(request, row, token);
        };
        if (result == null) {
            return;
        }
        claims.settle(row.id(), token, result);
    }

    private NotificationResult sendCode(EmailChangeRequest request, Instant now, NotificationOutbox row, String token) {
        if (request == null || request.status() != EmailChangeStatus.PENDING || !request.expiresAt().isAfter(now)) {
            claims.supersede(row.id(), token, "REQUEST_NOT_DELIVERABLE");
            return null;
        }
        if (!NotificationKey.codeFor(request.id(), request.expiresAt()).value().equals(row.idempotencyKey())) {
            claims.supersede(row.id(), token, "REQUEST_CODE_REPLACED");
            return null;
        }
        return notifier.sendEmailChangeCode(request.proposedEmail(), codes.codeFor(request.id(), request.expiresAt()), request.expiresAt());
    }

    private NotificationResult sendChangedNotice(EmailChangeRequest request, NotificationOutbox row, String token) {
        if (request == null || request.status() != EmailChangeStatus.COMPLETED || request.previousEmail() == null) {
            claims.supersede(row.id(), token, "REQUEST_NOT_DELIVERABLE");
            return null;
        }
        return notifier.sendEmailChangedNotice(request.previousEmail(), request.updatedAt());
    }
}
