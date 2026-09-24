package com.scrooge.crm.usermanagement.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Ciphertext produced by Client Management; plaintext is deliberately not representable. */
public record EncryptedAuditPayloadRequest(
        @NotBlank @Size(max = 512) String keyId,
        @NotBlank String ciphertext) {
}
