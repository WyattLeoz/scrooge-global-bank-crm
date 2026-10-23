package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

/**
 * Criteria or product-fit JSON that is not valid. {@code pointer} is an RFC 6901 JSON pointer
 * to the offending part, for example {@code /all/2/op}; step 16 returns it in the 400 response.
 */
public class CriteriaException extends RuntimeException {

    private final String pointer;

    public CriteriaException(String pointer, String message) {
        super(message);
        this.pointer = pointer;
    }

    public String pointer() {
        return pointer;
    }
}
