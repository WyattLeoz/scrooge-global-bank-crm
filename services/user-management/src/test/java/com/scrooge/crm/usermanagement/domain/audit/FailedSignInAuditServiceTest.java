package com.scrooge.crm.usermanagement.domain.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.audit.FailedSignIn.Challenge;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * How a failed sign-in becomes an audit record.
 *
 * <p><b>The repository and append service are Mockito mocks.</b> The idempotent replay against a
 * real outbox is proven in {@code FailedSignInAuditIT}.
 */
class FailedSignInAuditServiceTest {

    private static final Instant AT = Instant.parse("2026-11-02T01:23:45Z");

    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final FailedSignInAuditService service = new FailedSignInAuditService(users, audit);

    private static FailedSignIn signIn(String userName, String riskDecision, Challenge... challenges) {
        return new FailedSignIn("event-1", userName, AT, List.of(challenges), riskDecision);
    }

    private static String reason(String riskDecision, Challenge... challenges) {
        return FailedSignInAuditService.reasonCode(signIn("u", riskDecision, challenges));
    }

    @Test
    void aFailedAttemptOnAKnownUserIsRecordedAgainstThemAtCognitosTime() {
        CrmUser user = CrmUser.invite(UUID.randomUUID(), "Ada", "Lovelace", "ada@example.test", Role.AGENT, AT);
        when(users.findById(user.id())).thenReturn(Optional.of(user));

        FailedSignInAuditService.Result result = service.record(
                signIn(user.id().toString(), "PASS", new Challenge("Password", "Failure")));

        assertThat(result).isEqualTo(FailedSignInAuditService.Result.RECORDED);
        verify(audit).appendOccurredAt(
                eq(AuditIdempotencyKey.forSignInEvent("event-1")),
                eq(AuditAction.LOGIN_FAILED),
                eq(AuditOutcome.FAILED),
                eq(user.id()),
                eq(user.id()),
                eq(AT),
                any(CorrelationId.class),
                eq("PASSWORD_INCORRECT"),
                eq(AuditPayload.empty()));
    }

    @Test
    void anUnknownUserIsDroppedWithoutAnAuditRecord() {
        UUID unknown = UUID.randomUUID();
        when(users.findById(unknown)).thenReturn(Optional.empty());

        assertThat(service.record(signIn(unknown.toString(), null)))
                .isEqualTo(FailedSignInAuditService.Result.UNKNOWN_USER);
        verifyNoInteractions(audit);
    }

    @Test
    void aUsernameThatIsNotACrmUserIdIsDropped() {
        assertThat(service.record(signIn("someone@example.test", null)))
                .isEqualTo(FailedSignInAuditService.Result.UNKNOWN_USER);
        verifyNoInteractions(users, audit);
    }

    @Test
    void anUnusableEventIdIsRefusedBeforeAnythingIsRead() {
        assertThatIllegalArgumentException().isThrownBy(() -> service.record(
                new FailedSignIn("bad id", UUID.randomUUID().toString(), AT, List.of(), null)));
        verifyNoInteractions(users, audit);
    }

    @Test
    void reasonCodesFollowWhatCognitoSaysFailed() {
        assertThat(reason("PASS", new Challenge("Password", "Failure"))).isEqualTo("PASSWORD_INCORRECT");
        assertThat(reason("PASS", new Challenge("Password", "Success"), new Challenge("Mfa", "Failure")))
                .isEqualTo("MFA_CODE_INCORRECT");
        assertThat(reason("PASS", new Challenge("SOFTWARE_TOKEN_MFA", "FAILURE"))).isEqualTo("MFA_CODE_INCORRECT");
        assertThat(reason("Block", new Challenge("Password", "Success"))).isEqualTo("BLOCKED_BY_RISK");
        assertThat(reason("BLOCK")).isEqualTo("BLOCKED_BY_RISK");
        assertThat(reason("PASS", new Challenge("Password", "Success"))).isEqualTo("SIGN_IN_FAILED");
        assertThat(reason(null)).isEqualTo("SIGN_IN_FAILED");
    }

    @Test
    void aWrongPasswordOutranksARiskBlock() {
        assertThat(reason("Block", new Challenge("Password", "Failure"))).isEqualTo("PASSWORD_INCORRECT");
    }
}
