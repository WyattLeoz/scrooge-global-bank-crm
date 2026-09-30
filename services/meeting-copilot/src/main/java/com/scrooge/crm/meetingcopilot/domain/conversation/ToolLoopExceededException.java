package com.scrooge.crm.meetingcopilot.domain.conversation;

/**
 * The model kept requesting tools past {@code ChatService}'s round cap.
 * Treated exactly like any other completion failure (invariant 5): caught by
 * {@code ChatService.sendMessage}, never propagated to the caller.
 */
public class ToolLoopExceededException extends RuntimeException {

    public ToolLoopExceededException(int maxRounds) {
        super("tool loop exceeded " + maxRounds + " rounds without a final reply");
    }
}
