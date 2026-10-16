package com.scrooge.crm.clientrequest.domain;

import java.util.Set;

public record CaseView(RequestCase requestCase, boolean flaggedByMe, Set<CaseStatus> nextStatuses) {
}