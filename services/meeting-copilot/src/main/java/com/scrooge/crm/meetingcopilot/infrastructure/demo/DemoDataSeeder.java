package com.scrooge.crm.meetingcopilot.infrastructure.demo;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingRepository;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionDirection;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary;
import com.scrooge.crm.meetingcopilot.infrastructure.bank.InMemoryTransactionQueryAdapter;
import com.scrooge.crm.meetingcopilot.infrastructure.crm.InMemoryClientDirectoryAdapter;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Fills this service's own stub adapters with one realistic demo meeting
 * (Amelia Tan / agent Maya Lim) on startup, active only under the
 * {@code local} Spring profile ({@code run-local.ps1}) - never in tests or
 * CI, where these adapters start empty on purpose.
 *
 * <p>Client Service (a real {@code ClientDirectoryPort}/{@code
 * AgentClientAccessPort} adapter over {@code client-management}) is not yet
 * wired into this service - see {@link InMemoryClientDirectoryAdapter}'s
 * Javadoc. Until then, a demo run against an empty {@code meeting} table and
 * empty in-memory maps has nothing to show; this seeder is what makes the
 * chat loop, citations, and document generation demonstrable end to end
 * without a live CRM integration.
 *
 * <p>The meeting ID is fixed so re-running {@code run-local.ps1} against the
 * same persisted Postgres upserts the same row instead of accumulating
 * duplicates; {@code scheduledStart} is recomputed relative to {@link Clock}
 * each run so the meeting always appears in {@code GET /meetings}' "upcoming"
 * filter regardless of when the app is started.
 */
@Component
@Profile("local")
public class DemoDataSeeder implements CommandLineRunner {

    /** Maya Lim, the demo Agent - matches the Precision Ledger design context's sample content. */
    public static final UUID AGENT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    /** Amelia Tan, the demo client. */
    public static final UUID CLIENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID MEETING_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");

    private final Clock clock;
    private final MeetingRepository meetings;
    private final InMemoryClientDirectoryAdapter clientDirectory;
    private final InMemoryTransactionQueryAdapter transactions;

    public DemoDataSeeder(
            Clock clock, MeetingRepository meetings,
            InMemoryClientDirectoryAdapter clientDirectory, InMemoryTransactionQueryAdapter transactions) {
        this.clock = clock;
        this.meetings = meetings;
        this.clientDirectory = clientDirectory;
        this.transactions = transactions;
    }

    @Override
    public void run(String... args) {
        Instant now = clock.instant();
        Instant meetingStart = now.plus(Duration.ofDays(1));
        Instant meetingEnd = meetingStart.plus(Duration.ofHours(1));

        meetings.save(Meeting.schedule(
                MEETING_ID, AGENT_ID, CLIENT_ID, "Quarterly review - Amelia Tan",
                meetingStart, meetingEnd, MeetingOrigin.CRM, null, now));

        clientDirectory.seed(CLIENT_ID, List.of(
                new ContextCandidate(SourceKind.CRM_PROFILE, "profile-amelia-tan", now.minus(Duration.ofDays(30)),
                        "Amelia Tan, existing client with a moderate-risk investment profile."),
                new ContextCandidate(SourceKind.CRM_GOAL, "goal-1", now.minus(Duration.ofDays(2)),
                        "She has been asking about increasing her investment allocation."),
                new ContextCandidate(SourceKind.CRM_DOCUMENT_STATUS, "doc-status-1", now.minus(Duration.ofDays(3)),
                        "There is an outstanding document: proof of address not yet received.")));

        transactions.seed(CLIENT_ID, List.of(new TransactionSummary(
                UUID.fromString("44444444-4444-4444-8444-444444444444"), TransactionDirection.DEBIT,
                new BigDecimal("15000.00"), "SGD", now.minus(Duration.ofDays(1)),
                "Large outbound transfer")));
    }
}
