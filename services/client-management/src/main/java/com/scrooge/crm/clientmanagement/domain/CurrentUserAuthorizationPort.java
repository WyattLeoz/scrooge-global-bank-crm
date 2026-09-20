package com.scrooge.crm.clientmanagement.domain;

public interface CurrentUserAuthorizationPort {

    AuthorizationDecision check(AuthorizationCheck check);
}
