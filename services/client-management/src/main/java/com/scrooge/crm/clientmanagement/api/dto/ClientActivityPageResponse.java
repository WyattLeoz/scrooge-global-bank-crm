package com.scrooge.crm.clientmanagement.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Paginated client activity log response", requiredProperties = {"items", "page"})
public record ClientActivityPageResponse(
    @Schema(description = "List of client activity summaries on the current page")
    List<ClientActivityResponse> items,

    @Schema(description = "Pagination metadata")
    PageMetadata page
) {

    public ClientActivityPageResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
