package com.scrooge.crm.clientmanagement.domain.importing;

/**
 * Why an import run stopped early: the stage it was in, a safe category, a short detail that holds
 * no tokens, payloads or record values, and the line that made the file fail when one did.
 * {@code pageIndex} is only ever set on a run of the retired JSON change stream, kept readable while
 * such runs are within retention; a bank file run has none.
 */
public record ImportFailure(Stage stage, String category, String detail, Integer pageIndex, Integer lineNumber) {

    public static final int MAX_DETAIL_LENGTH = 500;

    public enum Stage {
        /** Listing or downloading a bank file (or, for an old change-stream run, fetching a page). */
        FETCH,
        /** Checking a downloaded bank file before any of it is saved. */
        VALIDATE,
        /** Saving a chunk of a bank file (or an old change-stream run's page). */
        SAVE
    }

    public ImportFailure {
        if (stage == null || category == null || category.isBlank() || (pageIndex != null && pageIndex < 0)) {
            throw new IllegalArgumentException("failure stage and category are required");
        }
        if (lineNumber != null && lineNumber < 1) {
            throw new IllegalArgumentException("a failed line number starts at 1");
        }
        if (detail != null && detail.length() > MAX_DETAIL_LENGTH) {
            detail = detail.substring(0, MAX_DETAIL_LENGTH);
        }
    }

    /** A bank file run's failure, which has no page; the line is null when no one line caused it. */
    public static ImportFailure ofFile(Stage stage, String category, String detail, Integer lineNumber) {
        return new ImportFailure(stage, category, detail, null, lineNumber);
    }
}
