package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import com.scrooge.crm.engagementoutreach.domain.attempt.AttemptSource;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactAttempt;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactAttemptRepository;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallback;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallbackRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosure;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.config.DemoProperties;
import com.scrooge.crm.engagementoutreach.infrastructure.config.ModeProperties;
import com.scrooge.crm.engagementoutreach.infrastructure.config.OutreachMode;
import com.scrooge.crm.engagementoutreach.infrastructure.scope.ConfiguredOutreachEntity;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Loads the demo seed in demo mode when {@code crm.outreach.demo.seed-on-startup} is on. Every
 * time is shifted by (today - anchor) whole days, so the demo looks the same whenever it runs.
 * Rows are inserted by their fixed UUIDs only if missing, so loading twice changes nothing.
 */
@Component
public class DemoSeedLoader {

    private static final Logger LOG = LoggerFactory.getLogger(DemoSeedLoader.class);

    private final ModeProperties mode;
    private final DemoProperties demo;
    private final BusinessCalendar calendar;
    private final TransactionTemplate transaction;
    private final EntityManager entityManager;
    private final ContactAttemptRepository attempts;
    private final ClientClosureRepository closures;
    private final ScheduledCallbackRepository callbacks;

    public DemoSeedLoader(ModeProperties mode, DemoProperties demo, BusinessCalendar calendar,
            TransactionTemplate transaction, EntityManager entityManager, ContactAttemptRepository attempts,
            ClientClosureRepository closures, ScheduledCallbackRepository callbacks) {
        this.mode = mode;
        this.demo = demo;
        this.calendar = calendar;
        this.transaction = transaction;
        this.entityManager = entityManager;
        this.attempts = attempts;
        this.closures = closures;
        this.callbacks = callbacks;
    }

    @EventListener(ApplicationReadyEvent.class)
    void loadOnStartup() {
        if (mode.mode() == OutreachMode.DEMO && demo.seedOnStartup()) {
            load();
        }
    }

    /** Loads the committed fixture. Safe to call repeatedly. */
    public LoadReport load() {
        SeedFixture fixture = SeedFixture.read();
        Shift shift = new Shift(ChronoUnit.DAYS.between(fixture.anchor(), calendar.today()));
        LoadReport report = transaction.execute(status -> insert(fixture, shift));
        LOG.info("Demo seed loaded: {} (dates shifted by {} days)", report, shift.days());
        return report;
    }

    private LoadReport insert(SeedFixture fixture, Shift shift) {
        String entity = ConfiguredOutreachEntity.DEMO_ENTITY;
        int newAttempts = insertMissing(attempts, fixture.attempts(), SeedFixture.Attempt::attemptId, a -> {
            Instant occurredAt = shift.instant(a.occurredAt());
            return new ContactAttempt(a.attemptId(), a.clientId(), entity, a.agentId(), a.direction(), a.channel(),
                    a.purpose(), a.outcome(), a.durationSec(), a.notes(), shift.instant(a.callbackAt()), occurredAt,
                    occurredAt, a.agentId(), List.of(), "seed-" + a.attemptId(), AttemptSource.DEMO_SEED);
        });
        // Attempts first: closures and callbacks point at them.
        entityManager.flush();
        int newClosures = insertMissing(closures, fixture.closures(), SeedFixture.Closure::closureId, c ->
                new ClientClosure(c.closureId(), c.clientId(), entity, c.reason(), c.closedBy(),
                        shift.instant(c.closedAt()), c.sourceAttemptId()));
        int newCallbacks = insertMissing(callbacks, fixture.callbacks(), SeedFixture.Callback::callbackId, c ->
                new ScheduledCallback(c.callbackId(), c.clientId(), entity, c.agentId(), shift.instant(c.dueAt()),
                        c.sourceAttemptId(), c.status(), c.resolvedByAttemptId(), shift.instant(c.resolvedAt())));
        entityManager.flush();
        return new LoadReport(fixture.clients().size(), newAttempts, newClosures, newCallbacks);
    }

    /** Persists the rows whose id is not already present; returns how many were new. */
    private <S, E, I> int insertMissing(JpaRepository<E, I> repository, List<S> rows, Function<S, I> id,
            Function<S, E> toEntity) {
        Set<I> existing = new HashSet<>();
        repository.findAllById(rows.stream().map(id).toList()).forEach(entity -> existing.add(idOf(entity)));
        int inserted = 0;
        for (S row : rows) {
            if (!existing.contains(id.apply(row))) {
                entityManager.persist(toEntity.apply(row));
                inserted++;
            }
        }
        return inserted;
    }

    @SuppressWarnings("unchecked")
    private <I> I idOf(Object entity) {
        return (I) entityManager.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(entity);
    }

    /** How many clients the seed names, and how many rows each table gained. */
    public record LoadReport(int clients, int attempts, int closures, int callbacks) {
    }

    /** Moves fixture times from the anchor to today. Whole days, so times of day stay the same. */
    private record Shift(long days) {

        Instant instant(Instant value) {
            return value == null ? null : value.plus(Duration.ofDays(days));
        }
    }
}
