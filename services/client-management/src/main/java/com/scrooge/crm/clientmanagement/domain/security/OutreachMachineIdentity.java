package com.scrooge.crm.clientmanagement.domain.security;

/** Dedicated service caller, with its legal entity taken from trusted deployment configuration. */
public record OutreachMachineIdentity(String clientId, String legalEntityId) { }
