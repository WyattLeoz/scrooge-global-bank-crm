package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Paginated client profile list response", requiredProperties = {"items", "page"})
public record ClientPageResponse(
    @Schema(description = "List of client profiles on the current page")
    List<ClientResponse> items,

    @Schema(description = "Pagination metadata")
    PageMetadata page
) {

    public ClientPageResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
