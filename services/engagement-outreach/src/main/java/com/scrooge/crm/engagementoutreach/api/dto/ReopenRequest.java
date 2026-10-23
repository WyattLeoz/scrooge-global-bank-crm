package com.scrooge.crm.engagementoutreach.api.dto;

/** {@code POST /clients/{clientId}/closures/{closureId}/reopen}. A DO_NOT_CONTACT reopen must reference consent. */
public record ReopenRequest(String reason) {
}
