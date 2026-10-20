package com.scrooge.crm.clientmanagement.domain.promotion;

/** The requested receiving Agent cannot take ownership of the promoted Agent's clients. */
public class ClientOwnershipTargetIneligibleException extends RuntimeException {

    public ClientOwnershipTargetIneligibleException() {
        super("INELIGIBLE_TRANSFER_TARGET");
    }
}
