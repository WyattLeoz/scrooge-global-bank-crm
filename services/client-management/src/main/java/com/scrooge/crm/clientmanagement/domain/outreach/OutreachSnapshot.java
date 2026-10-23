package com.scrooge.crm.clientmanagement.domain.outreach;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Minimal internal facts only: no contact details, NRIC, balances or transaction history. */
public final class OutreachSnapshot {
    private OutreachSnapshot() { }
    @Schema(name = "OutreachSnapshotManifest", requiredProperties = {"schemaVersion", "snapshotId", "legalEntityId", "capturedAt", "expiresAt", "totalClients"})
    public record Manifest(int schemaVersion, UUID snapshotId, String legalEntityId,
            Instant capturedAt, Instant expiresAt, int totalClients) { }
    public record Created(Manifest manifest, boolean replayed) { }
    @Schema(name = "OutreachClientFacts", requiredProperties = {"clientId", "legalEntityId", "owningAgentId", "displayName", "dateOfBirth", "relationshipStart", "clientLifecycle", "verificationStatus", "accountTypes", "activeAccountCount", "totalInitialDeposit"})
    public record ClientFacts(UUID clientId, String legalEntityId, String owningAgentId,
            String displayName, LocalDate dateOfBirth, LocalDate relationshipStart,
            String clientLifecycle, String verificationStatus, List<String> accountTypes,
            @Schema(description = "All non-deleted accounts for the same client and entity, regardless of status", minimum = "0") int activeAccountCount,
            @Schema(description = "Exact sum of original non-deleted SGD deposits, including zero; decimal string with four fractional digits") String totalInitialDeposit) {
        public ClientFacts { accountTypes = List.copyOf(accountTypes); }
    }
    @Schema(name = "OutreachSnapshotPage", requiredProperties = {"schemaVersion", "snapshotId", "legalEntityId", "capturedAt", "expiresAt", "totalClients", "items", "nextCursor"})
    public record Page(int schemaVersion, UUID snapshotId, String legalEntityId,
            Instant capturedAt, Instant expiresAt, int totalClients,
            List<ClientFacts> items, @Schema(types = {"string", "null"}, description = "Opaque cursor; null at the terminal page") String nextCursor) {
        public Page { items = List.copyOf(items); }
    }
}
