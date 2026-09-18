package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The identity-command state machine, without a database. {@code IdentityCommandDispatchIT} covers the SQL. */
class IdentityCommandOutboxTest {

    private static final Instant NOW = Instant.parse("2026-09-15T02:00:00Z");
    private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final IdentityCommandPolicy POLICY = new IdentityCommandPolicy(
            10, Duration.ofSeconds(30), Duration.ofMinutes(15), 5, Duration.ofMinutes(2));

    private static IdentityCommandOutbox pending() {
        return IdentityCommandOutbox.pending(USER, IdentityCommandType.CREATE_USER,
                IdentityCommandKey.once(IdentityCommandType.CREATE_USER, USER), 1, NOW);
    }

    @Test
    void aCommandCarriesItsPlaceInItsUsersCommitOrder() {
        assertThat(pending().userSequence()).isEqualTo(1);
        assertThatIllegalArgumentException().isThrownBy(() -> IdentityCommandOutbox.pending(USER,
                IdentityCommandType.CREATE_USER, IdentityCommandKey.once(IdentityCommandType.CREATE_USER, USER), 0, NOW));
    }

    private static IdentityCommandOutbox claimed() {
        IdentityCommandOutbox command = pending();
        command.claim("dispatcher-1", NOW);
        return command;
    }

    @Test
    void aNewCommandIsDispatchableTheMomentItCommits() {
        IdentityCommandOutbox command = pending();

        assertThat(command.id()).isNotNull();
        assertThat(command.userId()).isEqualTo(USER);
        assertThat(command.commandType()).isEqualTo(IdentityCommandType.CREATE_USER);
        assertThat(command.idempotencyKey()).isEqualTo(IdentityCommandKey.once(IdentityCommandType.CREATE_USER, USER).value());
        assertThat(command.status()).isEqualTo(IdentityCommandStatus.PENDING);
        assertThat(command.attemptCount()).isZero();
        assertThat(command.nextAttemptAt()).isEqualTo(NOW);
        assertThat(command.createdAt()).isEqualTo(NOW);
    }

    @Test
    void claimingCountsTheAttemptAndRecordsWhoHoldsIt() {
        IdentityCommandOutbox command = claimed();

        assertThat(command.status()).isEqualTo(IdentityCommandStatus.CLAIMED);
        assertThat(command.attemptCount()).isEqualTo(1);
        assertThat(command.claimedBy()).isEqualTo("dispatcher-1");
        assertThat(command.claimedAt()).isEqualTo(NOW);
    }

    @Test
    void aCompletedCommandReleasesItsClaim() {
        IdentityCommandOutbox command = claimed();

        command.complete(NOW.plusSeconds(1));

        assertThat(command.status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(command.completedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(command.lastError()).isNull();
        assertThat(command.claimedBy()).isNull();
        assertThat(command.claimedAt()).isNull();
    }

    @Test
    void aSupersededCommandCompletesWithTheReasonRecorded() {
        IdentityCommandOutbox command = claimed();

        command.supersede("SUPERSEDED_BY_CRM_STATE", NOW);

        assertThat(command.status()).isEqualTo(IdentityCommandStatus.COMPLETED);
        assertThat(command.completedAt()).isEqualTo(NOW);
        assertThat(command.lastError()).isEqualTo("SUPERSEDED_BY_CRM_STATE");
        assertThat(command.claimedBy()).isNull();
    }

    @Test
    void aTransientFailureReturnsToPendingWithBackoffAndNeverFails() {
        IdentityCommandOutbox command = pending();
        for (int attempt = 1; attempt <= 50; attempt++) {
            command.claim("dispatcher-1", NOW);
            command.retryLater(POLICY, "PROVIDER_UNREACHABLE", NOW);
        }

        assertThat(command.status()).isEqualTo(IdentityCommandStatus.PENDING);
        assertThat(command.attemptCount()).isEqualTo(50);
        assertThat(command.nextAttemptAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(command.lastError()).isEqualTo("PROVIDER_UNREACHABLE");
        assertThat(command.failedAt()).isNull();
        assertThat(command.claimedBy()).isNull();
    }

    @Test
    void aTerminalFailureIsRetainedWithItsCode() {
        IdentityCommandOutbox command = claimed();

        command.fail("PROFILE_MISSING", NOW);

        assertThat(command.status()).isEqualTo(IdentityCommandStatus.FAILED);
        assertThat(command.failedAt()).isEqualTo(NOW);
        assertThat(command.lastError()).isEqualTo("PROFILE_MISSING");
        assertThat(command.completedAt()).isNull();
        assertThat(command.claimedBy()).isNull();
    }

    @Test
    void onlyAClaimedCommandCanBeSettled() {
        for (Consumer<IdentityCommandOutbox> settle : settlements()) {
            assertThatIllegalStateException().isThrownBy(() -> settle.accept(pending()));
        }
    }

    @Test
    void aSettledCommandCannotBeClaimedOrSettledAgain() {
        IdentityCommandOutbox completed = claimed();
        completed.complete(NOW);
        IdentityCommandOutbox failed = claimed();
        failed.fail("REJECTED", NOW);
        IdentityCommandOutbox alreadyClaimed = claimed();

        for (IdentityCommandOutbox command : new IdentityCommandOutbox[] {completed, failed, alreadyClaimed}) {
            assertThatIllegalStateException().isThrownBy(() -> command.claim("dispatcher-2", NOW));
        }
        for (Consumer<IdentityCommandOutbox> settle : settlements()) {
            assertThatIllegalStateException().isThrownBy(() -> settle.accept(completed));
            assertThatIllegalStateException().isThrownBy(() -> settle.accept(failed));
        }
    }

    @Test
    void aClaimTokenMustFitItsColumn() {
        assertThatIllegalArgumentException().isThrownBy(() -> pending().claim(" ", NOW));
        assertThatIllegalArgumentException().isThrownBy(() -> pending().claim("t".repeat(65), NOW));
    }

    @Test
    void anOverlongFailureCodeIsTruncatedToItsColumn() {
        IdentityCommandOutbox command = claimed();

        command.fail("X".repeat(300), NOW);

        assertThat(command.lastError()).hasSize(IdentityCommandOutbox.MAX_LAST_ERROR_LENGTH);
    }

    private static Consumer<IdentityCommandOutbox>[] settlements() {
        @SuppressWarnings("unchecked")
        Consumer<IdentityCommandOutbox>[] settlements = new Consumer[] {
                (Consumer<IdentityCommandOutbox>) command -> command.complete(NOW),
                (Consumer<IdentityCommandOutbox>) command -> command.supersede("SUPERSEDED_BY_CRM_STATE", NOW),
                (Consumer<IdentityCommandOutbox>) command -> command.retryLater(POLICY, "PROVIDER_UNREACHABLE", NOW),
                (Consumer<IdentityCommandOutbox>) command -> command.fail("REJECTED", NOW)};
        return settlements;
    }
}
