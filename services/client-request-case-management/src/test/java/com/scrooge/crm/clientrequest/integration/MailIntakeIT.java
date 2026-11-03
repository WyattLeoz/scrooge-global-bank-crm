package com.scrooge.crm.clientrequest.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.classification.RequestClassifier;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.mailbox.CredentialCipherPort;
import com.scrooge.crm.clientrequest.domain.mailbox.GmailPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeItemRepository;
import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeStore;
import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeWorker;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnection;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionRepository;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxPreference;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxPreferenceService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Background Gmail intake against the real schema (V25): Fetch does not wait for the model, and nothing is sorted twice. */
@SpringBootTest
@ActiveProfiles("local")
@Testcontainers(disabledWithoutDocker = true)
class MailIntakeIT {

    // Two tasks of their own: the common pool has a single worker on a 2-CPU CI runner, so the second task would
    // never start while the first waits.
    private static final ExecutorService TASKS = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable);
        thread.setDaemon(true);
        return thread;
    });

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final Classification ADDRESS = new Classification(RequestCategory.PERSONAL_DETAILS_CHANGE, 0.9, "", "stub", false);

    @MockitoBean MailboxConnectionService connections;
    @MockitoBean MailboxPreferenceService preferences;
    @MockitoBean GmailPort gmail;
    @MockitoBean ClientDirectoryPort directory;
    @MockitoBean RequestClassifier classifier;

    @Autowired MailIntakeService intake;
    @Autowired MailIntakeWorker worker;
    @Autowired MailIntakeStore store;
    @Autowired MailIntakeItemRepository items;
    @Autowired MailboxConnectionRepository connectionRows;
    @Autowired CaseService cases;

    private ClientContact connect(String agentId) {
        connectionRows.saveAndFlush(MailboxConnection.connect(agentId, agentId + "@bank.example",
            new CredentialCipherPort.Encrypted("sealed", "k1"), "gmail", Instant.now()));
        ClientContact client = new ClientContact("client-" + agentId, "Lim Mei Ling", "mei." + agentId + "@example.com");
        when(connections.accessToken(agentId)).thenReturn("token-" + agentId);
        when(preferences.forAgent(agentId)).thenReturn(MailboxPreference.defaults(agentId));
        when(directory.myClients()).thenReturn(List.of(client));
        return client;
    }

    private MailMessage mail(String id, ClientContact from) {
        return new MailMessage(id, "thread-" + id, null, from.email(), null, null, "New address", "I moved", Instant.now(), List.of());
    }

    @Test
    void fetchReturnsAtOnceWhileEachEmailWaitsTwentySecondsForTheModel() throws Exception {
        ClientContact mei = connect("agent-slow");
        List<String> ids = IntStream.range(0, 10).mapToObj(i -> "gm-slow-" + i).toList();
        when(gmail.searchMessageIds(eq("token-agent-slow"), anyString(), anyInt())).thenReturn(ids);
        ids.forEach(id -> when(gmail.message("token-agent-slow", id)).thenReturn(mail(id, mei)));
        CountDownLatch model = new CountDownLatch(1);
        when(classifier.classify(anyString(), anyString())).thenAnswer(call -> {
            model.await(20, TimeUnit.SECONDS);
            return ADDRESS;
        });

        long started = System.nanoTime();
        MailIntakeService.FetchResult result = intake.fetch("agent-slow");
        Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertThat(took).isLessThan(Duration.ofSeconds(2));
        assertThat(result.queued()).isEqualTo(10);
        assertThat(ids).noneMatch(cases::isImported);

        // Once the model answers, the emails become cases in the background.
        model.countDown();
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!ids.stream().allMatch(cases::isImported) && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        assertThat(ids).allMatch(cases::isImported);
        assertThat(items.findById("gm-slow-0").orElseThrow().outcome()).isEqualTo("CREATED");
    }

    @Test
    void anEmailDeliveredTwiceBecomesOneCase() throws Exception {
        ClientContact mei = connect("agent-twice");
        store.refreshClients("agent-twice", UUID.nameUUIDFromBytes("agent-twice".getBytes()), List.of(mei));
        when(gmail.message("token-agent-twice", "gm-twice")).thenReturn(mail("gm-twice", mei));
        CountDownLatch bothClassifying = new CountDownLatch(2);
        when(classifier.classify(anyString(), anyString())).thenAnswer(call -> {
            bothClassifying.countDown();
            bothClassifying.await(5, TimeUnit.SECONDS);
            return ADDRESS;
        });

        // Two deliveries at once, both past the "already imported" check before either inserts.
        var first = CompletableFuture.supplyAsync(() -> worker.process("agent-twice", "gm-twice"), TASKS);
        var second = CompletableFuture.supplyAsync(() -> worker.process("agent-twice", "gm-twice"), TASKS);

        assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
            .containsExactlyInAnyOrder(MailIntakeWorker.Outcome.CREATED, MailIntakeWorker.Outcome.ALREADY_IMPORTED);
        assertThat(cases.isImported("gm-twice")).isTrue();
        // And a third, later delivery does nothing.
        assertThat(worker.process("agent-twice", "gm-twice")).isEqualTo(MailIntakeWorker.Outcome.ALREADY_IMPORTED);
    }

    @Test
    void aMessageIsQueuedOnceThoughTwoSyncsFindIt() {
        assertThat(store.claim("agent-claim", "gm-claim")).isTrue();
        assertThat(store.claim("agent-claim", "gm-claim")).isFalse();
        store.finish("gm-claim", "CREATED");
        assertThat(store.claim("agent-claim", "gm-claim")).isFalse();
    }

    @Test
    void disconnectingGmailDropsTheCopyOfTheAgentsClients() {
        ClientContact mei = connect("agent-gone");
        store.refreshClients("agent-gone", UUID.nameUUIDFromBytes("agent-gone".getBytes()), List.of(mei));
        assertThat(store.clients("agent-gone")).containsExactly(mei);

        intake.disconnected("agent-gone");

        assertThat(store.clients("agent-gone")).isEmpty();
    }

    @Test
    void withTwoTasksOnlyOneRunsTheFiveMinuteSync() throws Exception {
        ClientContact mei = connect("agent-sweep");
        store.refreshClients("agent-sweep", UUID.nameUUIDFromBytes("agent-sweep".getBytes()), List.of(mei));
        CountDownLatch searching = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(gmail.searchMessageIds(eq("token-agent-sweep"), anyString(), anyInt())).thenAnswer(call -> {
            searching.countDown();
            release.await(20, TimeUnit.SECONDS);
            return List.of();
        });

        var first = CompletableFuture.supplyAsync(intake::syncAll, TASKS);
        assertThat(searching.await(20, TimeUnit.SECONDS)).isTrue();
        // The first task holds the lock while it reads Gmail; the second finds it taken.
        int second = CompletableFuture.supplyAsync(intake::syncAll, TASKS).get(20, TimeUnit.SECONDS);
        release.countDown();

        assertThat(second).isEqualTo(-1);
        assertThat(first.get(20, TimeUnit.SECONDS)).isZero();
        // Released when the first ends, so the next run goes ahead.
        assertThat(intake.syncAll()).isZero();
    }
}
