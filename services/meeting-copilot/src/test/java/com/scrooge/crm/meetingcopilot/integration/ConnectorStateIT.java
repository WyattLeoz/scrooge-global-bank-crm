package com.scrooge.crm.meetingcopilot.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorAuthorizationPort;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Completion;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Handshake;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorCredentialRepository;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorOAuthStateRepository;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorView;
import com.scrooge.crm.meetingcopilot.domain.connector.CredentialCipherPort;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The connect flow against REAL PostgreSQL, the REAL cipher and the REAL repositories - only the provider's
 * OAuth server is faked (Google is never contacted, so nothing here says anything about it). This is
 * where the guarantees a mock cannot prove are proven: that a state is consumed exactly once even when
 * sixteen callers race for it, that no plaintext secret reaches a table, that the database holds one live
 * credential per Agent and provider, and that one Agent's connection is invisible to another.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(ConnectorStateIT.FakeProviderConfig.class)
class ConnectorStateIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    /** The provider's OAuth server, scripted. {@code @Primary} so it wins over the real adapter, which is still built but never called. */
    static final class FakeProvider implements ConnectorAuthorizationPort {
        volatile String lastState;
        final AtomicInteger exchangeCalls = new AtomicInteger();

        @Override
        public boolean isConfigured(ConnectorProvider provider) {
            return true;
        }

        @Override
        public URI authorizationUrl(ConnectorProvider provider, String state, String codeChallenge) {
            lastState = state;
            return URI.create("https://provider.test/authorize");
        }

        @Override
        public TokenGrant exchangeCode(ConnectorProvider provider, String code, String codeVerifier) {
            exchangeCalls.incrementAndGet();
            return new TokenGrant("refresh-" + code, Set.of("scope"), "label-" + code);
        }

        @Override
        public RefreshedAccess refresh(ConnectorProvider provider, String refreshToken) {
            return new RefreshedAccess("access-" + refreshToken, Instant.now().plusSeconds(3_600), null);
        }

        @Override
        public void revoke(ConnectorProvider provider, String refreshToken) {
        }
    }

    @TestConfiguration
    static class FakeProviderConfig {
        @Bean
        @Primary
        FakeProvider fakeProvider() {
            return new FakeProvider();
        }
    }

    @Autowired
    private ConnectorConnectionService service;

    @Autowired
    private ConnectorOAuthStateRepository states;

    @Autowired
    private ConnectorCredentialRepository credentials;

    @Autowired
    private CredentialCipherPort cipher;

    @Autowired
    private FakeProvider provider;

    @Autowired
    private DataSource dataSource;

    // --- helpers -----------------------------------------------------------------------------------

    private static String sha256Hex(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private Completion connect(UUID agent, ConnectorProvider which, String code) {
        Handshake handshake = service.begin(agent, which);
        return service.complete(provider.lastState, handshake.bindingToken(), which.family(), code);
    }

    private String query(String sql, Object... args) throws SQLException {
        try (Connection c = dataSource.getConnection(); PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                s.setObject(i + 1, args[i]);
            }
            try (ResultSet rs = s.executeQuery()) {
                // getObject, not getString: pgjdbc renders a boolean column as "t"/"f" through getString.
                Object value = rs.next() ? rs.getObject(1) : null;
                return value == null ? null : value.toString();
            }
        }
    }

    private <T> List<T> inParallel(int threads, Callable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return task.call();
                }));
            }
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    // --- the guarantees ------------------------------------------------------------------------------

    @Test
    void aStateIsConsumedByExactlyOneOfSixteenRacingCallers() throws Exception {
        service.begin(UUID.randomUUID(), ConnectorProvider.GMAIL);
        String stateHash = sha256Hex(provider.lastState);

        List<Integer> outcomes = inParallel(16, () -> states.consume(stateHash, Instant.now()));

        assertThat(outcomes).filteredOn(rows -> rows == 1).hasSize(1);
        assertThat(outcomes).filteredOn(rows -> rows == 0).hasSize(15);
        assertThat(query("select consumed_at is not null from connector_oauth_state where state_hash = ?", stateHash)).isEqualTo("true");
    }

    @Test
    void anExpiredStateCannotBeConsumedEvenOnce() throws Exception {
        service.begin(UUID.randomUUID(), ConnectorProvider.GMAIL);
        String stateHash = sha256Hex(provider.lastState);

        assertThat(states.consume(stateHash, Instant.now().plusSeconds(11 * 60))).isZero();
        assertThat(query("select consumed_at is null from connector_oauth_state where state_hash = ?", stateHash)).isEqualTo("true");
    }

    @Test
    void twoConcurrentCallbacksForOneHandshakeConnectExactlyOnce() throws Exception {
        UUID agent = UUID.randomUUID();
        Handshake handshake = service.begin(agent, ConnectorProvider.GMAIL);
        String state = provider.lastState;
        int before = provider.exchangeCalls.get();

        List<Completion> results = inParallel(8, () -> service.complete(state, handshake.bindingToken(), ConnectorProvider.Family.GOOGLE, "code-race"));

        assertThat(results).filteredOn(Completion::connected).hasSize(1);
        assertThat(provider.exchangeCalls.get() - before).isEqualTo(1);
        assertThat(credentials.findByAgentIdAndDisconnectedAtIsNull(agent)).hasSize(1);
    }

    @Test
    void nothingSecretIsStoredInThePlainAndTheStateIsOnlyEverHashed() throws Exception {
        UUID agent = UUID.randomUUID();
        Handshake handshake = service.begin(agent, ConnectorProvider.GMAIL);
        String state = provider.lastState;
        service.complete(state, handshake.bindingToken(), ConnectorProvider.Family.GOOGLE, "the-code");

        String sealedToken = query("select refresh_token_enc from connector_credential where agent_id = ?", agent);
        assertThat(sealedToken).isNotBlank().doesNotContain("refresh-the-code");
        assertThat(query("select key_id from connector_credential where agent_id = ?", agent)).isEqualTo("k1");
        // The real AES-GCM adapter can open it again - it is encrypted, not merely mangled.
        assertThat(cipher.decrypt(sealedToken, "k1")).isEqualTo("refresh-the-code");

        String storedStateHash = query("select state_hash from connector_oauth_state where agent_id = ?", agent);
        assertThat(storedStateHash).isEqualTo(sha256Hex(state)).isNotEqualTo(state);
        assertThat(query("select binding_hash from connector_oauth_state where agent_id = ?", agent)).isEqualTo(sha256Hex(handshake.bindingToken()));
        assertThat(query("select code_verifier_enc from connector_oauth_state where agent_id = ?", agent)).doesNotContain(state);
        assertThat(query("select consumed_at is not null from connector_oauth_state where agent_id = ?", agent)).isEqualTo("true");
    }

    @Test
    void auditEventsForConnectingCarryNoMeetingOrClientAndNoSecret() throws Exception {
        UUID agent = UUID.randomUUID();
        Handshake handshake = service.begin(agent, ConnectorProvider.GMAIL);
        String state = provider.lastState;
        service.complete(state, handshake.bindingToken(), ConnectorProvider.Family.GOOGLE, "audit-code");
        service.disconnect(agent, ConnectorProvider.GMAIL);

        assertThat(query("select count(*) from copilot_event where actor_id = ? and meeting_id is null and client_id is null", agent)).isEqualTo("3");
        assertThat(query("select string_agg(action, ',' order by occurred_at, action) from copilot_event where actor_id = ?", agent))
                .contains("CONNECTOR_CONNECT_STARTED", "CONNECTOR_CONNECTED", "CONNECTOR_DISCONNECTED");
        String allDetails = query("select string_agg(coalesce(detail, ''), '|') from copilot_event where actor_id = ?", agent);
        assertThat(allDetails).doesNotContain(state).doesNotContain(handshake.bindingToken()).doesNotContain("audit-code").doesNotContain("refresh-");
    }

    // --- isolation -----------------------------------------------------------------------------------

    @Test
    void oneAgentsConnectionIsInvisibleToAnotherAtEveryLevel() {
        UUID maya = UUID.randomUUID();
        UUID ben = UUID.randomUUID();
        connect(maya, ConnectorProvider.GMAIL, "maya");

        assertThat(service.hasConnection(maya, ConnectorProvider.GMAIL)).isTrue();
        assertThat(service.hasConnection(ben, ConnectorProvider.GMAIL)).isFalse();
        assertThat(credentials.findByAgentIdAndProviderAndDisconnectedAtIsNull(ben, ConnectorProvider.GMAIL)).isEmpty();
        assertThat(credentials.findByAgentIdAndDisconnectedAtIsNull(ben)).isEmpty();
        assertThat(service.status(ben)).extracting(ConnectorView::state).doesNotContain(ConnectorView.State.CONNECTED);
        assertThat(service.accessToken(maya, ConnectorProvider.GMAIL)).isEqualTo("access-refresh-maya");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.accessToken(ben, ConnectorProvider.GMAIL))
                .isInstanceOf(com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.class);

        connect(ben, ConnectorProvider.GMAIL, "ben");
        assertThat(service.accessToken(ben, ConnectorProvider.GMAIL)).isEqualTo("access-refresh-ben");
        assertThat(service.accessToken(maya, ConnectorProvider.GMAIL)).isEqualTo("access-refresh-maya");
    }

    @Test
    void disconnectingIsASoftDeleteThatLeavesOtherAgentsAloneAndFreesTheSlot() throws Exception {
        UUID maya = UUID.randomUUID();
        UUID ben = UUID.randomUUID();
        connect(maya, ConnectorProvider.GMAIL, "maya-1");
        connect(ben, ConnectorProvider.GMAIL, "ben-1");

        service.disconnect(maya, ConnectorProvider.GMAIL);

        assertThat(service.hasConnection(maya, ConnectorProvider.GMAIL)).isFalse();
        assertThat(service.hasConnection(ben, ConnectorProvider.GMAIL)).isTrue();
        // Soft delete: the row is kept, marked, and no longer counts.
        assertThat(query("select count(*) from connector_credential where agent_id = ? and disconnected_at is not null", maya)).isEqualTo("1");

        connect(maya, ConnectorProvider.GMAIL, "maya-2");
        assertThat(query("select count(*) from connector_credential where agent_id = ?", maya)).isEqualTo("2");
        assertThat(query("select count(*) from connector_credential where agent_id = ? and disconnected_at is null", maya)).isEqualTo("1");
        assertThat(service.accessToken(maya, ConnectorProvider.GMAIL)).isEqualTo("access-refresh-maya-2");
    }

    @Test
    void twoHandshakesFinishingAtOnceForTheSameAgentAndProviderLeaveOneLiveCredentialAndNeverCrash() throws Exception {
        UUID agent = UUID.randomUUID();
        // Two separate handshakes (e.g. two tabs), each with its own state and binding, completing together.
        service.begin(agent, ConnectorProvider.GMAIL);
        String firstState = provider.lastState;
        Handshake first = service.begin(agent, ConnectorProvider.GMAIL); // overwrites lastState; keep both explicitly
        String secondState = provider.lastState;
        Handshake firstReal = service.begin(agent, ConnectorProvider.GMAIL);
        String thirdState = provider.lastState;
        List<String[]> handshakes = List.of(new String[] {secondState, first.bindingToken()}, new String[] {thirdState, firstReal.bindingToken()});
        AtomicInteger next = new AtomicInteger();

        List<Completion> results = inParallel(2, () -> {
            String[] mine = handshakes.get(next.getAndIncrement());
            return service.complete(mine[0], mine[1], ConnectorProvider.Family.GOOGLE, "code-" + mine[0].substring(0, 4));
        });

        assertThat(results).hasSize(2); // neither call threw out of the service
        assertThat(credentials.findByAgentIdAndDisconnectedAtIsNull(agent)).hasSize(1);
        assertThat(firstState).isNotEqualTo(secondState);
    }
}
