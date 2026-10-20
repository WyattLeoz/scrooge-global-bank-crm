package com.scrooge.crm.clientmanagement.domain.client;

import java.util.UUID;

public record ClientId(UUID value) {

    public ClientId {
        if (value == null) {
            throw new IllegalArgumentException("client ID is required");
        }
    }

    public static ClientId generate() {
        return new ClientId(UUID.randomUUID());
    }

    @Override
    public String toString() {
        return value.toString();
    }
}

