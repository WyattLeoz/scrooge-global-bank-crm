package com.scrooge.crm.meetingcopilot.domain.context;

import java.util.List;
import java.util.Objects;

/**
 * What one tool call produced: either the items it found (possibly none, which genuinely means "no
 * relevant records"), or a note that the source could not be read at all. The two must stay distinct -
 * the model is told the difference, and told not to infer anything from an unavailable source.
 */
public record ToolGatherResult(List<ContextItem> items, String unavailableNote, String omittedNote) {

    /**
     * Said to the model when this call's records were cut for lack of room. Distinct from "no relevant records":
     * without it the model reads an empty result as "the client has no such data" and tells the Agent so.
     */
    public static final String BUDGET_OMITTED_NOTE = "context budget reached - some records omitted";

    public ToolGatherResult {
        Objects.requireNonNull(items, "items");
        items = List.copyOf(items);
    }

    public static ToolGatherResult found(List<ContextItem> items) {
        return new ToolGatherResult(items, null, null);
    }

    /** The items that fit, with the note that more were found than the budget allowed. */
    public static ToolGatherResult foundTruncatedByBudget(List<ContextItem> items) {
        return new ToolGatherResult(items, null, BUDGET_OMITTED_NOTE);
    }

    public static ToolGatherResult unavailable(String note) {
        return new ToolGatherResult(List.of(), Objects.requireNonNull(note, "note"), null);
    }

    public boolean isUnavailable() {
        return unavailableNote != null;
    }

    public boolean isTruncatedByBudget() {
        return omittedNote != null;
    }
}
