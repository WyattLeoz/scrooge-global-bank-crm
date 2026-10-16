package com.scrooge.crm.clientrequest.domain;

/** Null fields are left unchanged. */
public record UpdateCaseCommand(RequestCategory category, String clientName, String clientRef, String details) {
}