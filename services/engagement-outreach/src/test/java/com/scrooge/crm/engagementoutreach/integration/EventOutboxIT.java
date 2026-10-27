package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.event.DeliveryResult;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEvent;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventPublisher;
import com.scrooge.crm.engagementoutreach.domain.event.EventSubscriberPort;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import com.scrooge.crm.engagementoutreach.infrastructure.event.EventDispatcher;
import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The transactional outbox (spec §12.1): events are written with the business change, and the
 * dispatcher delivers each to each subscriber at least once, with retries and a dead letter.
 * Test subscribers listen to CAMPAIGN_CHANGED only, so they don't see the write path's events.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.outreach.demo.seed-on-startup=true")
@AutoConfigureMockMvc
@Import({TestJwt.Config.class, EventOutboxIT.Subscribers.class})
class EventOutboxIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    private static final UUID VINCENT = UUID.fromString("5e1e0000-0000-4000-8000-000000000006");
    private static final UUID NURUL = UUID.fromString("5e1e0000-0000-4000-8000-000000000007");
    private static final UUID FD = UUID.fromString("ca000000-0000-4000-8000-000000000001");

    @Autowired
    private MockMvcTester mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DomainEventPublisher publisher;
    @Autowired
    private EventDispatcher dispatcher;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private Subscribers subscribers;

    private MvcTestResult log(UUID clientId, String body) {
        return mvc.post().uri("/api/v1/outreach/clients/{id}/attempts", clientId)
                .header("Authorization", bearer(MAYA)).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private DomainEvent campaignChanged() {
        return transaction.execute(status -> publisher.publish(EventType.CAMPAIGN_CHANGED, null, "test",
                Map.of("campaignId", FD, "change", "TEST")));
    }

    /** Dispatches until nothing is due, making backed-off retries due immediately each round. */
    private void drain() {
        for (int round = 0; round < 40; round++) {
            // Use an absolute past instant instead of the database clock. Docker Desktop's VM clock can
            // briefly lead the JVM clock, which made a freshly forced retry appear not due to the dispatcher.
            jdbc.update("UPDATE event_delivery SET available_at = TIMESTAMPTZ '1970-01-01 00:00:00Z' "
                    + "WHERE state = 'PENDING'");
            if (dispatcher.dispatchOnce() == 0) {
                return;
            }
        }
        throw new AssertionError("Deliveries still pending after 40 rounds");
    }

    private Map<String, Object> delivery(UUID eventId, String subscriber) {
        return jdbc.queryForMap("SELECT * FROM event_delivery WHERE event_id = ? AND subscriber = ?", eventId, subscriber);
    }

    @Test
    void aLoggedAttemptWritesItsEventsAndOneDeliveryEachWithoutTheNotes() {
        MvcTestResult visit = log(VINCENT, """
                {"direction":"INBOUND","channel":"BRANCH","purpose":"SERVICE","outcome":"CONNECTED",
                 "notes":"Mentioned his divorce settlement"}""");
        assertThat(visit).hasStatus(201);

        List<Map<String, Object>> events = jdbc.queryForList("""
                SELECT event_id, event_type, payload::text AS payload FROM domain_event WHERE client_id = ?""", VINCENT);
        assertThat(events).extracting(e -> e.get("event_type"))
                .containsExactlyInAnyOrder("ATTEMPT_LOGGED", "ENGAGEMENT_STATE_CHANGED");
        assertThat(events).allSatisfy(e -> {
            assertThat(e.get("payload").toString()).doesNotContain("divorce").doesNotContain("\"notes\"");
            assertThat(jdbc.queryForList("SELECT subscriber, state FROM event_delivery WHERE event_id = ?",
                    e.get("event_id"))).containsExactly(Map.of("subscriber", "SHARED_AUDIT", "state", "PENDING"));
        });
        assertThat(events.stream().filter(e -> e.get("event_type").equals("ENGAGEMENT_STATE_CHANGED")).findFirst()
                .orElseThrow().get("payload").toString()).contains("\"from\": \"DORMANT\"", "\"to\": \"ACTIVE\"");

        drain();
        assertThat(jdbc.queryForList("""
                SELECT d.state FROM event_delivery d JOIN domain_event e USING (event_id) WHERE e.client_id = ?""",
                String.class, VINCENT)).containsOnly("DELIVERED");
    }

    @Test
    void aRefusedLogLeavesNoEvent() {
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM domain_event", Integer.class);

        assertThat(log(NURUL, """
                {"direction":"OUTBOUND","channel":"PHONE","purpose":"CAMPAIGN","campaignId":"%s","outcome":"CONNECTED"}"""
                .formatted(FD))).hasStatus(409);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM domain_event", Integer.class)).isEqualTo(before);
    }

    @Test
    void eachSubscriberRetriesOnItsOwnUntilDeliveredOrDeadLettered() {
        DomainEvent event = campaignChanged();

        drain();

        Map<String, Object> flaky = delivery(event.getEventId(), Subscribers.FLAKY);
        assertThat(flaky.get("state")).isEqualTo("DELIVERED");
        assertThat(flaky.get("attempts")).isEqualTo(3);
        Map<String, Object> broken = delivery(event.getEventId(), Subscribers.BROKEN);
        assertThat(broken.get("state")).isEqualTo("FAILED");
        assertThat(broken.get("attempts")).isEqualTo(10);
        assertThat(broken.get("last_error")).isEqualTo("IllegalStateException");
        Map<String, Object> rejecting = delivery(event.getEventId(), Subscribers.REJECTING);
        assertThat(rejecting.get("state")).isEqualTo("FAILED");
        assertThat(rejecting.get("attempts")).isEqualTo(1);
        assertThat(delivery(event.getEventId(), "SHARED_AUDIT").get("state")).isEqualTo("DELIVERED");
    }

    @Test
    void failedDeliveriesCanBeRedriven() {
        DomainEvent event = campaignChanged();
        drain();
        assertThat(delivery(event.getEventId(), Subscribers.BROKEN).get("state")).isEqualTo("FAILED");

        assertThat(dispatcher.redrive(Subscribers.BROKEN)).isPositive();

        Map<String, Object> redriven = delivery(event.getEventId(), Subscribers.BROKEN);
        assertThat(redriven.get("state")).isEqualTo("PENDING");
        assertThat(redriven.get("attempts")).isEqualTo(0);
    }

    @Test
    void twoDispatchersInParallelNeverDeliverTheSameRowTwice() throws Exception {
        List<UUID> published = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            published.add(campaignChanged().getEventId());
        }
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<?>> runs = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            runs.add(pool.submit(() -> {
                start.await();
                while (dispatcher.dispatchOnce() > 0) {
                    Thread.onSpinWait();
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> run : runs) {
            run.get();
        }
        pool.shutdown();

        assertThat(published).allSatisfy(id -> assertThat(subscribers.counted.get(id)).hasValue(1));
    }

    @Test
    void eventsArePublishedOnlyInsideATransactionAndNeverWithNotes() {
        assertThatThrownBy(() -> publisher.publish(EventType.CAMPAIGN_CHANGED, null, "test", Map.of()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> transaction.execute(status -> publisher.publish(EventType.ATTEMPT_LOGGED, VINCENT,
                "test", Map.of("attempt", Map.of("notes", "private")))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Subscribers that misbehave on purpose, for CAMPAIGN_CHANGED only. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Subscribers {

        static final String FLAKY = "TEST_FLAKY";
        static final String BROKEN = "TEST_BROKEN";
        static final String REJECTING = "TEST_REJECTING";
        static final String COUNTING = "TEST_COUNTING";

        final Map<UUID, AtomicInteger> flakyCalls = new ConcurrentHashMap<>();
        final Map<UUID, AtomicInteger> counted = new ConcurrentHashMap<>();

        @Bean
        EventSubscriberPort flaky() {
            return subscriber(FLAKY, event -> flakyCalls.computeIfAbsent(event.getEventId(), id -> new AtomicInteger())
                    .incrementAndGet() <= 2 ? DeliveryResult.RETRY : DeliveryResult.DELIVERED);
        }

        @Bean
        EventSubscriberPort broken() {
            return subscriber(BROKEN, event -> {
                throw new IllegalStateException("downstream is down, client 5e1e…");
            });
        }

        @Bean
        EventSubscriberPort rejecting() {
            return subscriber(REJECTING, event -> DeliveryResult.PERMANENT_FAILURE);
        }

        @Bean
        EventSubscriberPort counting() {
            return subscriber(COUNTING, event -> {
                counted.computeIfAbsent(event.getEventId(), id -> new AtomicInteger()).incrementAndGet();
                return DeliveryResult.DELIVERED;
            });
        }

        private static EventSubscriberPort subscriber(String name,
                java.util.function.Function<DomainEvent, DeliveryResult> behaviour) {
            return new EventSubscriberPort() {
                @Override
                public String name() {
                    return name;
                }

                @Override
                public boolean accepts(EventType type) {
                    return type == EventType.CAMPAIGN_CHANGED;
                }

                @Override
                public DeliveryResult deliver(DomainEvent event) {
                    return behaviour.apply(event);
                }
            };
        }
    }
}
