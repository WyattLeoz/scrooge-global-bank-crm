package com.scrooge.crm.clientrequest.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The agent's own Fireflies API key. Never logged: the string form is redacted. */
public record ConnectFirefliesRequest(@NotBlank @Size(max = 500) String apiKey) {

    @Override
    public String toString() {
        return "ConnectFirefliesRequest[<redacted>]";
    }
}