package com.scrooge.crm.clientmanagement.api.dto;

import java.util.List;

public record ImportRejectionPageResponse(List<ImportRejectionResponse> items, PageMetadata page) { }
