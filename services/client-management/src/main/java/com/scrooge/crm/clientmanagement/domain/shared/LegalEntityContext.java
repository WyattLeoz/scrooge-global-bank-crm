package com.scrooge.crm.clientmanagement.domain.shared;

public record LegalEntityContext(String id) {

    public LegalEntityContext {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Legal entity ID is required");
        }
    }
}
