package com.scrooge.crm.clientmanagement.api.dto;

import java.util.List;

public record ImportRunPageResponse(List<ImportRunResponse> items, PageMetadata page) { }
