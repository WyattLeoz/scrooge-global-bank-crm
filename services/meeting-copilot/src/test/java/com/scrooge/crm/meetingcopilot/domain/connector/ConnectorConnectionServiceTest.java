package com.scrooge.crm.meetingcopilot.domain.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Completion;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Failure;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Handshake;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The security-critical logic of connecting a source, tested against FAKES of its three boundaries - and
 * nothing here says anything about a real provider:
 * <ul>
 *   <li>the provider's OAuth server ({@link FakeProvider}) - Google is never contacted;</li>
 *   <li>the cipher ({@link FakeCipher}) - reverses the text, so a ciphertext never contains its plaintext;
 *       the real AES-GCM adapter has its own test;</li>
 *   <li>the repositories (in-memory maps behind Mockito) - so the <em>atomicity</em> of consuming a state
 *       is NOT proven here; {@code ConnectorStateIT} proves it against real PostgreSQL.</li>
 * </ul>
 * What this proves: a handshake completes once, only in the browser that started it, only for its
 * provider, only before it expires; secrets are never stored or printed in the clear; every Agent only
 * ever gets tokens minted from their own credential; and a revoked connection is reported as needing
 * reconnection instead of silently reading nothing.
 */
class ConnectorConnectionServiceTest {

    private static final UUID MAYA = UUID.fromString("a1111111-1111-4111-8111-111111111111");
    private static final UUID BEN = UUID.fromString("b2222222-2222-4222-8222-222222222222");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-05T01:00:00Z"));
    private final FakeProvider provider = new FakeProvider(clock);
    private final CopilotEventService events = mock(CopilotEventService.class);
    private final ConnectorCredentialRepository credentials = mock(ConnectorCredentialRepository.class);
    private final ConnectorOAuthStateRepository states = mock(ConnectorOAuthStateRepository.class);

    private final Map<UUID, ConnectorCredential> credentialRows = new LinkedHashMap<>();
    private final Map<String, ConnectorOAuthState> stateRows = new HashMap<>();
    private final Set<UUID> consumed = new HashSet<>();

    private final ConnectorConnectionService service;

    ConnectorConnectionServiceTest() {
        when(credentials.save(any())).thenAnswer(call -> {
            ConnectorCredential credential = call.getArgument(0);
            credentialRows.put(credential.id(), credential);
            return credential;
        });
        when(credentials.findByAgentIdAndProviderAndDisconnectedAtIsNull(any(), any())).thenAnswer(call -> credentialRows.values().stream()
                .filter(c -> c.agentId().equals(call.getArgument(0)) && c.provider() == call.getArgument(1) && c.disconnectedAt() == null)
                .findFirst());
        when(credentials.findByAgentIdAndDisconnectedAtIsNull(any())).thenAnswer(call -> credentialRows.values().stream()
                .filter(c -> c.agentId().equals(call.getArgument(0)) && c.disconnectedAt() == null).toList());
        when(states.save(any())).thenAnswer(call -> {
            ConnectorOAuthState state = call.getArgument(0);
            stateRows.put(state.stateHash(), state);
            return state;
        });
        when(states.findByStateHash(any())).thenAnswer(call -> java.util.Optional.ofNullable(stateRows.get((String) call.getArgument(0))));
        when(states.consume(any(), any())).thenAnswer(call -> {
            ConnectorOAuthState state = stateRows.get((String) call.getArgument(0));
            Instant now = call.getArgument(1);
            if (state == null || consumed.contains(state.id()) || !state.expiresAt().isAfter(now)) {
                return 0;
            }
            consumed.add(state.id());
            return 1;
        });
        service = new ConnectorConnectionService(clock, provider, new FakeCipher(), credentials, states, events);
    }

    private Handshake begin(UUID agent, ConnectorProvider which) {
        return service.begin(agent, which);
    }

    /** A full, genuine handshake: begin, then the provider redirects back from the same browser. */
    private Completion connect(UUID agent, ConnectorProvider which, String code) {
        Handshake handshake = begin(agent, which);
        return service.complete(provider.lastState, handshake.bindingToken(), which.family(), code);
    }

    private List<ConnectorCredential> live(UUID agent) {
        return credentialRows.values().stream().filter(c -> c.agentId().equals(agent) && c.disconnectedAt() == null).toList();
    }

    // --- begin: what is stored, what is returned ---------------------------------------------------

    @Test
    void beginStoresOnlyHashesAndASealedVerifierAndHandsBackThreeIndependentSecrets() {
        Handshake handshake = begin(MAYA, ConnectorProvider.GMAIL);

        ConnectorOAuthState stored = stateRows.values().iterator().next();
        String state = provider.lastState;
        String binding = handshake.bindingToken();
        assertThat(state).hasSizeGreaterThanOrEqualTo(43);
        assertThat(binding).hasSizeGreaterThanOrEqualTo(43).isNotEqualTo(state);
        // Only hashes are kept: a read of the table cannot replay the handshake.
        assertThat(stored.stateHash()).hasSize(64).isNotEqualTo(state);
        assertThat(stored.bindingHash()).hasSize(64).isNotEqualTo(binding);
        assertThat(stored.agentId()).isEqualTo(MAYA);
        assertThat(stored.provider()).isEqualTo(ConnectorProvider.GMAIL);
        assertThat(stored.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
        // PKCE: the stored (sealed) verifier is the one whose S256 challenge went to the provider.
        String verifier = new FakeCipher().decrypt(stored.codeVerifierEncrypted(), stored.keyId());
        assertThat(pkceChallenge(verifier)).isEqualTo(provider.lastChallenge);
        assertThat(stored.codeVerifierEncrypted()).doesNotContain(verifier);
        verify(events).recordAccountEvent(MAYA, "CONNECTOR_CONNECT_STARTED", CopilotEventOutcome.SUCCEEDED, "gmail");
    }

    @Test
    void everyHandshakeGetsFreshRandomValues() {
        Handshake first = begin(MAYA, ConnectorProvider.GMAIL);
        String firstState = provider.lastState;
        Handshake second = begin(MAYA, ConnectorProvider.GMAIL);

        assertThat(provider.lastState).isNotEqualTo(firstState);
        assertThat(second.bindingToken()).isNotEqualTo(first.bindingToken());
    }

    @Test
    void aProviderThisDeploymentHasNoOAuthClientForCannotBeConnected() {
        provider.configured.remove(ConnectorProvider.GOOGLE_CALENDAR);

        assertThatThrownBy(() -> begin(MAYA, ConnectorProvider.GOOGLE_CALENDAR)).isInstanceOf(ConnectorException.NotConfiguredException.class);
        assertThat(stateRows).isEmpty();
    }

    // --- complete: the happy path ------------------------------------------------------------------

    @Test
    void aGenuineCallbackStoresASealedRefreshTokenForThatAgentOnly() {
        Handshake handshake = begin(MAYA, ConnectorProvider.GMAIL);
        String verifierBehindTheChallenge = provider.lastChallenge;

        Completion completion = service.complete(provider.lastState, handshake.bindingToken(), ConnectorProvider.Family.GOOGLE, "code-1");

        assertThat(completion.connected()).isTrue();
        assertThat(completion.provider()).isEqualTo(ConnectorProvider.GMAIL);
        ConnectorCredential credential = live(MAYA).get(0);
        assertThat(credential.status()).isEqualTo(ConnectorStatus.CONNECTED);
        assertThat(credential.accountLabel()).isEqualTo("label@code-1");
        assertThat(credential.grantedScopes()).isEqualTo("gmail.readonly");
        // Sealed at rest: the plaintext refresh token is nowhere in what is stored.
        assertThat(credential.refreshTokenEncrypted()).doesNotContain("refresh-code-1").isEqualTo(new FakeCipher().encrypt("refresh-code-1").ciphertext());
        assertThat(live(BEN)).isEmpty();
        // PKCE: the provider was shown the verifier whose challenge it was given.
        assertThat(pkceChallenge(provider.lastVerifierPresented)).isEqualTo(verifierBehindTheChallenge);
        verify(events).recordAccountEvent(MAYA, "CONNECTOR_CONNECTED", CopilotEventOutcome.SUCCEEDED, "gmail");
    }

    @Test
    void connectingAgainKeepsExactlyOneLiveCredentialAndMakesItUsable() {
        connect(MAYA, ConnectorProvider.GMAIL, "first");
        connect(MAYA, ConnectorProvider.GMAIL, "second");

        assertThat(live(MAYA)).hasSize(1);
        assertThat(live(MAYA).get(0).refreshTokenEncrypted()).isEqualTo(new FakeCipher().encrypt("refresh-second").ciphertext());
    }

    // --- complete: every way a forged or stale callback must fail -------------------------------------

    @Test
    void aReplayedCallbackCannotCompleteASecondHandshake() {
        Handshake handshake = begin(MAYA, ConnectorProvider.GMAIL);
        String state = provider.lastState;
        assertThat(service.complete(state, handshake.bindingToken(), ConnectorProvider.Family.GOOGLE, "code-1").connected()).isTrue();

        Completion replay = service.complete(state, handshake.bindingToken(), ConnectorProvider.Family.GOOGLE, "code-1");

        assertThat(replay.connected()).isFalse();
        assertThat(provider.exchangeCalls).isEqualTo(1);
        assertThat(live(MAYA)).hasSize(1);
    }

    @Test
    void aCallbackFromAnotherBrowserFailsAndBurnsTheStateSoTheRealOneCannotFinishEither() {
        Handshake handshake = begin(MAYA, ConnectorProvider.GMAIL);
        String state = provider.lastState;

        Completion forged = service.complete(state, "a-cookie-from-someone-elses-browser", ConnectorProvider.Family.GOOGLE, "code-1");

        assertThat(forged.connected()).isFalse();
        assertThat(provider.exchangeCalls).isZero();
        // The state is spent: even the genuine browser can no longer use it (the Agent simply starts again).
        assertThat(service.complete(state, handshake.bindingToken(), ConnectorProvider.Family.GOOGLE, "code-1").connected()).isFalse();
        assertThat(live(MAYA)).isEmpty();
        verify(events).recordAccountEvent(eq(MAYA), eq("CONNECTOR_CONNECT_FAILED"), eq(CopilotEventOutcome.FAILED), eq("gmail: browser binding did not match"));
    }

    @Test
    void aCallbackWithNoBindingCookieFails() {
        begin(MAYA, ConnectorProvider.GMAIL);

        assertThat(service.complete(provider.lastState, null, ConnectorProvider.Family.GOOGLE, "code-1").connected()).isFalse();
        assertThat(provider.exchangeCalls).isZero();
    }

    @Test
    void anExpiredHandshakeFails() {
        Handshake handshake = begin(MAYA, ConnectorProvider.GMAIL);
        clock.advance(Duration.ofMinutes(10).plusSeconds(1));

        assertThat(service.complete(provider.lastState, handshake.bindingToken(), ConnectorProvider.Family.GOOGLE, "code-1").connected()).isFalse();
        assertThat(provider.exchangeCalls).isZero();
    }

    @Test
    void aStateThatWasNeverIssuedIsRejectedWithoutExchangingOrAuditing() {
        Completion completion = service.complete("never-issued-state", "binding", ConnectorProvider.Family.GOOGLE, "code-1");

        assertThat(completion.connected()).isFalse();
        assertThat(completion.provider()).isNull();
        assertThat(provider.exchangeCalls).isZero();
        verify(events, never()).recordAccountEvent(any(), any(), any(), any()); // an open endpoint must not be a way to fill the audit log
    }

    @Test
    void whenTheAgentCancelsAtTheProviderTheStateIsStillBurned() {
        Handshake handshake = begin(MAYA, ConnectorProvider.GMAIL);
        String state = provider.lastState;

        assertThat(service.complete(state, handshake.bindingToken(), ConnectorProvider.Family.GOOGLE, null).connected()).isFalse();

        assertThat(service.complete(state, handshake.bindingToken(), ConnectorProvider.Family.GOOGLE, "code-late").connected()).isFalse();
        assertThat(provider.exchangeCalls).isZero();
    }

    @Test
    void aCodeTheProviderRejectsStoresNothingAndIsAudited() {
        provider.exchangeFailure = new ConnectorException.RejectedException("the provider rejected the authorization code", null);

        Completion completion = connect(MAYA, ConnectorProvider.GMAIL, "bad-code");

        assertThat(completion.failure()).isEqualTo(Failure.REJECTED);
        assertThat(live(MAYA)).isEmpty();
        verify(events).recordAccountEvent(MAYA, "CONNECTOR_CONNECT_FAILED", CopilotEventOutcome.FAILED, "gmail: RejectedException");
    }

    @Test
    void anAgentWhoUntickedAPermissionOnTheConsentScreenIsToldSoAndNothingIsStored() {
        provider.exchangeFailure = new ConnectorException.PermissionMissingException(ConnectorProvider.GMAIL);

        Completion completion = connect(MAYA, ConnectorProvider.GMAIL, "code-1");

        assertThat(completion.failure()).isEqualTo(Failure.PERMISSION_MISSING);
        assertThat(live(MAYA)).isEmpty();
    }

    // --- access tokens: isolation, caching, expiry --------------------------------------------------

    @Test
    void eachAgentOnlyEverGetsATokenMintedFromTheirOwnCredential() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");
        connect(BEN, ConnectorProvider.GMAIL, "ben");

        assertThat(service.accessToken(MAYA, ConnectorProvider.GMAIL)).contains("refresh-maya").doesNotContain("refresh-ben");
        assertThat(service.accessToken(BEN, ConnectorProvider.GMAIL)).contains("refresh-ben").doesNotContain("refresh-maya");
    }

    @Test
    void anAgentWhoHasNotConnectedGetsNotConnectedNeverSomeoneElsesToken() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");

        assertThat(service.hasConnection(BEN, ConnectorProvider.GMAIL)).isFalse();
        assertThatThrownBy(() -> service.accessToken(BEN, ConnectorProvider.GMAIL))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NOT_CONNECTED));
        // And a connection to one source is not a connection to another.
        assertThat(service.hasConnection(MAYA, ConnectorProvider.GOOGLE_CALENDAR)).isFalse();
    }

    @Test
    void accessTokensAreCachedUntilJustBeforeTheyExpireThenRefreshed() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");

        String first = service.accessToken(MAYA, ConnectorProvider.GMAIL);
        assertThat(service.accessToken(MAYA, ConnectorProvider.GMAIL)).isEqualTo(first);
        assertThat(provider.refreshCalls).isEqualTo(1);

        clock.advance(Duration.ofSeconds(3_600 - 30)); // inside the 60 s safety margin
        String second = service.accessToken(MAYA, ConnectorProvider.GMAIL);

        assertThat(provider.refreshCalls).isEqualTo(2);
        assertThat(second).isNotEqualTo(first);
    }

    @Test
    void aRotatingRefreshTokenIsStoredSealedAndUsedForTheNextRefresh() {
        provider.rotate = true; // a provider that replaces the refresh token on every refresh (Google normally does not)
        connect(MAYA, ConnectorProvider.GMAIL, "maya");

        service.accessToken(MAYA, ConnectorProvider.GMAIL);
        clock.advance(Duration.ofHours(2));
        service.accessToken(MAYA, ConnectorProvider.GMAIL);

        assertThat(provider.refreshTokensPresented).containsExactly("refresh-maya", "refresh-maya+");
        assertThat(live(MAYA).get(0).refreshTokenEncrypted()).doesNotContain("refresh-maya");
    }

    // --- revocation ---------------------------------------------------------------------------------

    @Test
    void aRefreshTokenTheProviderRevokedMarksNeedsReauthAndStopsTryingUntilTheAgentReconnects() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");
        provider.revokedRefreshTokens.add("refresh-maya");

        assertThatThrownBy(() -> service.accessToken(MAYA, ConnectorProvider.GMAIL))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NEEDS_REAUTH));

        assertThat(live(MAYA).get(0).status()).isEqualTo(ConnectorStatus.NEEDS_REAUTH);
        verify(events).recordAccountEvent(MAYA, "CONNECTOR_NEEDS_REAUTH", CopilotEventOutcome.FAILED, "gmail");
        // It still counts as a connection (so the Agent is told to reconnect, not that it was never connected)...
        assertThat(service.hasConnection(MAYA, ConnectorProvider.GMAIL)).isTrue();
        assertThat(service.status(MAYA).get(0).state()).isEqualTo(ConnectorView.State.NEEDS_REAUTH);
        // ...and the provider is not hammered with a token it already refused.
        int refreshesSoFar = provider.refreshCalls;
        assertThatThrownBy(() -> service.accessToken(MAYA, ConnectorProvider.GMAIL)).isInstanceOf(SourceUnavailableException.class);
        assertThat(provider.refreshCalls).isEqualTo(refreshesSoFar);

        connect(MAYA, ConnectorProvider.GMAIL, "maya-again");
        assertThat(service.status(MAYA).get(0).state()).isEqualTo(ConnectorView.State.CONNECTED);
        assertThat(service.accessToken(MAYA, ConnectorProvider.GMAIL)).contains("refresh-maya-again");
    }

    @Test
    void aProviderOutageIsNotMistakenForARevocation() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");
        provider.refreshFailure = new SourceUnavailableException(Reason.PROVIDER_ERROR, "provider answered 503");

        assertThatThrownBy(() -> service.accessToken(MAYA, ConnectorProvider.GMAIL))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.PROVIDER_ERROR));

        assertThat(live(MAYA).get(0).status()).isEqualTo(ConnectorStatus.CONNECTED);
    }

    @Test
    void disconnectingRevokesTheRealTokenAtTheProviderAndSoftDeletesOnlyThatAgentsCredential() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");
        connect(BEN, ConnectorProvider.GMAIL, "ben");

        boolean confirmed = service.disconnect(MAYA, ConnectorProvider.GMAIL);

        assertThat(confirmed).isTrue();
        assertThat(provider.revokedAtProvider).containsExactly("refresh-maya");
        assertThat(live(MAYA)).isEmpty();
        assertThat(live(BEN)).hasSize(1);
        assertThatThrownBy(() -> service.accessToken(MAYA, ConnectorProvider.GMAIL)).isInstanceOf(SourceUnavailableException.class);
        assertThat(service.accessToken(BEN, ConnectorProvider.GMAIL)).contains("refresh-ben");
    }

    @Test
    void aRevocationTheProviderCouldNotConfirmStillDisconnectsAndSaysSo() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");
        provider.revokeFailure = new SourceUnavailableException(Reason.TIMED_OUT, "provider unreachable");

        boolean confirmed = service.disconnect(MAYA, ConnectorProvider.GMAIL);

        assertThat(confirmed).isFalse();
        assertThat(live(MAYA)).isEmpty();
        verify(events).recordAccountEvent(MAYA, "CONNECTOR_DISCONNECTED", CopilotEventOutcome.SUCCEEDED, "gmail: revocation not confirmed");
    }

    @Test
    void disconnectingSomethingThatWasNeverConnectedIsANoOpThatTouchesNobodyElse() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");

        assertThat(service.disconnect(BEN, ConnectorProvider.GMAIL)).isTrue();

        assertThat(live(MAYA)).hasSize(1);
        assertThat(provider.revokedAtProvider).isEmpty();
    }

    // --- status -------------------------------------------------------------------------------------

    @Test
    void statusIsPerAgentAndSaysNotConfiguredWhereTheDeploymentHasNoClient() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");
        provider.configured.remove(ConnectorProvider.GOOGLE_CALENDAR);

        Map<ConnectorProvider, ConnectorView.State> maya = new HashMap<>();
        service.status(MAYA).forEach(view -> maya.put(view.provider(), view.state()));
        Map<ConnectorProvider, ConnectorView.State> ben = new HashMap<>();
        service.status(BEN).forEach(view -> ben.put(view.provider(), view.state()));

        assertThat(maya).containsEntry(ConnectorProvider.GMAIL, ConnectorView.State.CONNECTED)
                .containsEntry(ConnectorProvider.GOOGLE_CALENDAR, ConnectorView.State.NOT_CONFIGURED)
                .containsEntry(ConnectorProvider.ZOOM, ConnectorView.State.NOT_CONNECTED)
                .hasSize(3); // Gmail, Calendar and Zoom are the only connectors
        assertThat(ben).containsEntry(ConnectorProvider.GMAIL, ConnectorView.State.NOT_CONNECTED);
    }

    // --- secrets never print ------------------------------------------------------------------------

    @Test
    void noRecordThatHoldsASecretCanPrintIt() {
        Handshake handshake = begin(MAYA, ConnectorProvider.GMAIL);

        assertThat(handshake.toString()).doesNotContain(handshake.bindingToken()).doesNotContain(provider.lastState);
        assertThat(new ConnectorAuthorizationPort.TokenGrant("super-secret-refresh", Set.of("s"), null).toString()).doesNotContain("super-secret-refresh");
        assertThat(new ConnectorAuthorizationPort.RefreshedAccess("super-secret-access", clock.instant(), null).toString()).doesNotContain("super-secret-access");
    }

    // --- helpers and fakes --------------------------------------------------------------------------

    // --- accountLabel: which account a link should open in ----------------------------------------

    @Test
    void accountLabelIsTheAccountThisAgentConnectedAndNeverAnotherAgents() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");
        connect(BEN, ConnectorProvider.GMAIL, "ben");

        assertThat(service.accountLabel(MAYA, ConnectorProvider.GMAIL)).contains("label@maya");
        assertThat(service.accountLabel(BEN, ConnectorProvider.GMAIL)).contains("label@ben");
        assertThat(service.accountLabel(MAYA, ConnectorProvider.GOOGLE_CALENDAR)).as("a source Maya has not connected").isEmpty();
    }

    @Test
    void accountLabelIsEmptyOnceTheConnectionIsDisconnected() {
        connect(MAYA, ConnectorProvider.GMAIL, "maya");
        service.disconnect(MAYA, ConnectorProvider.GMAIL);

        assertThat(service.accountLabel(MAYA, ConnectorProvider.GMAIL)).isEmpty();
    }

    @Test
    void accountLabelIsEmptyWhenTheProviderGaveNoneSoACallerFallsBackInsteadOfFailing() {
        for (String missing : new String[] {null, "", "   "}) {
            ConnectorCredential unlabelled = ConnectorCredential.connect(
                    UUID.randomUUID(), MAYA, ConnectorProvider.GOOGLE_CALENDAR, "sealed", "test-key", "scope", missing, clock.instant());
            credentialRows.clear();
            credentialRows.put(unlabelled.id(), unlabelled);

            assertThat(service.accountLabel(MAYA, ConnectorProvider.GOOGLE_CALENDAR)).as("label %s", missing).isEmpty();
        }
    }

    private static String pkceChallenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A clock the test moves by hand. */
    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Reverses the text: not encryption, just enough that a ciphertext never contains its plaintext. */
    private static final class FakeCipher implements CredentialCipherPort {
        @Override
        public Encrypted encrypt(String plaintext) {
            return new Encrypted("sealed:" + new StringBuilder(plaintext).reverse(), "test-key");
        }

        @Override
        public String decrypt(String ciphertext, String keyId) {
            return new StringBuilder(ciphertext.substring("sealed:".length())).reverse().toString();
        }
    }

    /** A provider's OAuth server that does only what the test tells it to. */
    private static final class FakeProvider implements ConnectorAuthorizationPort {
        final Set<ConnectorProvider> configured = EnumSet.allOf(ConnectorProvider.class);
        final Set<String> revokedRefreshTokens = new HashSet<>();
        final List<String> refreshTokensPresented = new ArrayList<>();
        final List<String> revokedAtProvider = new ArrayList<>();
        private final Clock clock;
        RuntimeException exchangeFailure;
        RuntimeException refreshFailure;
        RuntimeException revokeFailure;
        boolean rotate;
        String lastState;
        String lastChallenge;
        String lastVerifierPresented;
        int exchangeCalls;
        int refreshCalls;

        FakeProvider(Clock clock) {
            this.clock = clock;
        }

        @Override
        public boolean isConfigured(ConnectorProvider which) {
            return configured.contains(which);
        }

        @Override
        public URI authorizationUrl(ConnectorProvider which, String state, String codeChallenge) {
            lastState = state;
            lastChallenge = codeChallenge;
            return URI.create("https://provider.test/authorize");
        }

        @Override
        public TokenGrant exchangeCode(ConnectorProvider which, String code, String codeVerifier) {
            exchangeCalls++;
            lastVerifierPresented = codeVerifier;
            if (exchangeFailure != null) {
                throw exchangeFailure;
            }
            return new TokenGrant("refresh-" + code, Set.of("gmail.readonly"), "label@" + code);
        }

        @Override
        public RefreshedAccess refresh(ConnectorProvider which, String refreshToken) {
            refreshCalls++;
            refreshTokensPresented.add(refreshToken);
            if (refreshFailure != null) {
                throw refreshFailure;
            }
            if (revokedRefreshTokens.contains(refreshToken)) {
                throw new ConnectorException.RevokedException(which);
            }
            return new RefreshedAccess("access-from-" + refreshToken + "-" + refreshCalls, clock.instant().plusSeconds(3_600),
                    rotate ? refreshToken + "+" : null);
        }

        @Override
        public void revoke(ConnectorProvider which, String refreshToken) {
            if (revokeFailure != null) {
                throw revokeFailure;
            }
            revokedAtProvider.add(refreshToken);
        }
    }
}
