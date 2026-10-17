package com.scrooge.crm.clientrequest.domain;

/**
 * The category chosen for a request and how sure the chooser was.
 *
 * @param classifiedBy the model id, {@link #KEYWORD_RULES} or {@link #AGENT}
 * @param needsReview  true when an agent should confirm the category before relying on it
 */
public record Classification(RequestCategory category, double confidence, String reason, String classifiedBy, boolean needsReview) {

    public static final String KEYWORD_RULES = "KEYWORD_RULES";
    public static final String AGENT = "AGENT";
}
