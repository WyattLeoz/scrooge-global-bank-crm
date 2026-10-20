package com.scrooge.crm.clientmanagement.domain.importing;

/**
 * Safe classification of a core-banking change-stream failure. Every category fails the page
 * without advancing the committed cursor and without persisting a partial page. The category is the
 * only detail recorded for simulator failures; tokens, secrets, and source payloads are never
 * captured.
 */
public enum CoreBankingFailureCategory {
    /** The response was not valid JSON, or the envelope did not match the agreed shape. */
    MALFORMED_ENVELOPE,
    /** The response content type was not an acceptable JSON media type. */
    UNSUPPORTED_MEDIA_TYPE,
    /** The machine identity could not obtain or present a valid token. */
    OAUTH_FAILURE,
    /** The source did not respond within the configured timeout. */
    TIMEOUT,
    /** The source was reachable but temporarily unable to serve the request. */
    UNAVAILABLE,
    /** The source rejected the request without an authentication cause. */
    REQUEST_REJECTED
}
