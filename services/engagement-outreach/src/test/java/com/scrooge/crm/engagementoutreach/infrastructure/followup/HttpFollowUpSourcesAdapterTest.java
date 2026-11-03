package com.scrooge.crm.engagementoutreach.infrastructure.followup;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.Sources;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResiliencePolicy;
import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class HttpFollowUpSourcesAdapterTest {

    static final String CLIENTS = "/api/v1/clients";
    static final String REMINDERS = "/api/v1/clients/reminders";
    static final String CASES = "/api/v1/cases/by-client";
    static final LocalDate FROM = LocalDate.of(2026, 10, 6);
    static final LocalDate TO = LocalDate.of(2026, 11, 19);

    static final String CLIENT_PAGE = """
            {"items":[{"clientId":"6be302d5-0a47-4b51-afa9-2a2f20c92d7c","firstName":"Amelia","lastName":"Tan",
              "dateOfBirth":"1971-11-05","lifecycle":"ACTIVE","createdAt":"2021-11-11T17:30:00Z","email":"amelia@example.com"}],
             "page":{"page":0,"size":100,"totalElements":1,"totalPages":1,"hasNext":false,"hasPrevious":false}}""";
    static final String REMINDER_LIST = """
            {"notes":[{"noteId":"2f1d0c3a-1111-4a1a-9a1a-000000000001","clientId":"6be302d5-0a47-4b51-afa9-2a2f20c92d7c",
               "clientName":"Amelia Tan","body":"I promised: send rates","remindOn":"2026-11-03"}],
             "states":[{"clientId":"6be302d5-0a47-4b51-afa9-2a2f20c92d7c","key":"BIRTHDAY:2026-11-05","status":"DONE",
               "snoozedUntil":null,"updatedAt":"2026-11-01T00:00:00Z"}]}""";
    static final String CASE_LISTS = """
            {"open":[{"caseNumber":"CASE-2026-0050","clientRef":"6be302d5-0a47-4b51-afa9-2a2f20c92d7c","clientName":"Amelia Tan",
               "category":"CHANGE_OF_DETAILS","status":"IN_REVIEW","dueAt":"2026-11-10T10:00:00Z","deadline":"ON_TRACK"}],
             "completed":[{"caseNumber":"CASE-2026-0042","clientRef":"6be302d5-0a47-4b51-afa9-2a2f20c92d7c",
               "clientName":"Amelia Tan","category":"TRANSACTION_DISPUTE","completedAt":"2026-11-02T02:00:00Z"}]}""";

    private StubServer stub;
    private IntegrationClients clients;

    @BeforeEach
    void start() throws IOException {
        stub = new StubServer();
        clients = new IntegrationClients(IntegrationFixtures.propertiesFor(stub));
        Jwt jwt = Jwt.withTokenValue("maya-access-token").header("alg", "none").subject("maya").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void stop() {
        SecurityContextHolder.clearContext();
        stub.close();
    }

    private void allAnswer(Duration delay) {
        stub.answer(CLIENTS, 200, CLIENT_PAGE, delay);
        stub.answer(REMINDERS, 200, REMINDER_LIST, delay);
        stub.answer(CASES, 200, CASE_LISTS, delay);
    }

    @Test
    void readsAllThreeAtOnceWithTheStaffMembersOwnToken() {
        HttpFollowUpSourcesAdapter adapter = new HttpFollowUpSourcesAdapter(clients);
        allAnswer(Duration.ofMillis(700));

        long started = System.nanoTime();
        Sources sources = adapter.read(FROM, TO);
        Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertThat(took).as("the three are read in parallel, not one after another").isLessThan(Duration.ofMillis(1800));
        assertThat(sources.clients()).singleElement().satisfies(c -> {
            assertThat(c.name()).isEqualTo("Amelia Tan");
            assertThat(c.dateOfBirth()).isEqualTo(LocalDate.of(1971, 11, 5));
            assertThat(c.joinedOn()).as("the Singapore day").isEqualTo(LocalDate.of(2021, 11, 12));
            assertThat(c.deleted()).isFalse();
        });
        assertThat(sources.reminders().notes()).singleElement().satisfies(n -> assertThat(n.remindOn()).isEqualTo(LocalDate.of(2026, 11, 3)));
        assertThat(sources.reminders().states()).singleElement().satisfies(s -> assertThat(s.status()).isEqualTo("DONE"));
        assertThat(sources.cases().open()).singleElement().satisfies(c -> assertThat(c.dueAt()).isEqualTo(Instant.parse("2026-11-10T10:00:00Z")));
        assertThat(sources.cases().completed()).singleElement().satisfies(c -> assertThat(c.handedOver()).isFalse());
        for (String path : new String[] {CLIENTS, REMINDERS, CASES}) {
            assertThat(stub.authorizations(path)).as(path).containsOnly("Bearer maya-access-token");
        }
        assertThat(stub.hits(StubServer.TOKEN_PATH)).as("no machine token is fetched for these reads").isZero();
    }

    @Test
    void aSourceThatFailsOrIsTooSlowIsNullAndTheRestStillCome() {
        HttpFollowUpSourcesAdapter adapter = new HttpFollowUpSourcesAdapter(clients);
        allAnswer(Duration.ZERO);
        stub.answer(CASES, 503, "{}");
        stub.answer(REMINDERS, 200, REMINDER_LIST, Duration.ofSeconds(3));

        Sources sources = adapter.read(FROM, TO);

        assertThat(sources.clients()).hasSize(1);
        assertThat(sources.reminders()).as("past its read timeout").isNull();
        assertThat(sources.cases()).isNull();
    }

    @Test
    void aBrokenSourceOpensItsBreakerSoItIsNotCalledAgainButARefusalDoesNot() {
        ResiliencePolicy small = new ResiliencePolicy("follow-ups-cases-test", Duration.ofMillis(200), Duration.ofMillis(500), 2,
                50, Duration.ofMinutes(5), 1, 5);
        HttpFollowUpSourcesAdapter adapter = new HttpFollowUpSourcesAdapter(clients, ResiliencePolicy.followUpClients(),
                ResiliencePolicy.followUpReminders(), small);
        allAnswer(Duration.ZERO);

        stub.answer(CASES, 403, "{}");
        adapter.read(FROM, TO);
        adapter.read(FROM, TO);
        stub.answer(CASES, 200, CASE_LISTS);
        assertThat(adapter.read(FROM, TO).cases()).as("two refusals leave the breaker closed").isNotNull();

        stub.answer(CASES, 500, "{}");
        adapter.read(FROM, TO);
        adapter.read(FROM, TO);
        int calls = stub.hits(CASES);
        stub.answer(CASES, 200, CASE_LISTS);

        assertThat(adapter.read(FROM, TO).cases()).isNull();
        assertThat(stub.hits(CASES)).as("the open breaker fails without calling").isEqualTo(calls);
        assertThat(adapter.read(FROM, TO).clients()).as("the other sources have their own breakers").isNotNull();
    }

    @Test
    void withoutACallerTokenNothingIsRead() {
        SecurityContextHolder.clearContext();
        allAnswer(Duration.ZERO);

        Sources sources = new HttpFollowUpSourcesAdapter(clients).read(FROM, TO);

        assertThat(sources.clients()).isNull();
        assertThat(sources.reminders()).isNull();
        assertThat(sources.cases()).isNull();
        assertThat(stub.hits(CLIENTS) + stub.hits(REMINDERS) + stub.hits(CASES)).isZero();
    }

    @Test
    void clientsArePagedAndADeletedOneIsMarked() {
        HttpFollowUpSourcesAdapter adapter = new HttpFollowUpSourcesAdapter(clients);
        allAnswer(Duration.ZERO);
        stub.answer(CLIENTS, 200, """
                {"items":[{"clientId":"c-1","firstName":"Rose","lastName":"Lim","dateOfBirth":"1980-01-01","lifecycle":"DELETED",
                  "createdAt":"2020-01-01T00:00:00Z"}],"page":{"hasNext":true}}""");

        Sources sources = adapter.read(FROM, TO);

        assertThat(stub.hits(CLIENTS)).isEqualTo(HttpFollowUpSourcesAdapter.MAX_PAGES);
        assertThat(sources.clients()).hasSize(HttpFollowUpSourcesAdapter.MAX_PAGES).allMatch(c -> c.deleted());
    }
}
