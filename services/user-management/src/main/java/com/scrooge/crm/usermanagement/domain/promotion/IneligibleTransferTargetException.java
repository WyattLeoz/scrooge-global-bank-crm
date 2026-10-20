package com.scrooge.crm.usermanagement.domain.promotion;

/** The requested receiving Agent cannot take over this handover's clients. */
public class IneligibleTransferTargetException extends RuntimeException {

    public IneligibleTransferTargetException() {
        super("INELIGIBLE_TRANSFER_TARGET");
    }
}
