package com.scrooge.crm.usermanagement.domain.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** The page-hidden mark is one conditional statement with the session's own validity predicates. */
class PageHiddenServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-02T12:00:00.123456789Z");
    private static final Instant TRUNCATED = Instant.parse("2026-11-02T12:00:00.123456Z");
    private static final SessionIdentity TOKEN =
            new SessionIdentity("subject-1", "family-1", Instant.parse("2026-11-02T11:00:00.000000999Z"));

    private final CrmSessionRepository sessions = mock(CrmSessionRepository.class);
    private final PageHiddenService service =
            new PageHiddenService(sessions, SessionPolicy.defaults(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void marksAValidSessionAtTheDatabasesPrecision() {
        when(sessions.markPageHidden(any(), any(), any(), any(), any(), any())).thenReturn(1);

        assertThat(service.markPageHidden(TOKEN)).isTrue();

        verify(sessions).markPageHidden("family-1", "subject-1", Instant.parse("2026-11-02T11:00:00Z"), TRUNCATED,
                TRUNCATED.minus(Duration.ofMinutes(30)), TRUNCATED.minus(Duration.ofHours(8)));
    }

    @Test
    void reportsWhenNoValidSessionWasMarked() {
        when(sessions.markPageHidden(any(), any(), any(), any(), any(), any())).thenReturn(0);

        assertThat(service.markPageHidden(TOKEN)).isFalse();
    }
}
