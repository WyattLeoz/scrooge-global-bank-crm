package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;

/**
 * Sanitized record-level rejection produced while validating one source record. Only the source
 * record key (when parseable), a stable reason, and a fixed sanitized detail are retained. The raw
 * source payload and any financial value are never carried on this type.
 */
public record SourceRecordRejection(
    String sourceRecordKey,
    TransactionRejectionReason reason,
    String sanitizedDetail
) {

    public SourceRecordRejection {
        if (reason == null) {
            throw new IllegalArgumentException("rejection reason is required");
        }
    }
}
