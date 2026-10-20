package com.scrooge.crm.usermanagement.integration;

import static com.scrooge.crm.usermanagement.integration.AuditDispatchTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.scrooge.crm.usermanagement.domain.emailchange.CurrentEmailChangeService;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeCodes;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequest;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequestRepository;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequestService;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeStatus;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeVerificationService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider;
import com.scrooge.crm.usermanagement.domain.notification.NotificationDispatchService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutboxRepository;
import com.scrooge.crm.usermanagement.domain.notification.NotificationStatus;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Full verified-email-change workflow against PostgreSQL. Cognito, SES and the
 * verification secret are explicit fakes, so this proves local ordering and
 * settlement, not live AWS behaviour.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import({AuditDispatchTestConfiguration.class, IdentityDispatchTestConfiguration.class, EmailChangeTestConfiguration.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
class EmailChangeWorkflowIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private final EmailChangeRequestService requests;
    private final CurrentEmailChangeService currentRequests;
    private final EmailChangeVerificationService verifications;
    private final IdentityCommandDispatchService identityDispatch;
    private final NotificationDispatchService notificationDispatch;
    private final EmailChangeCodes codes;
    private final CrmUserRepository users;
    private final CrmSessionRepository sessions;
    private final EmailChangeRequestRepository changeRequests;
    private final CrmEmailReservationRepository reservations;
    private final NotificationOutboxRepository notifications;
    private final InMemoryIdentityProvider provider;
    private final EmailChangeTestConfiguration.RecordingNotificationPort notifier;
    private final TransactionTemplate transactions;

    EmailChangeWorkflowIT(CurrentEmailChangeService currentRequests, EmailChangeRequestService requests, EmailChangeVerificationService verifications,
            IdentityCommandDispatchService identityDispatch, NotificationDispatchService notificationDispatch,
            EmailChangeCodes codes, CrmUserRepository users, CrmSessionRepository sessions,
            EmailChangeRequestRepository changeRequests, CrmEmailReservationRepository reservations,
            NotificationOutboxRepository notifications, InMemoryIdentityProvider provider,
            EmailChangeTestConfiguration.RecordingNotificationPort notifier, PlatformTransactionManager transactionManager) {
        this.requests = requests;
        this.currentRequests = currentRequests;
        this.verifications = verifications;
        this.identityDispatch = identityDispatch;
        this.notificationDispatch = notificationDispatch;
        this.codes = codes;
        this.users = users;
        this.sessions = sessions;
        this.changeRequests = changeRequests;
        this.reservations = reservations;
        this.notifications = notifications;
        this.provider = provider;
        this.notifier = notifier;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Test
    void verificationTerminatesOnlyTheTargetsSessionsThenProviderSettlementChangesTheEmailAndNotifiesTheFormerAddress() {
        UUID adminId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        SessionIdentity adminSession = new SessionIdentity("admin-sub-" + adminId, "admin-family-" + adminId, START);
        SessionIdentity targetSession = new SessionIdentity("target-sub-" + targetId, "target-family-" + targetId, START);
        SessionIdentity otherTargetSession = new SessionIdentity("target-sub-" + targetId, "target-family-2-" + targetId, START);
        String oldEmail = "old-" + targetId + "@example.test";
        String newEmail = "new-" + targetId + "@example.test";
        transactions.executeWithoutResult(status -> {
            CrmUser admin = active(adminId, Role.ADMIN, adminSession.subject(), "admin-" + adminId + "@example.test");
            CrmUser target = active(targetId, Role.AGENT, targetSession.subject(), oldEmail);
            users.save(admin);
            users.save(target);
            sessions.save(CrmSession.open(UUID.randomUUID(), adminId, adminSession, START));
            sessions.save(CrmSession.open(UUID.randomUUID(), targetId, targetSession, START));
            sessions.save(CrmSession.open(UUID.randomUUID(), targetId, otherTargetSession, START));
        });
        Actor actor = new Actor(adminId, Role.ADMIN, adminSession);

        EmailChangeRequest requested = requests.request(actor, targetId, newEmail, "email-change-" + targetId,
                new CorrelationId("email-change-" + targetId));
        String code = codes.codeFor(requested.id(), requested.expiresAt());
        Actor targetActor = new Actor(targetId, Role.AGENT, targetSession);
        assertThat(currentRequests.current(targetActor)).get().extracting(EmailChangeRequest::id).isEqualTo(requested.id());
        assertThat(currentRequests.current(actor)).isEmpty();
        assertThatThrownBy(() -> verifications.verify(adminSession, targetId, requested.id(), code))
                .isInstanceOf(ActorAuthorizationException.class);

        EmailChangeRequest applying = verifications.verify(targetSession, targetId, requested.id(), code);

        assertThat(applying.status()).isEqualTo(EmailChangeStatus.APPLYING);
        assertThat(sessions.findByOriginJti(targetSession.originJti()).orElseThrow().status()).isEqualTo(SessionStatus.TERMINATED);
        assertThat(sessions.findByOriginJti(otherTargetSession.originJti()).orElseThrow().status()).isEqualTo(SessionStatus.TERMINATED);
        assertThat(sessions.findByOriginJti(adminSession.originJti()).orElseThrow().status()).isEqualTo(SessionStatus.ACTIVE);

        provider.holdProfile(targetId, targetSession.subject());
        identityDispatch.dispatchBatch();

        EmailChangeRequest completed = changeRequests.findById(requested.id()).orElseThrow();
        assertThat(completed.status()).isEqualTo(EmailChangeStatus.COMPLETED);
        assertThat(currentRequests.current(targetActor)).isEmpty();
        assertThat(users.findById(targetId).orElseThrow().email()).isEqualTo(newEmail);
        assertThat(reservations.findById(newEmail).orElseThrow().pendingRequestId()).isNull();
        assertThat(notifications.findAll()).anySatisfy(row -> assertThat(row.status()).isEqualTo(NotificationStatus.PENDING));

        notificationDispatch.dispatchBatch();

        assertThat(notifier.changedRecipients()).contains(oldEmail);
    }

    private static CrmUser active(UUID id, Role role, String subject, String email) {
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", email, role, START.minus(Duration.ofDays(1)));
        user.activate(subject, START.minus(Duration.ofHours(23)));
        return user;
    }
}
