package com.scrooge.crm.usermanagement.domain.promotion;

/** A promotion must not advance against conflicting handover state. */
public class PromotionConflictException extends IllegalStateException {
    public PromotionConflictException() { super("Promotion state does not allow this action"); }
}
