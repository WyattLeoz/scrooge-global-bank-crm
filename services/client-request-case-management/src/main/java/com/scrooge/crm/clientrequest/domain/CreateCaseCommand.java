package com.scrooge.crm.clientrequest.domain;

public record CreateCaseCommand(RequestCategory category, String clientName, String clientRef, String details) {
}