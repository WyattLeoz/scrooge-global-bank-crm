package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "A client's notes: pinned facts first, then the newest notes (at most 200)",
    requiredProperties = {"items"})
public record ClientNoteListResponse(List<ClientNoteResponse> items) {
}
