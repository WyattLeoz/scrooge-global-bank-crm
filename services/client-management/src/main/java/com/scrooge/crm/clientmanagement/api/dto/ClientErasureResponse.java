package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "The result of erasing a client's personal data")
public record ClientErasureResponse(
    @Schema(description = "The erased client; the ID stays as a tombstone") UUID clientId,
    @Schema(description = "When the client was erased; the first erasure's time when it was already erased") Instant erasedAt,
    @Schema(description = "True when the client had already been erased and nothing changed") boolean alreadyErased
) {
}
