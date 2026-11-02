package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

import java.util.ArrayList;
import java.util.List;

/**
 * Describes an unexpected import failure without its messages. A database or mapping error message
 * can quote the row it failed on, amounts included, so only exception types and stack frames are
 * kept: enough to find the failing code, nothing from the record.
 */
public final class ImportFailureDescription {

    private static final String OWN_CODE = "com.scrooge.";
    private static final int MAX_CAUSES = 5;
    private static final int MAX_FRAMES = 15;

    private ImportFailureDescription() {
    }

    /** Exception types from outermost to root, and where in this service the root was thrown. */
    public static String summary(Throwable failure) {
        List<String> types = new ArrayList<>();
        Throwable root = failure;
        for (Throwable cause = failure; cause != null && types.size() < MAX_CAUSES; cause = cause.getCause()) {
            types.add(cause.getClass().getSimpleName());
            root = cause;
        }
        String location = ownFrame(root);
        if (location == null) {
            location = ownFrame(failure);
        }
        return String.join(" <- ", types) + (location == null ? "" : " at " + location);
    }

    /** The cause chain with each cause's top stack frames, for the operational log. */
    public static String trace(Throwable failure) {
        StringBuilder trace = new StringBuilder();
        int causes = 0;
        for (Throwable cause = failure; cause != null && causes < MAX_CAUSES; cause = cause.getCause(), causes++) {
            if (causes > 0) {
                trace.append("Caused by: ");
            }
            trace.append(cause.getClass().getName()).append('\n');
            StackTraceElement[] frames = cause.getStackTrace();
            for (int i = 0; i < Math.min(frames.length, MAX_FRAMES); i++) {
                trace.append("    at ").append(frames[i]).append('\n');
            }
        }
        return trace.toString();
    }

    private static String ownFrame(Throwable failure) {
        for (StackTraceElement frame : failure.getStackTrace()) {
            if (frame.getClassName().startsWith(OWN_CODE)) {
                String className = frame.getClassName().substring(frame.getClassName().lastIndexOf('.') + 1);
                return className + "." + frame.getMethodName() + ":" + frame.getLineNumber();
            }
        }
        return null;
    }
}
