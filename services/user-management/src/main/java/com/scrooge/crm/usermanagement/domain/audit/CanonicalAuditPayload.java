package com.scrooge.crm.usermanagement.domain.audit;

import java.util.Arrays;
import java.util.Objects;

/** Mutually exclusive payload variants stored with a canonical audit event. */
public sealed interface CanonicalAuditPayload
        permits CanonicalAuditPayload.None, CanonicalAuditPayload.Sanitized, CanonicalAuditPayload.Encrypted {

    String digestValue();

    record None() implements CanonicalAuditPayload {
        @Override
        public String digestValue() {
            return "NONE";
        }
    }

    record Sanitized(String json) implements CanonicalAuditPayload {
        public Sanitized {
            Objects.requireNonNull(json, "json must not be null");
            String trimmed = json.trim();
            if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
                throw new IllegalArgumentException("sanitized payload must be a JSON object");
            }
            json = trimmed;
        }

        @Override
        public String digestValue() {
            return "SANITIZED:" + json;
        }
    }

    record Encrypted(String keyId, byte[] ciphertext) implements CanonicalAuditPayload {
        public Encrypted {
            if (keyId == null || keyId.isBlank() || keyId.length() > 512) {
                throw new IllegalArgumentException("encrypted payload key ID is required");
            }
            if (ciphertext == null || ciphertext.length == 0) {
                throw new IllegalArgumentException("encrypted payload ciphertext is required");
            }
            ciphertext = ciphertext.clone();
        }

        @Override
        public byte[] ciphertext() {
            return ciphertext.clone();
        }

        @Override
        public String digestValue() {
            return "ENCRYPTED:" + keyId + ':' + java.util.Base64.getEncoder().encodeToString(ciphertext);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Encrypted that
                    && keyId.equals(that.keyId)
                    && Arrays.equals(ciphertext, that.ciphertext);
        }

        @Override
        public int hashCode() {
            return 31 * keyId.hashCode() + Arrays.hashCode(ciphertext);
        }

        @Override
        public String toString() {
            return "Encrypted[keyId=" + keyId + ", ciphertextLength=" + ciphertext.length + ']';
        }
    }

    static CanonicalAuditPayload none() {
        return new None();
    }
}
