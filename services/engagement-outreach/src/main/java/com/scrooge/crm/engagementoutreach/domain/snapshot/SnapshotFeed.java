package com.scrooge.crm.engagementoutreach.domain.snapshot;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface SnapshotFeed {
    Manifest capture(UUID originalKey);
    Page page(Manifest manifest, String cursor, int size);

    record Manifest(int schemaVersion, UUID snapshotId, String legalEntityId, Instant capturedAt,
            Instant expiresAt, int totalClients) {
        public void validate(String entity, Instant now) {
            require(schemaVersion == 1 && snapshotId != null && entity.equals(legalEntityId)
                    && capturedAt != null && expiresAt != null && totalClients >= 0);
            require(!capturedAt.isAfter(now) && expiresAt.equals(capturedAt.plus(Duration.ofHours(24))));
            if (!now.isBefore(expiresAt)) throw new SnapshotFault(SnapshotFault.Kind.EXPIRED);
            if (!now.isBefore(capturedAt.plus(Duration.ofHours(1)))) throw new SnapshotFault(SnapshotFault.Kind.STALE);
        }
    }
    record Facts(UUID clientId, String legalEntityId, String owningAgentId, String displayName,
            LocalDate dateOfBirth, LocalDate relationshipStart, String clientLifecycle,
            String verificationStatus, List<String> accountTypes, int activeAccountCount,
            String totalInitialDeposit) {
        public Facts {
            if (accountTypes != null) accountTypes = List.copyOf(accountTypes);
            // Client Management's document-review states are not identity approval. Project
            // these known states onto our existing read model; unknown states still fail validation.
            if ("PENDING_SUBMISSION".equals(verificationStatus) || "PROCESSING".equals(verificationStatus)
                    || "MANUAL_REVIEW_REQUIRED".equals(verificationStatus)) verificationStatus = "UNVERIFIED";
        }
        public void validate(Manifest manifest) {
            var date = manifest.capturedAt().atZone(ZoneId.of("Asia/Singapore")).toLocalDate();
            require(clientId != null && manifest.legalEntityId().equals(legalEntityId)
                    && text(owningAgentId, 100) && text(displayName, 101) && dateOfBirth != null
                    && relationshipStart != null && !dateOfBirth.isAfter(date) && !relationshipStart.isAfter(date)
                    && Set.of("INACTIVE", "ACTIVE", "DELETED").contains(clientLifecycle == null ? "" : clientLifecycle)
                    && Set.of("UNVERIFIED", "APPROVED").contains(verificationStatus == null ? "" : verificationStatus)
                    && accountTypes != null && activeAccountCount >= 0 && totalInitialDeposit != null
                    && totalInitialDeposit.matches("(?:0|[1-9][0-9]*)[.][0-9]{4}"));
            require(accountTypes.stream().allMatch(t -> text(t, 40))
                    && new HashSet<>(accountTypes).size() == accountTypes.size());
            require(new BigDecimal(totalInitialDeposit).signum() >= 0);
        }
    }
    record Page(int schemaVersion, UUID snapshotId, String legalEntityId, Instant capturedAt,
            Instant expiresAt, int totalClients, List<Facts> items, String nextCursor) {
        public Page { if (items != null) items = List.copyOf(items); }
        public Manifest manifest() { return new Manifest(schemaVersion, snapshotId, legalEntityId, capturedAt, expiresAt, totalClients); }
        public void validate(Manifest expected, int size) {
            require(expected.equals(manifest()) && items != null && items.size() <= size);
            require(nextCursor == null || text(nextCursor, 2048));
            require(!items.isEmpty() || (expected.totalClients() == 0 && nextCursor == null));
            items.forEach(f -> { require(f != null); f.validate(expected); });
        }
    }
    static void require(boolean valid) { if (!valid) throw new SnapshotFault(SnapshotFault.Kind.INVALID); }
    static boolean text(String value, int max) { return value != null && !value.isBlank() && value.length() <= max; }
    /** Java UUID.compareTo uses signed ordering; PostgreSQL UUID uses unsigned byte ordering. */
    static int compare(UUID a, UUID b) {
        int high = Long.compareUnsigned(a.getMostSignificantBits(), b.getMostSignificantBits());
        return high == 0 ? Long.compareUnsigned(a.getLeastSignificantBits(), b.getLeastSignificantBits()) : high;
    }
}
