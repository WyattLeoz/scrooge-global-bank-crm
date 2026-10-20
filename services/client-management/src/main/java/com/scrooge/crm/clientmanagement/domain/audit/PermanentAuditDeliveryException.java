package com.scrooge.crm.clientmanagement.domain.audit;

/**
 * The shared audit owner rejected an event in a way no retry can fix. The outbox
 * retains it as failed until an operator redrives it.
 */
public class PermanentAuditDeliveryException extends AuditStoreException {

    private final String category;

    public PermanentAuditDeliveryException(String category, String message) {
        super(message);
        this.category = category;
    }

    public String category() {
        return category;
    }
}
