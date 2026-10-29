package com.scrooge.crm.clientrequest.domain.meetings;

import java.util.List;

/**
 * What is kept of a meeting: only text that passed {@link MeetingFactChecks}. Never the transcript.
 *
 * @param statements things the client said, each with the exact quote and when it was said
 * @param amounts money amounts the client said, at two decimals
 * @param agentCommitments what the agent said they would do
 */
public record MeetingFacts(String summary, List<Statement> statements, List<String> amounts,
                           List<String> agentCommitments, List<String> followUps) {

    public MeetingFacts {
        statements = List.copyOf(statements);
        amounts = List.copyOf(amounts);
        agentCommitments = List.copyOf(agentCommitments);
        followUps = List.copyOf(followUps);
    }

    /** @param atSeconds the start of the sentence in the recording, taken from the recording and not from the model */
    public record Statement(StatementType type, String quote, int atSeconds) {
    }
}
