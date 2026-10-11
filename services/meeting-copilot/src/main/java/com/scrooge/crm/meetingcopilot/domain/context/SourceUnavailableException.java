package com.scrooge.crm.meetingcopilot.domain.context;

import java.util.Objects;

/**
 * A source that should have been readable could not be, for a reason the Agent can act on or at least
 * be told about. Thrown by adapters, caught by {@link ContextAssemblyService}, which turns it into an
 * explicit "unavailable" result for the model - so a failing source is never mistaken for a source
 * that simply had nothing to say (an empty answer reads as "no such records", which would be a lie).
 *
 * <p>{@code detail} must never carry a provider response body, a token, a URL or an address: it ends
 * up in logs and audit events.
 */
public class SourceUnavailableException extends RuntimeException {

    /** Why a source could not be read, with the wording shown to the Agent and the model. */
    public enum Reason {
        NOT_CONNECTED("is not connected"),
        NEEDS_REAUTH("needs to be reconnected (the saved permission was revoked or has expired)"),
        PERMISSION_MISSING("was connected without a permission this needs"),
        RATE_LIMITED("is rate limiting requests right now"),
        TIMED_OUT("did not answer in time"),
        PROVIDER_ERROR("returned an error");

        private final String phrase;

        Reason(String phrase) {
            this.phrase = phrase;
        }

        public String phrase() {
            return phrase;
        }
    }

    private final Reason reason;

    public SourceUnavailableException(Reason reason, String detail) {
        this(reason, detail, null);
    }

    public SourceUnavailableException(Reason reason, String detail, Throwable cause) {
        super(Objects.requireNonNull(reason, "reason").name() + (detail == null || detail.isBlank() ? "" : ": " + detail), cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    /** One line for the Agent and the model, e.g. "Gmail needs to be reconnected (...)". */
    public String describe(String sourceLabel) {
        return sourceLabel + " " + reason.phrase();
    }
}
