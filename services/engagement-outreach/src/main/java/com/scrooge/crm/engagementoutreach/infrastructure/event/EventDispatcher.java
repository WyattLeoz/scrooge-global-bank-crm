package com.scrooge.crm.engagementoutreach.infrastructure.event;

import com.scrooge.crm.engagementoutreach.domain.event.DeliveryResult;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEvent;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventRepository;
import com.scrooge.crm.engagementoutreach.domain.event.EventSubscriberPort;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.config.EventsProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers outbox events to their subscribers (spec §12.1, §22). Guaranteed, at-least-once
 * delivery:
 * <ol>
 *   <li>claim due rows with {@code FOR UPDATE SKIP LOCKED}, so any number of replicas can run
 *       this without delivering a row twice, and lease them (IN_PROGRESS until the lease ends);</li>
 *   <li>deliver each on the dispatcher's own small thread pool, with a timeout (a bulkhead: a
 *       slow subscriber cannot tie up request threads);</li>
 *   <li>DELIVERED, or back to PENDING after {@code min(2^attempts s, maxBackoff)} plus jitter, or
 *       FAILED (the dead-letter state) after {@code maxAttempts} or a permanent failure.</li>
 * </ol>
 * A replica that dies mid-delivery leaves rows IN_PROGRESS; they are claimed again once the
 * lease runs out, which is why delivery is at least once and subscribers de-duplicate on eventId.
 */
@Component
@EnableConfigurationProperties(EventsProperties.class)
public class EventDispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(EventDispatcher.class);
    private static final int MAX_ERROR_LENGTH = 300;

    private static final String CLAIM = """
            UPDATE event_delivery d
            SET state = 'IN_PROGRESS', available_at = :leaseUntil
            FROM (SELECT event_id, subscriber FROM event_delivery
                  WHERE state IN ('PENDING', 'IN_PROGRESS') AND available_at <= :now
                  ORDER BY available_at, event_id
                  LIMIT :batch
                  FOR UPDATE SKIP LOCKED) due
            WHERE d.event_id = due.event_id AND d.subscriber = due.subscriber
            RETURNING d.event_id, d.subscriber, d.attempts
            """;
    private static final String DELIVERED = """
            UPDATE event_delivery SET state = 'DELIVERED', attempts = attempts + 1, delivered_at = :now,
                   last_error = NULL
            WHERE event_id = :eventId AND subscriber = :subscriber AND state = 'IN_PROGRESS'
            """;
    private static final String RESCHEDULE = """
            UPDATE event_delivery SET state = :state, attempts = attempts + 1, available_at = :availableAt,
                   last_error = :error
            WHERE event_id = :eventId AND subscriber = :subscriber AND state = 'IN_PROGRESS'
            """;
    private static final String REDRIVE = """
            UPDATE event_delivery SET state = 'PENDING', attempts = 0, available_at = :now, last_error = NULL
            WHERE state = 'FAILED' AND subscriber = :subscriber
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final DomainEventRepository events;
    private final Map<String, EventSubscriberPort> subscribers;
    private final EventsProperties properties;
    private final BusinessCalendar calendar;
    private final ExecutorService workers;

    public EventDispatcher(NamedParameterJdbcTemplate jdbc, TransactionTemplate transaction,
            DomainEventRepository events, List<EventSubscriberPort> subscribers, EventsProperties properties,
            BusinessCalendar calendar) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.events = events;
        this.subscribers = subscribers.stream().collect(Collectors.toMap(EventSubscriberPort::name, Function.identity()));
        this.properties = properties;
        this.calendar = calendar;
        this.workers = Executors.newFixedThreadPool(properties.workers(), Thread.ofPlatform()
                .name("event-dispatch-", 0).daemon(true).factory());
    }

    @Scheduled(fixedDelayString = "${crm.outreach.events.interval:PT5S}",
            initialDelayString = "${crm.outreach.events.interval:PT5S}")
    void scheduled() {
        if (properties.dispatchEnabled()) {
            try {
                dispatchOnce();
            } catch (RuntimeException e) {
                LOG.warn("Event dispatch round failed; it will be retried", e);
            }
        }
    }

    /** One round: claim, deliver, record. Returns how many deliveries were attempted. */
    public int dispatchOnce() {
        Instant now = calendar.now();
        List<Claimed> claimed = transaction.execute(status -> jdbc.query(CLAIM, new MapSqlParameterSource()
                        .addValue("now", now.atOffset(ZoneOffset.UTC))
                        .addValue("leaseUntil", now.plus(properties.lease()).atOffset(ZoneOffset.UTC))
                        .addValue("batch", properties.batchSize()),
                (rs, row) -> new Claimed(rs.getObject("event_id", UUID.class), rs.getString("subscriber"),
                        rs.getInt("attempts"))));
        for (Claimed delivery : claimed) {
            record(delivery, deliver(delivery));
        }
        return claimed.size();
    }

    /** Puts every FAILED delivery for {@code subscriber} back to PENDING with a fresh retry budget. */
    public int redrive(String subscriber) {
        return jdbc.update(REDRIVE, new MapSqlParameterSource("subscriber", subscriber)
                .addValue("now", calendar.now().atOffset(ZoneOffset.UTC)));
    }

    private Outcome deliver(Claimed delivery) {
        EventSubscriberPort subscriber = subscribers.get(delivery.subscriber());
        if (subscriber == null) {
            return new Outcome(DeliveryResult.PERMANENT_FAILURE, "No subscriber named " + delivery.subscriber());
        }
        DomainEvent event = events.findById(delivery.eventId()).orElse(null);
        if (event == null) {
            return new Outcome(DeliveryResult.PERMANENT_FAILURE, "Event no longer exists");
        }
        Future<DeliveryResult> result = workers.submit(() -> subscriber.deliver(event));
        try {
            return new Outcome(result.get(properties.deliveryTimeout().toMillis(), TimeUnit.MILLISECONDS), null);
        } catch (TimeoutException e) {
            result.cancel(true);
            return new Outcome(DeliveryResult.RETRY, "Timed out after " + properties.deliveryTimeout());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome(DeliveryResult.RETRY, "Interrupted");
        } catch (ExecutionException e) {
            // Only the exception type: messages from other systems can carry data.
            return new Outcome(DeliveryResult.RETRY, e.getCause().getClass().getSimpleName());
        }
    }

    private void record(Claimed delivery, Outcome outcome) {
        Instant now = calendar.now();
        MapSqlParameterSource params = new MapSqlParameterSource("eventId", delivery.eventId())
                .addValue("subscriber", delivery.subscriber())
                .addValue("now", now.atOffset(ZoneOffset.UTC));
        if (outcome.result() == DeliveryResult.DELIVERED) {
            jdbc.update(DELIVERED, params);
            return;
        }
        int attempts = delivery.attempts() + 1;
        boolean failed = outcome.result() == DeliveryResult.PERMANENT_FAILURE || attempts >= properties.maxAttempts();
        String error = outcome.error() == null ? outcome.result().name() : outcome.error();
        jdbc.update(RESCHEDULE, params
                .addValue("state", failed ? "FAILED" : "PENDING")
                .addValue("availableAt", (failed ? now : now.plus(backoff(attempts))).atOffset(ZoneOffset.UTC))
                .addValue("error", error.length() > MAX_ERROR_LENGTH ? error.substring(0, MAX_ERROR_LENGTH) : error));
        if (failed) {
            LOG.warn("Event delivery FAILED: event={} subscriber={} attempts={} error={}", delivery.eventId(),
                    delivery.subscriber(), attempts, error);
        }
    }

    /** {@code min(2^attempts seconds, maxBackoff)} plus up to a second of jitter, so retries don't stampede. */
    Duration backoff(int attempts) {
        Duration exponential = Duration.ofSeconds(1L << Math.min(attempts, 20));
        Duration capped = exponential.compareTo(properties.maxBackoff()) > 0 ? properties.maxBackoff() : exponential;
        return capped.plusMillis(ThreadLocalRandom.current().nextLong(1000));
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
    }

    private record Claimed(UUID eventId, String subscriber, int attempts) {
    }

    private record Outcome(DeliveryResult result, String error) {
    }
}
