package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * A CRM user. Authoritative for role and account status; Cognito remains
 * authoritative for credentials and MFA and appears here only as an opaque
 * subject reference.
 *
 * <p>{@link #id} is the stable identifier other domains hold. It is never derived
 * from the email, never reused, and survives disabling, deletion and email
 * changes, so historical audit attribution stays correct.
 */
@Entity
@Table(name = "crm_user")
public class CrmUser {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** Null between invitation and successful Cognito provisioning. */
    @Column(name = "cognito_sub", length = 255)
    private String cognitoSub;

    @Column(name = "first_name", nullable = false, length = 50)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 50)
    private String lastName;

    /** As entered, for display. */
    @Column(name = "email", nullable = false, length = 255)
    private String email;

    /** Lower-cased. Carries the unique index that implements email reservation. */
    @Column(name = "email_normalized", nullable = false, length = 255)
    private String emailNormalized;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AccountStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Tokens authenticated in or before this second cannot establish a new CRM session. */
    @Column(name = "authentication_not_before")
    private Instant authenticationNotBefore;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** Null until password setup and verified TOTP enrolment both complete. */
    @Column(name = "onboarding_completed_at")
    private Instant onboardingCompletedAt;

    /** All three transition fields are nullable together outside a credential transition. */
    @Column(name = "credential_transition_id")
    private UUID credentialTransitionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "credential_transition_type", length = 40)
    private CredentialTransitionType credentialTransitionType;

    @Column(name = "credential_transition_started_at")
    private Instant credentialTransitionStartedAt;

    /** The last place allocated in this user's identity-command commit order. */
    @Column(name = "identity_command_sequence", nullable = false)
    private long identityCommandSequence;

    /**
     * Optimistic lock. Sensitive writes must be ordered against concurrent role
     * and account-status changes; a bare read-then-write inside one transaction is
     * not sufficient on its own.
     */
    @Version
    @Column(name = "version", nullable = false)
    private long version;

    /** For JPA only. */
    protected CrmUser() {
    }

    private CrmUser(UUID id, String firstName, String lastName, String email, Role role, Instant now) {
        this.id = Objects.requireNonNull(id, "id");
        this.firstName = Objects.requireNonNull(firstName, "firstName");
        this.lastName = Objects.requireNonNull(lastName, "lastName");
        // Trimmed, as the reservation policy trims before validating: the stored presentation value and
        // its comparison key must describe the same address.
        this.email = Objects.requireNonNull(email, "email").trim();
        this.emailNormalized = normalizeEmail(email);
        this.role = Objects.requireNonNull(role, "role");
        this.status = AccountStatus.PENDING;
        this.createdAt = Objects.requireNonNull(now, "now");
        this.updatedAt = now;
    }

    /**
     * Creates an invited user, pending password setup and verified TOTP enrolment.
     *
     * <p>Rejects {@link Role#ROOT_ADMIN}: root is never created through an ordinary
     * path, only by the one-time bootstrap process.
     */
    public static CrmUser invite(UUID id, String firstName, String lastName, String email, Role role, Instant now) {
        if (!role.isAssignable()) {
            throw new IllegalArgumentException("role is not assignable through the ordinary path: " + role);
        }
        return new CrmUser(id, firstName, lastName, email, role, now);
    }

    /** Creates the single global root. Reachable only from the bootstrap process. */
    public static CrmUser bootstrapRoot(UUID id, String firstName, String lastName, String email, Instant now) {
        return new CrmUser(id, firstName, lastName, email, Role.ROOT_ADMIN, now);
    }

    /**
     * Case-insensitive comparison key for the login email.
     *
     * <p>Case only. Provider-specific dot and plus-address equivalence is
     * deliberately not applied — treating {@code a.b@x.com} and {@code ab@x.com}
     * as one login is a Gmail behaviour, not a general rule, and assuming it would
     * wrongly reject legitimate addresses elsewhere.
     */
    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    /** Whether this user may hold protected CRM access right now. */
    public boolean permitsProtectedAccess() {
        return status.permitsProtectedAccess() && credentialTransitionId == null;
    }

    public void renameTo(String newFirstName, String newLastName, Instant now) {
        requireNotDeleted("rename");
        String requiredFirstName = Objects.requireNonNull(newFirstName, "newFirstName");
        String requiredLastName = Objects.requireNonNull(newLastName, "newLastName");
        Instant changedAt = Objects.requireNonNull(now, "now");
        this.firstName = requiredFirstName;
        this.lastName = requiredLastName;
        this.updatedAt = changedAt;
    }

    /**
     * Records the identity-provider subject once the provider profile exists.
     *
     * <p>Set when the dispatcher's {@code CREATE_USER} succeeds, while the account is still
     * pending. Binding the same subject again is a no-op, so a replayed provisioning converges; a
     * different subject means the provider holds a profile that is not this user's, and is refused
     * rather than overwritten. {@code uq_crm_user_cognito_sub} is the database guard against two
     * users holding one subject.
     */
    public void bindIdentitySubject(String subject, Instant now) {
        requireNotDeleted("bind an identity subject to");
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("subject must not be blank");
        }
        Instant boundAt = Objects.requireNonNull(now, "now");
        if (subject.equals(cognitoSub)) {
            return;
        }
        if (cognitoSub != null) {
            throw new IllegalStateException("a different identity subject is already bound to user " + id);
        }
        this.cognitoSub = subject;
        this.updatedAt = boundAt;
    }

    /**
     * Allocates the next place in this user's identity-command commit order.
     *
     * <p>Only {@link IdentityCommandService} calls this, and only while its transaction holds this
     * row's pessimistic lock. That lock is held until the transaction commits, so no other
     * transaction can allocate the next place until this one has committed or rolled back: the
     * order allocated is the order committed, and a rolled-back allocation is undone with the
     * command it numbered. Deliberately allowed on a deleted user, whose deletion enqueues its
     * provider disable after the status change, in the same transaction. Not a profile change, so
     * {@code updatedAt} is left alone.
     */
    public long allocateIdentityCommandSequence() {
        identityCommandSequence++;
        return identityCommandSequence;
    }

    /**
     * Completes onboarding once password setup and TOTP enrolment are verified.
     *
     * <p>The verified subject must be the one provisioning bound. Binding goes through
     * {@link #bindIdentitySubject}, so an equal subject is a no-op, an unbound user is bound, and a
     * different subject is refused before anything changes - a token for another provider profile can
     * never take over this account.
     */
    public void activate(String verifiedCognitoSub, Instant now) {
        if (status != AccountStatus.PENDING) {
            throw new IllegalStateException("only a pending account can be activated, was " + status);
        }
        Instant completedAt = Objects.requireNonNull(now, "now");
        bindIdentitySubject(verifiedCognitoSub, completedAt);
        this.status = AccountStatus.ACTIVE;
        this.onboardingCompletedAt = completedAt;
        this.updatedAt = completedAt;
    }

    public void disable(Instant now) {
        requireNotRoot("disable");
        requireNotDeleted("disable");
        if (status != AccountStatus.ACTIVE) {
            throw new IllegalStateException("only an active account can be disabled, was " + status);
        }
        Instant changedAt = Objects.requireNonNull(now, "now");
        this.status = AccountStatus.DISABLED;
        this.updatedAt = changedAt;
        revokeAuthenticationAt(changedAt);
    }

    public void enable(Instant now) {
        requireNotDeleted("enable");
        if (status != AccountStatus.DISABLED) {
            throw new IllegalStateException("only a disabled account can be enabled, was " + status);
        }
        Instant changedAt = Objects.requireNonNull(now, "now");
        this.status = AccountStatus.ACTIVE;
        this.updatedAt = changedAt;
        revokeAuthenticationAt(changedAt);
    }

    /**
     * Soft-deletes. Terminal and irreversible: the row, the stable ID, the audit
     * attribution and the email reservation all survive, but no path returns this
     * account to any other status.
     */
    public void softDelete(Instant now) {
        requireNotRoot("delete");
        requireNotDeleted("delete");
        Instant deletedAt = Objects.requireNonNull(now, "now");
        this.status = AccountStatus.DELETED;
        this.deletedAt = deletedAt;
        revokeAuthenticationAt(deletedAt);
        this.updatedAt = deletedAt;
    }

    /** Advances the barrier even when no session row exists yet for an issued token. */
    public void revokeAuthenticationAt(Instant at) {
        Instant cutoff = Objects.requireNonNull(at, "at");
        if (authenticationNotBefore == null || cutoff.isAfter(authenticationNotBefore)) {
            authenticationNotBefore = cutoff;
        }
    }

    public boolean rejectsAuthentication(Instant authenticatedAt) {
        return authenticationNotBefore != null
                && !Objects.requireNonNull(authenticatedAt, "authenticatedAt")
                        .isAfter(authenticationNotBefore.truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
    }

    private void requireNotDeleted(String operation) {
        if (status.isTerminal()) {
            throw new IllegalStateException("cannot " + operation + " a deleted account: " + id);
        }
    }

    private void requireNotRoot(String operation) {
        if (role == Role.ROOT_ADMIN) {
            throw new IllegalStateException("cannot " + operation + " the root account: " + id);
        }
    }

    public void beginCredentialTransition(UUID transitionId, CredentialTransitionType type, Instant now) {
        requireNotDeleted("start a credential transition for");
        if (credentialTransitionId != null) {
            throw new IllegalStateException("credential transition already active: " + credentialTransitionId);
        }
        UUID requiredTransitionId = Objects.requireNonNull(transitionId, "transitionId");
        CredentialTransitionType requiredType = Objects.requireNonNull(type, "type");
        Instant startedAt = Objects.requireNonNull(now, "now");
        credentialTransitionId = requiredTransitionId;
        credentialTransitionType = requiredType;
        credentialTransitionStartedAt = startedAt;
        updatedAt = startedAt;
    }

    public void clearCredentialTransition(UUID transitionId, Instant now) {
        requireNotDeleted("clear a credential transition for");
        UUID requiredTransitionId = Objects.requireNonNull(transitionId, "transitionId");
        Instant completedAt = Objects.requireNonNull(now, "now");
        if (!Objects.equals(credentialTransitionId, requiredTransitionId)) {
            throw new IllegalStateException("credential transition does not match: " + requiredTransitionId);
        }
        credentialTransitionId = null;
        credentialTransitionType = null;
        credentialTransitionStartedAt = null;
        updatedAt = completedAt;
    }

    /** Replaces the verified login identifier while retaining the immutable CRM identity. */
    public void changeLoginEmail(String newEmail, Instant now) {
        requireNotDeleted("change the login email of");
        String requiredEmail = Objects.requireNonNull(newEmail, "newEmail").trim();
        String normalized = normalizeEmail(requiredEmail);
        if (normalized.equals(emailNormalized)) {
            throw new IllegalArgumentException("login email is already current");
        }
        email = requiredEmail;
        emailNormalized = normalized;
        updatedAt = Objects.requireNonNull(now, "now");
    }

    public void promoteToAdmin(Instant now) {
        requireNotDeleted("promote");
        if (role != Role.AGENT || status != AccountStatus.ACTIVE) {
            throw new IllegalStateException("only an active Agent can be promoted");
        }
        Instant changedAt = Objects.requireNonNull(now, "now");
        role = Role.ADMIN;
        updatedAt = changedAt;
    }

    public UUID id() {
        return id;
    }

    public String cognitoSub() {
        return cognitoSub;
    }

    public String firstName() {
        return firstName;
    }

    public String lastName() {
        return lastName;
    }

    public String email() {
        return email;
    }

    public String emailNormalized() {
        return emailNormalized;
    }

    public Role role() {
        return role;
    }

    public AccountStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public Instant deletedAt() {
        return deletedAt;
    }

    public long version() {
        return version;
    }

    public Instant onboardingCompletedAt() {
        return onboardingCompletedAt;
    }

    public UUID credentialTransitionId() {
        return credentialTransitionId;
    }

    public CredentialTransitionType credentialTransitionType() {
        return credentialTransitionType;
    }

    public Instant credentialTransitionStartedAt() {
        return credentialTransitionStartedAt;
    }

    public long identityCommandSequence() {
        return identityCommandSequence;
    }
}
