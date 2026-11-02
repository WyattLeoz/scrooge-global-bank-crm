package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;

/**
 * Sanitized record-level rejection produced while validating one source record. Only the source
 * record key (when parseable), a stable reason, a fixed sanitized detail, and the name of the field
 * that failed (when one did) are retained. The raw source payload and any field value are never
 * carried on this type.
 */
public record SourceRecordRejection(
    String sourceRecordKey,
    TransactionRejectionReason reason,
    String sanitizedDetail,
    String fieldName
) {

    public SourceRecordRejection {
        if (reason == null) {
            throw new IllegalArgumentException("rejection reason is required");
        }
    }

    public SourceRecordRejection(String sourceRecordKey, TransactionRejectionReason reason, String sanitizedDetail) {
        this(sourceRecordKey, reason, sanitizedDetail, null);
    }
}
