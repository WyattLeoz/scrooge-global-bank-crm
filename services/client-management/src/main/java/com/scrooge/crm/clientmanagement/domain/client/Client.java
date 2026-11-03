package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.client.NricProtectionPort.ProtectedNric;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "client")
public class Client {

    @Id
    @Column(name = "record_id", nullable = false, updatable = false)
    private UUID recordId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Column(name = "owning_agent_id", nullable = false, length = 100)
    private String owningAgentId;

    @Column(name = "first_name", nullable = false, length = 50)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 50)
    private String lastName;

    @Column(name = "date_of_birth", nullable = false)
    private LocalDate dateOfBirth;

    @Enumerated(EnumType.STRING)
    @Column(name = "gender", nullable = false, length = 20)
    private Gender gender;

    @Column(name = "email_normalized", nullable = false, length = 254)
    private String emailNormalized;

    @Column(name = "phone_canonical", nullable = false, length = 16)
    private String phoneCanonical;

    @Column(name = "address", nullable = false, length = 100)
    private String address;

    @Column(name = "city", nullable = false, length = 50)
    private String city;

    @Column(name = "state", nullable = false, length = 50)
    private String state;

    @Column(name = "country", nullable = false, length = 50)
    private String country;

    @Column(name = "postal_code", nullable = false, length = 10)
    private String postalCode;

    // NRIC/FIN, never in plaintext: ciphertext bound to this row, an index hash and the last 4 for the
    // mask. All four are null on clients created before NRIC was recorded (V33 keeps them together).
    @Column(name = "nric_ciphertext")
    private byte[] nricCiphertext;

    @Column(name = "nric_key_id", length = 64)
    private String nricKeyId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "nric_hmac", length = 64)
    private String nricHmac;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "nric_last4", length = 4)
    private String nricLast4;

    @Enumerated(EnumType.STRING)
    @Column(name = "lifecycle", nullable = false, length = 16)
    private ClientLifecycle lifecycle;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_status", nullable = false, length = 32)
    private VerificationStatus verificationStatus;

    @Column(name = "verified_by", length = 100)
    private String verifiedBy;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "verified_profile_version")
    private Long verifiedProfileVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // Nullable because active records have not been soft-deleted.
    @Column(name = "deleted_at")
    private Instant deletedAt;

    // Null unless the client was erased (V38); the row is then a tombstone with no personal data.
    @Column(name = "erased_at")
    private Instant erasedAt;

    @Version
    @Column(name = "record_version", nullable = false)
    private long recordVersion;

    protected Client() {
    }

    private Client(
        UUID recordId,
        ClientId clientId,
        String legalEntityId,
        String owningAgentId,
        ClientProfile profile,
        Instant now
    ) {
        this.recordId = recordId;
        this.clientId = clientId.value();
        this.legalEntityId = legalEntityId;
        this.owningAgentId = owningAgentId;
        this.firstName = profile.firstName().value();
        this.lastName = profile.lastName().value();
        this.dateOfBirth = profile.dateOfBirth();
        this.gender = profile.gender();
        this.emailNormalized = profile.email().value();
        this.phoneCanonical = profile.phoneNumber().value();
        this.address = profile.postalAddress().address();
        this.city = profile.postalAddress().city();
        this.state = profile.postalAddress().state();
        this.country = profile.postalAddress().country();
        this.postalCode = profile.postalAddress().postalCode();
        this.lifecycle = ClientLifecycle.INACTIVE;
        this.verificationStatus = VerificationStatus.UNVERIFIED;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static Client create(
        ClientId clientId,
        String legalEntityId,
        String owningAgentId,
        ClientProfile profile,
        Instant now
    ) {
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legal entity ID is required");
        }
        if (owningAgentId == null || owningAgentId.isBlank()) {
            throw new IllegalArgumentException("owning agent ID is required");
        }
        if (profile == null || now == null) {
            throw new IllegalArgumentException("profile and time are required");
        }
        return new Client(UUID.randomUUID(), clientId, legalEntityId, owningAgentId, profile, now);
    }

    public UUID recordId() {
        return recordId;
    }

    public ClientId clientId() {
        return new ClientId(clientId);
    }

    public String legalEntityId() {
        return legalEntityId;
    }

    public String owningAgentId() {
        return owningAgentId;
    }

    public ClientLifecycle lifecycle() {
        return lifecycle;
    }

    public VerificationStatus verificationStatus() {
        return verificationStatus;
    }

    public String emailNormalized() {
        return emailNormalized;
    }

    public String phoneCanonical() {
        return phoneCanonical;
    }

    public String firstName() {
        return firstName;
    }

    public String lastName() {
        return lastName;
    }

    public LocalDate dateOfBirth() {
        return dateOfBirth;
    }

    public Gender gender() {
        return gender;
    }

    public String address() {
        return address;
    }

    public String city() {
        return city;
    }

    public String state() {
        return state;
    }

    public String country() {
        return country;
    }

    public String postalCode() {
        return postalCode;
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

    public Instant erasedAt() {
        return erasedAt;
    }

    public boolean isErased() {
        return erasedAt != null;
    }

    public String verifiedBy() {
        return verifiedBy;
    }

    public Instant verifiedAt() {
        return verifiedAt;
    }

    public Long verifiedProfileVersion() {
        return verifiedProfileVersion;
    }

    public long recordVersion() {
        return recordVersion;
    }

    /** The index hash of the client's NRIC/FIN, or null when none is recorded. */
    public String nricHmac() {
        return nricHmac;
    }

    /** The last three digits and check letter of the NRIC/FIN, or null when none is recorded. */
    public String nricLast4() {
        return nricLast4;
    }

    /** {@code *****567A}, or null when no NRIC/FIN is recorded. */
    public String nricMasked() {
        return Nric.mask(nricLast4);
    }

    public boolean hasNric() {
        return nricHmac != null;
    }

    /** True when {@code nric} would change what is recorded (by index hash, so never by plaintext). */
    public boolean nricDiffers(ProtectedNric nric) {
        return nric != null && !nric.hmac().equals(nricHmac);
    }

    /**
     * Records the NRIC/FIN. Callers protect it with this client's legal entity and client ID, which the
     * ciphertext's AAD binds it to.
     */
    public void recordNric(ProtectedNric nric) {
        if (nric == null) {
            throw new IllegalArgumentException("NRIC/FIN is required");
        }
        this.nricCiphertext = nric.ciphertext().ciphertext();
        this.nricKeyId = nric.ciphertext().keyId();
        this.nricHmac = nric.hmac();
        this.nricLast4 = nric.last4();
    }

    /** The audited NRIC/FIN change, masked on both sides; empty when the value is the same. */
    public List<FieldChange> detectNricChange(ProtectedNric newNric) {
        if (!nricDiffers(newNric)) {
            return List.of();
        }
        return List.of(new FieldChange("nric", nricMasked(), newNric.masked()));
    }

    public ClientProfile profile() {
        return new ClientProfile(
            new PersonName(firstName),
            new PersonName(lastName),
            dateOfBirth,
            gender,
            new EmailAddress(emailNormalized),
            new PhoneNumber(phoneCanonical),
            new PostalAddress(address, city, state, country, postalCode)
        );
    }

    public boolean verify(String verifierId, Instant verifiedAt) {
        if (lifecycle == ClientLifecycle.DELETED) {
            throw new IllegalStateException("Cannot verify a deleted client");
        }
        if (verificationStatus == VerificationStatus.APPROVED) {
            return false;
        }
        if (verifierId == null || verifierId.isBlank()) {
            throw new IllegalArgumentException("Verifier ID is required");
        }
        if (verifiedAt == null) {
            throw new IllegalArgumentException("Verification timestamp is required");
        }
        this.verificationStatus = VerificationStatus.APPROVED;
        this.lifecycle = ClientLifecycle.ACTIVE;
        this.verifiedBy = verifierId;
        this.verifiedAt = verifiedAt;
        this.verifiedProfileVersion = this.recordVersion;
        this.updatedAt = verifiedAt;
        return true;
    }

    public void markPendingSubmission(Instant now) {
        if (lifecycle == ClientLifecycle.DELETED) {
            throw new IllegalStateException("Cannot update a deleted client");
        }
        if (verificationStatus == VerificationStatus.APPROVED) {
            return;
        }
        if (now == null) {
            throw new IllegalArgumentException("Timestamp is required");
        }
        this.verificationStatus = VerificationStatus.PENDING_SUBMISSION;
        this.updatedAt = now;
    }

    public void markProcessing(Instant now) {
        if (lifecycle == ClientLifecycle.DELETED) {
            throw new IllegalStateException("Cannot update a deleted client");
        }
        if (verificationStatus == VerificationStatus.APPROVED) {
            return;
        }
        if (now == null) {
            throw new IllegalArgumentException("Timestamp is required");
        }
        this.verificationStatus = VerificationStatus.PROCESSING;
        this.updatedAt = now;
    }

    public void markManualReviewRequired(Instant now) {
        if (lifecycle == ClientLifecycle.DELETED) {
            throw new IllegalStateException("Cannot update a deleted client");
        }
        if (verificationStatus == VerificationStatus.APPROVED) {
            return;
        }
        if (now == null) {
            throw new IllegalArgumentException("Timestamp is required");
        }
        this.verificationStatus = VerificationStatus.MANUAL_REVIEW_REQUIRED;
        this.updatedAt = now;
    }

    /**
     * Every audited profile field as a change: from nothing when the client is created, or to
     * nothing when it is deleted. Attribute names match {@link #detectChanges}.
     */
    public List<FieldChange> profileFields(boolean removed) {
        String[][] fields = {
            {"firstName", firstName},
            {"lastName", lastName},
            {"dateOfBirth", dateOfBirth == null ? null : dateOfBirth.toString()},
            {"gender", gender == null ? null : gender.name()},
            {"email", emailNormalized},
            {"phoneNumber", phoneCanonical},
            {"address", address},
            {"city", city},
            {"state", state},
            {"country", country},
            {"postalCode", postalCode},
            {"nric", nricMasked()},
            {"verificationStatus", verificationStatus == null ? null : verificationStatus.name()},
        };
        List<FieldChange> changes = new ArrayList<>(fields.length);
        for (String[] field : fields) {
            changes.add(removed
                ? new FieldChange(field[0], field[1], null)
                : new FieldChange(field[0], null, field[1]));
        }
        return Collections.unmodifiableList(changes);
    }

    public List<FieldChange> detectChanges(ClientProfile newProfile) {
        if (newProfile == null) {
            throw new IllegalArgumentException("Profile is required");
        }
        List<FieldChange> changes = new ArrayList<>();
        if (!Objects.equals(this.firstName, newProfile.firstName().value())) {
            changes.add(new FieldChange("firstName", this.firstName, newProfile.firstName().value()));
        }
        if (!Objects.equals(this.lastName, newProfile.lastName().value())) {
            changes.add(new FieldChange("lastName", this.lastName, newProfile.lastName().value()));
        }
        if (!Objects.equals(this.dateOfBirth, newProfile.dateOfBirth())) {
            changes.add(new FieldChange("dateOfBirth", this.dateOfBirth.toString(), newProfile.dateOfBirth().toString()));
        }
        if (!Objects.equals(this.gender, newProfile.gender())) {
            changes.add(new FieldChange("gender", this.gender.name(), newProfile.gender().name()));
        }
        if (!Objects.equals(this.emailNormalized, newProfile.email().value())) {
            changes.add(new FieldChange("email", this.emailNormalized, newProfile.email().value()));
        }
        if (!Objects.equals(this.phoneCanonical, newProfile.phoneNumber().value())) {
            changes.add(new FieldChange("phoneNumber", this.phoneCanonical, newProfile.phoneNumber().value()));
        }
        if (!Objects.equals(this.address, newProfile.postalAddress().address())) {
            changes.add(new FieldChange("address", this.address, newProfile.postalAddress().address()));
        }
        if (!Objects.equals(this.city, newProfile.postalAddress().city())) {
            changes.add(new FieldChange("city", this.city, newProfile.postalAddress().city()));
        }
        if (!Objects.equals(this.state, newProfile.postalAddress().state())) {
            changes.add(new FieldChange("state", this.state, newProfile.postalAddress().state()));
        }
        if (!Objects.equals(this.country, newProfile.postalAddress().country())) {
            changes.add(new FieldChange("country", this.country, newProfile.postalAddress().country()));
        }
        if (!Objects.equals(this.postalCode, newProfile.postalAddress().postalCode())) {
            changes.add(new FieldChange("postalCode", this.postalCode, newProfile.postalAddress().postalCode()));
        }
        return Collections.unmodifiableList(changes);
    }

    public void applyProfileUpdate(ClientProfile newProfile, Instant updatedAt) {
        applyProfileUpdate(newProfile, null, updatedAt);
    }

    /** Applies an edit; a non-null {@code newNric} replaces the recorded NRIC/FIN. */
    public void applyProfileUpdate(ClientProfile newProfile, ProtectedNric newNric, Instant updatedAt) {
        if (lifecycle == ClientLifecycle.DELETED) {
            throw new IllegalStateException("Cannot update a deleted client");
        }
        if (newProfile == null) {
            throw new IllegalArgumentException("Profile is required");
        }
        if (updatedAt == null) {
            throw new IllegalArgumentException("Update timestamp is required");
        }
        this.firstName = newProfile.firstName().value();
        this.lastName = newProfile.lastName().value();
        this.dateOfBirth = newProfile.dateOfBirth();
        this.gender = newProfile.gender();
        this.emailNormalized = newProfile.email().value();
        this.phoneCanonical = newProfile.phoneNumber().value();
        this.address = newProfile.postalAddress().address();
        this.city = newProfile.postalAddress().city();
        this.state = newProfile.postalAddress().state();
        this.country = newProfile.postalAddress().country();
        this.postalCode = newProfile.postalAddress().postalCode();
        if (newNric != null) {
            recordNric(newNric);
        }
        // Approval applies to the exact profile that was reviewed, not a later edit.
        this.verificationStatus = VerificationStatus.UNVERIFIED;
        this.lifecycle = ClientLifecycle.INACTIVE;
        this.verifiedBy = null;
        this.verifiedAt = null;
        this.verifiedProfileVersion = null;
        this.updatedAt = updatedAt;
    }

    public void softDelete(Instant deletedAt) {
        if (deletedAt == null) {
            throw new IllegalArgumentException("Deletion timestamp is required");
        }
        this.lifecycle = ClientLifecycle.DELETED;
        this.deletedAt = deletedAt;
        this.updatedAt = deletedAt;
    }

    /**
     * GDPR erasure: replaces every personal field with a placeholder that still satisfies the table's
     * checks, forgets the NRIC/FIN and leaves a soft-deleted tombstone. The IDs, owner, verification
     * outcome and times stay. The placeholder email and phone are derived from the client ID, so they
     * stay unique in the legal entity and never match a real address or number (E.164 has no +0).
     */
    public void erase(Instant erasedAt) {
        if (erasedAt == null) {
            throw new IllegalArgumentException("Erasure timestamp is required");
        }
        if (this.erasedAt != null) {
            throw new IllegalStateException("Client is already erased");
        }
        this.firstName = ERASED_NAME;
        this.lastName = ERASED_NAME;
        this.dateOfBirth = ERASED_DATE_OF_BIRTH;
        this.gender = Gender.PREFER_NOT_TO_SAY;
        this.emailNormalized = erasedEmail(clientId);
        this.phoneCanonical = erasedPhone(clientId);
        this.address = ERASED_NAME;
        this.city = ERASED_NAME;
        this.state = ERASED_REGION;
        this.country = ERASED_REGION;
        this.postalCode = ERASED_POSTAL_CODE;
        this.nricCiphertext = null;
        this.nricKeyId = null;
        this.nricHmac = null;
        this.nricLast4 = null;
        if (lifecycle != ClientLifecycle.DELETED) {
            this.lifecycle = ClientLifecycle.DELETED;
            this.deletedAt = erasedAt;
        }
        this.erasedAt = erasedAt;
        this.updatedAt = erasedAt;
    }

    static final String ERASED_NAME = "Erased";
    static final LocalDate ERASED_DATE_OF_BIRTH = LocalDate.of(1900, 1, 1);
    // ck_client_region_sg allows Singapore only; the placeholder names no real place beyond that.
    static final String ERASED_REGION = "Singapore";
    static final String ERASED_POSTAL_CODE = "000000";

    static String erasedEmail(UUID clientId) {
        return "erased-" + clientId + "@erased.invalid";
    }

    /** {@code +00} and 13 digits from the client ID: no real number starts with +0. */
    static String erasedPhone(UUID clientId) {
        long mixed = clientId.getMostSignificantBits() ^ clientId.getLeastSignificantBits();
        return "+00" + String.format("%013d", Long.remainderUnsigned(mixed, 10_000_000_000_000L));
    }

    /**
     * Moves ownership to another Agent as part of an approved promotion handover. Only the owner and
     * the update time change: lifecycle, verification and the recorded verifier describe the client
     * and stay exactly as they were.
     */
    public void transferOwnership(String newOwnerId, Instant updatedAt) {
        if (lifecycle == ClientLifecycle.DELETED) {
            throw new IllegalStateException("Cannot transfer a deleted client");
        }
        if (newOwnerId == null || newOwnerId.isBlank()) {
            throw new IllegalArgumentException("New owner is required");
        }
        if (newOwnerId.equals(this.owningAgentId)) {
            throw new IllegalArgumentException("The client already belongs to this Agent");
        }
        if (updatedAt == null) {
            throw new IllegalArgumentException("Update timestamp is required");
        }
        this.owningAgentId = newOwnerId;
        this.updatedAt = updatedAt;
    }
}

