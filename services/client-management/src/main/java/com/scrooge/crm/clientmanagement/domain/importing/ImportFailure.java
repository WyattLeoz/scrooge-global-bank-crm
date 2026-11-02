package com.scrooge.crm.clientmanagement.domain.importing;

/**
 * Why an import run stopped early: the stage it was in, a safe category, a short detail that holds
 * no tokens, payloads or record values, the zero-based change-stream page it failed on (null for a
 * bank file run), and, for a bank file, the line that made it fail when one did.
 */
public record ImportFailure(Stage stage, String category, String detail, Integer pageIndex, Integer lineNumber) {

    public static final int MAX_DETAIL_LENGTH = 500;

    public enum Stage {
        /** Fetching a page from core banking, or listing or downloading a bank file. */
        FETCH,
        /** Checking a downloaded bank file before any of it is saved. */
        VALIDATE,
        /** Saving a fetched page or a chunk of a bank file. */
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

    public ImportFailure(Stage stage, String category, String detail, int pageIndex) {
        this(stage, category, detail, Integer.valueOf(pageIndex), null);
    }

    /** A bank file run's failure, which has no page; the line is null when no one line caused it. */
    public static ImportFailure ofFile(Stage stage, String category, String detail, Integer lineNumber) {
        return new ImportFailure(stage, category, detail, null, lineNumber);
    }
}
