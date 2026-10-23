package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.account.ClientAccountCoordinationPort;
import com.scrooge.crm.clientmanagement.domain.client.ClientEligibilityDecision;
import com.scrooge.crm.clientmanagement.domain.client.ClientEligibilityEvaluator;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycleReservation;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.ClientReservationService;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecision;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccountAccessEvaluator;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Local implementation of {@link ClientAccountCoordinationPort}. Account operations now resolve
 * client eligibility, lifecycle reservations, and client-scoped authorization against Client
 * Management's own repositories and services instead of calling Account Management's former
 * {@code ClientCoordinationPort} partner service.
 *
 * <p>
 * The reason vocabulary ({@code CLIENT_NOT_FOUND}, {@code ENTITY_MISMATCH}, {@code OWNERSHIP_MISMATCH},
 * {@code CLIENT_DELETED}, {@code CLIENT_INACTIVE}, {@code CLIENT_UNVERIFIED}) matches the frozen
 * internal eligibility contract so ported Account behavior is unchanged.
 */
@Component
public class LocalClientAccountCoordinationAdapter implements ClientAccountCoordinationPort {

    static final int ACCOUNT_CREATION_LEASE_SECONDS = 30;

    private final ClientRepository clients;
    private final ClientReservationService reservations;
    private final AuthorizationAuditRecorder auditRecorder;
    private final Clock clock;

    public LocalClientAccountCoordinationAdapter(
        ClientRepository clients,
        ClientReservationService reservations,
        AuthorizationAuditRecorder auditRecorder,
        Clock clock
    ) {
        this.clients = clients;
        this.reservations = reservations;
        this.auditRecorder = auditRecorder;
        this.clock = clock;
    }

    @Override
    public Eligibility checkEligibility(
        UUID clientId,
        String requestingActorId,
        String legalEntityId,
        String correlationId
    ) {
        ClientEligibilityDecision decision = ClientEligibilityEvaluator.evaluate(
            clients.findByClientId(clientId),
            clientId,
            requestingActorId,
            legalEntityId,
            clock.instant()
        );
        if (!decision.eligible()) {
            auditRecorder.record(
                requestingActorId,
                correlationId,
                AuthorizationAuditOutcome.DENIED,
                decision.reason()
            );
        }
        return new Eligibility(decision.eligible(), decision.reason());
    }

    @Override
    public Reservation acquireReservation(
        UUID clientId,
        String requestingActorId,
        String legalEntityId,
        String idempotencyKey,
        String correlationId
    ) {
        ClientLifecycleReservation reservation = reservations.acquireReservation(
            clientId,
            requestingActorId,
            legalEntityId,
            ACCOUNT_CREATION_LEASE_SECONDS,
            idempotencyKey
        );
        return new Reservation(reservation.reservationId(), reservation.status().name(), reservation.expiresAt());
    }

    @Override
    public void releaseReservation(UUID reservationId, String reason, String correlationId) {
        reservations.releaseReservation(reservationId, reason);
    }

    @Override
    public void authorizeRead(UUID clientId, Actor actor,
                              String correlationId) {
        ClientAccessDecision decision = ClientAccountAccessEvaluator.evaluate(clients, clientId,
            actor.userId().toString(), actor.legalEntityId(), actor.role(), ClientAccessAction.READ_ACCOUNTS, clock.instant());
        requireAllowed(decision, actor.userId().toString(), correlationId);
    }

    @Override
    public void authorize(
        UUID clientId,
        String requestingActorId,
        String legalEntityId,
        ClientAccessAction action,
        String correlationId
    ) {
        ClientAccessDecision decision = ClientAccountAccessEvaluator.evaluate(
            clients,
            clientId,
            requestingActorId,
            legalEntityId,
            action,
            clock.instant()
        );
        requireAllowed(decision, requestingActorId, correlationId);
    }

    private void requireAllowed(ClientAccessDecision decision, String requestingActorId, String correlationId) {
        if (!decision.allowed()) {
            auditRecorder.record(
                requestingActorId,
                correlationId,
                AuthorizationAuditOutcome.DENIED,
                decision.reason()
            );
            // Account operations expose the frozen Account problem vocabulary: an inaccessible
            // client is reported as an unavailable account resource, indistinguishable from an
            // absent account, rather than the Client Management client-not-found representation.
            throw DomainException.accountClientNotFound();
        }
    }
}
