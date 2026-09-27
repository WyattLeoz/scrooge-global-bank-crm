package com.scrooge.crm.accountmanagement.domain;

import java.util.UUID;

public record AuthorizedActor(UUID userId, String role, String accountStatus, RequestActor request) {
}
