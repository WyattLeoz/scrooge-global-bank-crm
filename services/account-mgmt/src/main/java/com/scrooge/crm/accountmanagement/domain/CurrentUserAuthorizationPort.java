package com.scrooge.crm.accountmanagement.domain;

public interface CurrentUserAuthorizationPort {
	AuthorizedActor authorize(RequestActor actor, boolean activityEligible);
}
