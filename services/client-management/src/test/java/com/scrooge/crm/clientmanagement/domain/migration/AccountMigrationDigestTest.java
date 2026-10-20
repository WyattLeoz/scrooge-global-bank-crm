package com.scrooge.crm.clientmanagement.domain.migration;

import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationDigest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit proof for the migration content-digest canonicalization. Expected digests are hand-computed
 * with {@code printf ... | shasum -a 256} from the exact encoded row stream, so they are an
 * independent source of truth rather than a recomputation of the production code.
 */
class AccountMigrationDigestTest {

    // sha256 of the canonical JSON row for the active account, computed with shasum -a 256 over the
    // exact PostgreSQL jsonb rendering (comma-space separator):
    //   ["1111...", "2222...", "Savings", "Active", "2026-09-12", "10.0000", "SGD", "SG-01",
    //    "2026-09-12T00:00:00.000000Z", null, "0"]
    private static final String ACCOUNT_ROW_DIGEST =
        "a0273971be132c318d51d811bb2a96f037e7c72aaead1e8327a4e1a14ac81d9f";

    private static List<String> accountFields(String accountStatus) {
        // Mirrors account-migration-counts.sql query 3: jsonb_build_array(...)::text over the
        // immutable account content, ordered by account_id. Arrays.asList (not List.of) keeps the
        // present-but-null deleted_at value.
        return Arrays.asList(
            "11111111-1111-1111-1111-111111111111",
            "22222222-2222-2222-2222-222222222222",
            "Savings",
            accountStatus,
            "2026-09-12",
            "10.0000",
            "SGD",
            "SG-01",
            "2026-09-12T00:00:00.000000Z",
            null,
            "0"
        );
    }

    @Test
    void normalizesTimestampsToUtcWithFixedMicrosecondFormat() {
        Instant instant = Instant.parse("2026-09-12T00:00:00Z");

        assertThat(AccountMigrationDigest.timestamp(instant)).isEqualTo("2026-09-12T00:00:00.000000Z");
        assertThat(AccountMigrationDigest.timestamp(instant.plusNanos(123_456_000)))
            .isEqualTo("2026-09-12T00:00:00.123456Z");
        assertThat(AccountMigrationDigest.timestamp(null)).isNull();
    }

    @Test
    void rendersDecimalsAndDatesInCanonicalForm() {
        assertThat(AccountMigrationDigest.decimal(new BigDecimal("10.0000"))).isEqualTo("10.0000");
        assertThat(AccountMigrationDigest.decimal(new BigDecimal("0"))).isEqualTo("0");
        assertThat(AccountMigrationDigest.decimal(new BigDecimal("123456789012345.6789")))
            .isEqualTo("123456789012345.6789");
        assertThat(AccountMigrationDigest.decimal(null)).isNull();
        assertThat(AccountMigrationDigest.date(LocalDate.parse("2026-09-12"))).isEqualTo("2026-09-12");
        assertThat(AccountMigrationDigest.date(null)).isNull();
    }

    @Test
    void recordDigestMatchesTheRecordedCanonicalJsonEncoding() {
        assertThat(AccountMigrationDigest.recordDigest(accountFields("Active")))
            .isEqualTo(ACCOUNT_ROW_DIGEST);
    }

    @Test
    void recordDigestIsSensitiveToAnyFieldChange() {
        assertThat(AccountMigrationDigest.recordDigest(accountFields("Frozen")))
            .isNotEqualTo(ACCOUNT_ROW_DIGEST);
    }

    @Test
    void recordDigestEncodesAbsentValuesWithoutCollidingWithTheLiteralNullText() {
        List<String> withNull = Arrays.asList("a", null);
        List<String> withLiteralNullText = List.of("a", "null");

        // An absent value encodes as the JSON literal null; the four-character string "null" is
        // quoted, so the two rows must not share a digest.
        assertThat(AccountMigrationDigest.recordDigest(withNull))
            .isNotEqualTo(AccountMigrationDigest.recordDigest(withLiteralNullText));
    }

    @Test
    void aggregateDigestJoinsRecordsWithNewlinesAndIsStable() {
        // sha256("aaa\nbbb") computed with shasum -a 256 (no trailing newline: string_agg joins
        // without one). The caller supplies records in the recorded order (by account_id);
        // reordering them changes the digest by design.
        assertThat(AccountMigrationDigest.aggregateDigest(List.of("aaa", "bbb")))
            .isEqualTo("f62677b0cf3c886e32d8bd5c6d95860d0af79de15382e48b5b0770d65592870c");
        assertThat(AccountMigrationDigest.aggregateDigest(List.of("bbb", "aaa")))
            .isNotEqualTo("f62677b0cf3c886e32d8bd5c6d95860d0af79de15382e48b5b0770d65592870c");
        // sha256("") for an empty aggregate.
        assertThat(AccountMigrationDigest.aggregateDigest(List.of()))
            .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    }
}
