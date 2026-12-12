package com.scrooge.crm.meetingcopilot.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.meetingcopilot.domain.context.ContextBudget;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.ContextSelectionPolicy;
import com.scrooge.crm.meetingcopilot.domain.context.SelectedContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

/**
 * The defaults the service ships with, read from the real {@code src/main/resources/application.yml} (the test
 * classpath has its own file, which would hide them) and bound through an empty environment so a developer's own
 * {@code CRM_COPILOT_*} variables cannot change the answer.
 */
class CopilotPropertiesDefaultsTest {

    private static CopilotProperties shipped() throws IOException {
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addLast(
                new YamlPropertySourceLoader().load("main", new FileSystemResource("src/main/resources/application.yml")).get(0));
        return Binder.get(environment).bind("crm.copilot", CopilotProperties.class).get();
    }

    @Test
    void theShippedWindowLooksNinetyDaysBackAndTwoWeeksAheadSoNextWeeksMeetingIsFound() throws IOException {
        CopilotProperties bound = shipped();

        assertThat(bound.relevanceLookback()).isEqualTo(Duration.ofDays(90));
        // Was 2 days, which left a meeting the following Monday outside the window whenever prep was opened on the Saturday.
        assertThat(bound.relevanceLookahead()).isEqualTo(Duration.ofDays(14));
    }

    @Test
    void theShippedBudgetIsFifteenItemsAndFortyThousandCharacters() throws IOException {
        // 12 and 20000 before Zoom: +3 for the meetings one search_zoom call can add, and room for their transcripts.
        assertThat(shipped().maxItems()).isEqualTo(15);
        assertThat(shipped().maxCharacters()).isEqualTo(40_000);
    }

    @Test
    void aTurnThatReadsZoomKeepsTheCrmRecordsAndBothTranscriptsUnderTheShippedBudgetAndWouldNotUnderTheOldOne() throws IOException {
        CopilotProperties bound = shipped();
        ContextBudget shipped = new ContextBudget(bound.relevanceLookback(), bound.relevanceLookahead(), bound.maxItems(), bound.maxCharacters());
        ContextBudget before = new ContextBudget(bound.relevanceLookback(), bound.relevanceLookahead(), 12, 20_000);
        Instant now = Instant.parse("2026-10-16T06:00:00Z");

        // The CRM at its own caps (profile, two accounts, ten activity events) and two transcripts at their cap (~6100).
        List<ContextCandidate> pool = new ArrayList<>();
        pool.add(new ContextCandidate(SourceKind.CRM_PROFILE, "client/1", now, "Profile of the client. " + "p".repeat(300), "Client profile", null));
        for (int i = 0; i < 2; i++) {
            pool.add(new ContextCandidate(SourceKind.CRM_PROFILE, "account/" + i, now, "Account number " + i + ". " + "a".repeat(200), "Account", null));
        }
        for (int i = 0; i < 10; i++) {
            pool.add(new ContextCandidate(SourceKind.CRM_INTERACTION, "activity/" + i, now.minus(Duration.ofDays(1 + i)),
                    "Activity event " + i + ". " + "e".repeat(150), "Activity", null));
        }
        for (int i = 0; i < 2; i++) {
            pool.add(new ContextCandidate(SourceKind.ZOOM_MEETING_NOTE, "zoom/" + i, now.minus(Duration.ofDays(3 + i)),
                    "Transcript " + i + ". " + "word ".repeat(1200), "Meeting", null));
        }

        List<SelectedContextItem> kept = new ContextSelectionPolicy().select(pool, now, shipped);
        assertThat(kept).hasSize(15);
        assertThat(kept).extracting(SelectedContextItem::sourceKind).contains(SourceKind.ZOOM_MEETING_NOTE);
        assertThat(kept.stream().filter(item -> item.sourceKind() == SourceKind.ZOOM_MEETING_NOTE)).hasSize(2);
        assertThat(kept.stream().mapToInt(item -> item.content().length()).sum()).isLessThanOrEqualTo(shipped.maxCharacters());

        // DENY: the budget before Zoom cuts the same pool short, which is why it was raised.
        assertThat(new ContextSelectionPolicy().select(pool, now, before)).hasSizeLessThan(15);
    }
}
