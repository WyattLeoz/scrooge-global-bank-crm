package com.scrooge.crm.clientmanagement.domain.security;

public interface CurrentUserAuthorizationPort {

    AuthorizationDecision check(AuthorizationCheck check);
}
