package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.util.Locale;

public enum ClientDocumentStatus {
    PENDING,
    READ,
    PROCESSED,
    FAILED,
    UNSUPPORTED,
    REJECTED;

    public static ClientDocumentStatus fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("status must not be null or blank");
        }
        return ClientDocumentStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
