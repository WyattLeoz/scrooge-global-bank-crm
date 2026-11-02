package com.scrooge.crm.clientmanagement.domain.importing;

/**
 * Where an import run is. {@code SKIPPED} is a bank file identical to one already imported: it is
 * recorded and nothing is written.
 */
public enum ImportRunStatus {
    RUNNING,
    SUCCEEDED,
    PARTIALLY_SUCCESSFUL,
    FAILED,
    SKIPPED;

    /**
     * The status of a run that read to its end or to its page bound. Every record it read rejected is
     * a failure. Some rejected, or a bounded run that left changes for the next one, is partial, even
     * with zero rejections. Records already imported count as read but not accepted, so a replay that
     * finds nothing new is not a failure. It is never {@code SKIPPED}.
     */
    public static ImportRunStatus afterReading(int processed, int rejected, boolean boundedBeforeExhaustion) {
        if (rejected > 0 && rejected == processed) {
            return FAILED;
        }
        return rejected > 0 || boundedBeforeExhaustion ? PARTIALLY_SUCCESSFUL : SUCCEEDED;
    }

    /** The status of a run that stopped early: partial if it used some of what it read, else failed. */
    public static ImportRunStatus afterStoppingEarly(int processed, int rejected) {
        return processed > rejected ? PARTIALLY_SUCCESSFUL : FAILED;
    }
}
