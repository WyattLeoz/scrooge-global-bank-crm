package com.scrooge.crm.clientmanagement.domain.importing;

/**
 * Why an import run stopped early: the stage it was in, a safe category, a short detail that holds
 * no tokens, payloads or record values, and the zero-based page it failed on.
 */
public record ImportFailure(Stage stage, String category, String detail, int pageIndex) {

    public static final int MAX_DETAIL_LENGTH = 500;

    public enum Stage {
        /** Fetching a page from core banking. */
        FETCH,
        /** Saving a fetched page. */
        SAVE
    }

    public ImportFailure {
        if (stage == null || category == null || category.isBlank() || pageIndex < 0) {
            throw new IllegalArgumentException("failure stage, category and page are required");
        }
        if (detail != null && detail.length() > MAX_DETAIL_LENGTH) {
            detail = detail.substring(0, MAX_DETAIL_LENGTH);
        }
    }
}
