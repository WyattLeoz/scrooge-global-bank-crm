package com.scrooge.crm.engagementoutreach.infrastructure.snapshot;

import static org.assertj.core.api.Assertions.*;
import com.scrooge.crm.engagementoutreach.domain.snapshot.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SnapshotFeedTest {
    static final Instant NOW = Instant.parse("2026-10-21T04:00:00Z");
    final SnapshotFeed.Manifest manifest = new SnapshotFeed.Manifest(1, UUID.randomUUID(), "sg", NOW, NOW.plusSeconds(86400), 1);
    @ParameterizedTest @ValueSource(strings = {"-1.0000", "1", "1.00", "NaN", "1e3", "01.0000"})
    void invalidMoneyNeverCoercesOrRounds(String amount) {
        var facts = new SnapshotFeed.Facts(UUID.randomUUID(), "sg", "agent", "Synthetic", LocalDate.of(1980,1,1),
                LocalDate.of(2020,1,1), "ACTIVE", "APPROVED", List.of("Savings"), 1, amount);
        assertThatThrownBy(() -> facts.validate(manifest)).isInstanceOf(SnapshotFault.class);
    }
    @Test void manifestRequiresExactSchemaEntityAndLifetime() {
        for (var candidate : List.of(
                new SnapshotFeed.Manifest(2, manifest.snapshotId(), "sg", NOW, NOW.plusSeconds(86400), 1),
                new SnapshotFeed.Manifest(1, manifest.snapshotId(), "other", NOW, NOW.plusSeconds(86400), 1),
                new SnapshotFeed.Manifest(1, manifest.snapshotId(), "sg", NOW, NOW.plusSeconds(86401), 1)))
            assertThatThrownBy(() -> candidate.validate("sg", NOW)).isInstanceOf(SnapshotFault.class);
        manifest.validate("sg", NOW.plusSeconds(3599));
        assertThatThrownBy(() -> manifest.validate("sg", NOW.plusSeconds(3600))).isInstanceOf(SnapshotFault.class);
    }
    @Test void postgresUuidOrderingIsUnsigned() {
        assertThat(SnapshotFeed.compare(UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff"),
                UUID.fromString("80000000-0000-0000-0000-000000000000"))).isNegative();
    }
    @ParameterizedTest @ValueSource(strings = {"APPROVED", "UNVERIFIED", "REJECTED", "UNKNOWN", "approved", ""})
    void onlyKnownSourceApprovalStatesPassWithoutPromotion(String status) {
        var facts = new SnapshotFeed.Facts(UUID.randomUUID(), "sg", "agent", "Synthetic", LocalDate.of(1980,1,1),
                LocalDate.of(2020,1,1), "INACTIVE", status, List.of(), 0, "0.0000");
        assertThat(facts.verificationStatus()).isEqualTo(status);
        if (Set.of("APPROVED", "UNVERIFIED").contains(status)) assertThatCode(() -> facts.validate(manifest)).doesNotThrowAnyException();
        else assertThatThrownBy(() -> facts.validate(manifest)).isInstanceOf(SnapshotFault.class);
    }
}
