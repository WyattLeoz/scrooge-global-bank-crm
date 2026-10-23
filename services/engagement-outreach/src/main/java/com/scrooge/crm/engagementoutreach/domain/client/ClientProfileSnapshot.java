package com.scrooge.crm.engagementoutreach.domain.client;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Local read model of the client fields the rules need (ADR 0002). Synced from Client and Account
 * Management, or written by the demo seed. Holds no NRIC, email, phone, address or gender.
 */
@Entity
@Table(name = "client_profile_snapshot")
public class ClientProfileSnapshot {

    @Id
    private UUID clientId;

    private String legalEntityId;

    private String owningAgentId;

    private String displayName;

    private LocalDate dateOfBirth;

    /** Client creation date in Singapore time. */
    private LocalDate relationshipStart;

    @Enumerated(EnumType.STRING)
    private ClientLifecycle clientLifecycle;

    @Enumerated(EnumType.STRING)
    private VerificationStatus verificationStatus;

    /** {@code Savings}, {@code Checking} or {@code Business}, as Account Management names them. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> accountTypes;

    private int activeAccountCount;

    /** Sum of initial deposits in SGD. Not a balance. */
    private BigDecimal totalInitialDeposit;

    @Enumerated(EnumType.STRING)
    @Column(name = "source")
    private SnapshotSource source;

    private Instant syncedAt;

    protected ClientProfileSnapshot() {
    }

    public ClientProfileSnapshot(UUID clientId, String legalEntityId, String owningAgentId, String displayName,
            LocalDate dateOfBirth, LocalDate relationshipStart, ClientLifecycle clientLifecycle,
            VerificationStatus verificationStatus, List<String> accountTypes, int activeAccountCount,
            BigDecimal totalInitialDeposit, SnapshotSource source, Instant syncedAt) {
        this.clientId = clientId;
        this.legalEntityId = legalEntityId;
        this.owningAgentId = owningAgentId;
        this.displayName = displayName;
        this.dateOfBirth = dateOfBirth;
        this.relationshipStart = relationshipStart;
        this.clientLifecycle = clientLifecycle;
        this.verificationStatus = verificationStatus;
        this.accountTypes = List.copyOf(accountTypes);
        this.activeAccountCount = activeAccountCount;
        this.totalInitialDeposit = totalInitialDeposit;
        this.source = source;
        this.syncedAt = syncedAt;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getLegalEntityId() {
        return legalEntityId;
    }

    public String getOwningAgentId() {
        return owningAgentId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public LocalDate getDateOfBirth() {
        return dateOfBirth;
    }

    public LocalDate getRelationshipStart() {
        return relationshipStart;
    }

    public ClientLifecycle getClientLifecycle() {
        return clientLifecycle;
    }

    public VerificationStatus getVerificationStatus() {
        return verificationStatus;
    }

    public List<String> getAccountTypes() {
        return List.copyOf(accountTypes);
    }

    public int getActiveAccountCount() {
        return activeAccountCount;
    }

    public BigDecimal getTotalInitialDeposit() {
        return totalInitialDeposit;
    }

    public SnapshotSource getSource() {
        return source;
    }

    public Instant getSyncedAt() {
        return syncedAt;
    }
}
