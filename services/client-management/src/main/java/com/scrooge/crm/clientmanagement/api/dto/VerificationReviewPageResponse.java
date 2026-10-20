package com.scrooge.crm.clientmanagement.api.dto;

import java.util.List;

public record VerificationReviewPageResponse(List<VerificationReviewResponse> items, PageMetadata page) { }
