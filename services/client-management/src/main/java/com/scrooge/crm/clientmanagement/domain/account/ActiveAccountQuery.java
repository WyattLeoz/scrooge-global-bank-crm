package com.scrooge.crm.clientmanagement.domain.account;

import java.util.UUID;

/** Local query used by client deletion to protect clients that still own active accounts. */
public interface ActiveAccountQuery {

    boolean hasActiveAccounts(UUID clientId);
}
