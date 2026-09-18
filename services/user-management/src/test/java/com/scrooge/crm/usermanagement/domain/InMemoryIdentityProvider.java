package com.scrooge.crm.usermanagement.domain;

import com.scrooge.crm.usermanagement.domain.credential.CredentialOperationResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandClaimService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandPolicy;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandSettlement;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.identity.IdentityDispatchResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityOutcome;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProfile;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderUnavailableException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * A scriptable stand-in for the identity provider.
 *
 * <p><b>Not evidence about Cognito.</b> It models only the contract {@link IdentityProviderPort}
 * promises: a replayed {@code createUser} converges on the profile the first call created, commands
 * against a missing profile report {@link IdentityOutcome#PROFILE_MISSING}, and nothing ever holds a
 * credential. A test that uses it proves the outbox, dispatcher and settlement behaviour against
 * real PostgreSQL - not provider behaviour, which {@code CognitoIdentityProviderAdapterTest} covers
 * against a mocked SDK and UM-026 against a real pool.
 *
 * <p>By default every call succeeds against the held profiles. {@link #scriptNext} and
 * {@link #scriptThrow} queue one-off answers per operation and user, consumed in order.
 */
public final class InMemoryIdentityProvider implements IdentityProviderPort {

    public enum Operation {
        CREATE_USER,
        RESEND_INVITATION,
        DISABLE_USER,
        ENABLE_USER,
        ACTIVATE_EMAIL,
        SIGN_OUT_EVERYWHERE,
        SET_PERMANENT_PASSWORD,
        REQUEST_PASSWORD_RESET,
        CONFIRM_PASSWORD_RESET,
        ADMIN_RESET_PASSWORD,
        DELETE_SOFTWARE_TOKEN,
        FIND_USER
    }

    /** One held provider profile. Mutable, because disable and enable change it. */
    public static final class HeldProfile {
        private final String subject;
        private volatile boolean enabled = true;
        private volatile boolean passwordChangeRequired = true;
        private volatile boolean totpActive;

        HeldProfile(String subject) {
            this.subject = subject;
        }

        public String subject() {
            return subject;
        }

        public boolean enabled() {
            return enabled;
        }

        /** The permanent password replaced the temporary one; TOTP is still unverified. */
        public void completePasswordSetup() {
            passwordChangeRequired = false;
        }

        public void verifyTotp() {
            totpActive = true;
        }

        public void completeOnboarding() {
            completePasswordSetup();
            verifyTotp();
        }
    }

    private record Call(Operation operation, UUID userId) {
    }

    private final Map<UUID, HeldProfile> profiles = new ConcurrentHashMap<>();
    private final Map<String, Deque<Supplier<IdentityCommandResult>>> scripted = new ConcurrentHashMap<>();
    private final List<Call> calls = new ArrayList<>();

    /** Queues the answer for the next call of {@code operation} for {@code userId}. May be null. */
    public void scriptNext(Operation operation, UUID userId, IdentityCommandResult result) {
        queue(operation, userId).addLast(() -> result);
    }

    /** Queues a thrown exception for the next call of {@code operation} for {@code userId}. */
    public void scriptThrow(Operation operation, UUID userId, RuntimeException failure) {
        queue(operation, userId).addLast(() -> {
            throw failure;
        });
    }

    /**
     * Runs {@code check} during the next {@link #findUser} for {@code userId}, then answers normally - so a
     * test can observe what is true while the provider is being called, such as whether a transaction is open.
     */
    public void scriptFindUserCheck(UUID userId, Runnable check) {
        queue(Operation.FIND_USER, userId).addLast(() -> {
            check.run();
            return null;
        });
    }

    /** A profile the provider already holds, as after an earlier attempt nobody recorded. */
    public HeldProfile holdProfile(UUID userId, String subject) {
        HeldProfile profile = new HeldProfile(subject);
        profiles.put(userId, profile);
        return profile;
    }

    public Optional<HeldProfile> profile(UUID userId) {
        return Optional.ofNullable(profiles.get(userId));
    }

    public int profileCount() {
        return profiles.size();
    }

    public synchronized List<Operation> callsFor(UUID userId) {
        return calls.stream().filter(call -> call.userId().equals(userId)).map(Call::operation).toList();
    }

    public synchronized void clear() {
        profiles.clear();
        scripted.clear();
        calls.clear();
    }

    @Override
    public IdentityCommandResult createUser(UUID userId, String email) {
        return answer(Operation.CREATE_USER, userId, () -> {
            HeldProfile existing = profiles.computeIfAbsent(userId, id -> new HeldProfile("subject-" + id));
            return IdentityCommandResult.succeeded(existing.subject());
        });
    }

    @Override
    public IdentityCommandResult resendInvitation(UUID userId) {
        return answer(Operation.RESEND_INVITATION, userId,
                () -> profiles.containsKey(userId) ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing());
    }

    @Override
    public IdentityCommandResult disableUser(UUID userId) {
        return answer(Operation.DISABLE_USER, userId, () -> setEnabled(userId, false));
    }

    @Override
    public IdentityCommandResult enableUser(UUID userId) {
        return answer(Operation.ENABLE_USER, userId, () -> setEnabled(userId, true));
    }

    @Override
    public IdentityCommandResult activateEmail(UUID userId, String email) {
        return answer(Operation.ACTIVATE_EMAIL, userId,
                () -> profiles.containsKey(userId) ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing());
    }

    @Override
    public IdentityCommandResult signOutEverywhere(UUID userId) {
        return answer(Operation.SIGN_OUT_EVERYWHERE, userId,
                () -> profiles.containsKey(userId) ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing());
    }

    @Override
    public CredentialOperationResult setPermanentPassword(UUID userId, String newPassword) {
        IdentityCommandResult result = answer(Operation.SET_PERMANENT_PASSWORD, userId,
                () -> profiles.containsKey(userId) ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing());
        return result.outcome() == IdentityOutcome.SUCCEEDED
                ? CredentialOperationResult.succeeded()
                : CredentialOperationResult.rejected(result.code());
    }

    @Override
    public CredentialOperationResult requestPasswordReset(UUID userId) {
        IdentityCommandResult result = answer(Operation.REQUEST_PASSWORD_RESET, userId,
                () -> profiles.containsKey(userId) ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing());
        return result.outcome() == IdentityOutcome.SUCCEEDED
                ? CredentialOperationResult.succeeded()
                : CredentialOperationResult.rejected(result.code());
    }

    @Override
    public CredentialOperationResult confirmPasswordReset(UUID userId, String code, String newPassword) {
        IdentityCommandResult result = answer(Operation.CONFIRM_PASSWORD_RESET, userId,
                () -> profiles.containsKey(userId) ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing());
        return result.outcome() == IdentityOutcome.SUCCEEDED
                ? CredentialOperationResult.succeeded()
                : CredentialOperationResult.rejected(result.code());
    }

    @Override
    public IdentityCommandResult adminResetPassword(UUID userId) {
        return answer(Operation.ADMIN_RESET_PASSWORD, userId,
                () -> profiles.containsKey(userId) ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing());
    }

    @Override
    public IdentityCommandResult deleteSoftwareToken(UUID userId) {
        return answer(Operation.DELETE_SOFTWARE_TOKEN, userId,
                () -> profiles.containsKey(userId) ? IdentityCommandResult.succeeded() : IdentityCommandResult.profileMissing());
    }

    /** Only {@link #scriptThrow} applies to this read: a queued supplier throws before any result exists. */
    @Override
    public Optional<IdentityProfile> findUser(UUID userId) {
        record(Operation.FIND_USER, userId);
        Deque<Supplier<IdentityCommandResult>> queued = scripted.get(key(Operation.FIND_USER, userId));
        Supplier<IdentityCommandResult> next = queued == null ? null : queued.pollFirst();
        if (next != null) {
            next.get();
        }
        return Optional.ofNullable(profiles.get(userId)).map(profile -> new IdentityProfile(
                profile.subject, profile.enabled, profile.passwordChangeRequired, profile.totpActive));
    }

    private IdentityCommandResult setEnabled(UUID userId, boolean enabled) {
        HeldProfile profile = profiles.get(userId);
        if (profile == null) {
            return IdentityCommandResult.profileMissing();
        }
        profile.enabled = enabled;
        return IdentityCommandResult.succeeded();
    }

    private IdentityCommandResult answer(Operation operation, UUID userId, Supplier<IdentityCommandResult> byDefault) {
        record(operation, userId);
        Deque<Supplier<IdentityCommandResult>> queued = scripted.get(key(operation, userId));
        Supplier<IdentityCommandResult> next = queued == null ? null : queued.pollFirst();
        return next == null ? byDefault.get() : next.get();
    }

    private synchronized void record(Operation operation, UUID userId) {
        calls.add(new Call(operation, userId));
    }

    private Deque<Supplier<IdentityCommandResult>> queue(Operation operation, UUID userId) {
        return scripted.computeIfAbsent(key(operation, userId), key -> new ArrayDeque<>());
    }

    private static String key(Operation operation, UUID userId) {
        return operation + ":" + userId;
    }
}
