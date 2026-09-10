package com.scrooge.crm.usermanagement.domain;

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

    @Column(name = "deleted_at")
    private Instant deletedAt;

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
        this.email = Objects.requireNonNull(email, "email");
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
        return status.permitsProtectedAccess();
    }

    public void renameTo(String newFirstName, String newLastName, Instant now) {
        this.firstName = Objects.requireNonNull(newFirstName, "newFirstName");
        this.lastName = Objects.requireNonNull(newLastName, "newLastName");
        this.updatedAt = now;
    }

    /** Completes onboarding once password setup and TOTP enrolment are verified. */
    public void activate(String verifiedCognitoSub, Instant now) {
        if (status != AccountStatus.PENDING) {
            throw new IllegalStateException("only a pending account can be activated, was " + status);
        }
        this.cognitoSub = Objects.requireNonNull(verifiedCognitoSub, "verifiedCognitoSub");
        this.status = AccountStatus.ACTIVE;
        this.updatedAt = now;
    }

    public void disable(Instant now) {
        requireNotDeleted("disable");
        this.status = AccountStatus.DISABLED;
        this.updatedAt = now;
    }

    public void enable(Instant now) {
        requireNotDeleted("enable");
        this.status = AccountStatus.ACTIVE;
        this.updatedAt = now;
    }

    /**
     * Soft-deletes. Terminal and irreversible: the row, the stable ID, the audit
     * attribution and the email reservation all survive, but no path returns this
     * account to any other status.
     */
    public void softDelete(Instant now) {
        requireNotDeleted("delete");
        this.status = AccountStatus.DELETED;
        this.deletedAt = now;
        this.updatedAt = now;
    }

    private void requireNotDeleted(String operation) {
        if (status.isTerminal()) {
            throw new IllegalStateException("cannot " + operation + " a deleted account: " + id);
        }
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
}
