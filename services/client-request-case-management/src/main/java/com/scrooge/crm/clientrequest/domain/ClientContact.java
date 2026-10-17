package com.scrooge.crm.clientrequest.domain;

/** A client the agent may act for, as Client Management describes them. {@code email} is lower-cased. */
public record ClientContact(String clientId, String name, String email) {
}
