package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.user.Role;

/** Root-only promotion metadata, also used to validate delegated Client Management commands. */
public record CurrentPromotionResponse(Role targetRole, PromotionTransitionResponse transition) {}
