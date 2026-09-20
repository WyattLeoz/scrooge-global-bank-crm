package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthorizationCheckMetricsTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final AuthorizationCheckMetrics metrics = new AuthorizationCheckMetrics(meters);

    @Test
    void recordsBoundedActivityAndDecisionOutcomeTags() {
        metrics.record(SessionActivity.none(), () -> AuthorizationDecision.denied(
                AuthorizationDecision.DenialReason.SESSION_UNKNOWN));
        metrics.record(new SessionActivity(true, true), () -> AuthorizationDecision.granted(
                UUID.randomUUID(), Role.AGENT, AccountStatus.ACTIVE));

        assertThat(meters.find(AuthorizationCheckMetrics.METRIC_NAME)
                .tags("activity", "read", "outcome", "deny").timer().count()).isEqualTo(1);
        assertThat(meters.find(AuthorizationCheckMetrics.METRIC_NAME)
                .tags("activity", "qualifying-write", "outcome", "allow").timer().count()).isEqualTo(1);
    }

    @Test
    void recordsErrorsAndRethrowsThem() {
        assertThatThrownBy(() -> metrics.record(SessionActivity.none(), () -> {
            throw new IllegalStateException("database unavailable");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(meters.find(AuthorizationCheckMetrics.METRIC_NAME)
                .tags("activity", "read", "outcome", "error").timer().count()).isEqualTo(1);
    }
}
