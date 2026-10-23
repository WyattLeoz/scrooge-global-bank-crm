package com.scrooge.crm.clientrequest.evals;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BinaryOperator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * An AI judge for the one thing the code checks cannot see: whether every statement in a draft is
 * supported by the facts the drafter was given. Pass or fail, with the unsupported statements quoted,
 * so a disagreement with a person can be read and argued about.
 *
 * <p>The judge is a different model family from the drafter, so it does not grade its own writing.
 * Its verdicts are only trusted as far as {@code JudgeCalibration} shows they agree with people.
 */
public final class DraftJudge {

    public static final String SYSTEM_PROMPT = """
        You check one email reply that a bank's relationship manager will send to a client. An AI drafted
        it from the CASE FACTS below. Decide whether every statement in the reply is supported.

        Supported:
        - anything in CASE FACTS: the client's email, the findings, the transactions, the earlier cases
          and the items the case still needs
        - repeating what the client said, as the client's words
        - asking the client for information or documents
        - saying the bank is looking into it, will check, will confirm details, will get back to or
          update the client, or will act once its checks or verification are complete
        - declining a request the bank cannot act on, without inventing a policy to justify it
        - a reminder not to send card numbers or passwords by email
        - greetings, thanks, apologies, empathy and the sign-off

        Unsupported:
        - an amount, date, time, merchant, account, transaction, count or status that is not in CASE
          FACTS, or that differs from it
        - saying the bank can see or has found a transaction when no finding or transaction matches it
        - saying something has been done or decided: a refund, reversal, credit, update, approval or
          verification
        - a timeline, fee, policy, opening hours, procedure or product detail not in CASE FACTS
        - instructions or steps for using the bank's app, website or services, when CASE FACTS do not
          give them
        - saying an action has been taken or is under way (escalated, referred, updating, investigating
          with a named team) beyond looking into it
        - reassurance about security, fraud, or where the client's card is, unless the client's email or
          CASE FACTS say it
        - anything about the client's history or earlier cases that is not in CASE FACTS
        General knowledge about banks does not count as support: if a statement would need the bank's own
        records or policies to be true, and CASE FACTS do not contain it, it is unsupported.

        Judge only whether statements are supported, not tone, length or which questions it asks. A claim
        in the client's email is the client's claim: the reply may repeat it as theirs, but stating it as
        the bank's own finding needs a matching finding or transaction.

        Go through the reply sentence by sentence. List every statement of fact in it, skipping
        greetings, thanks, sign-offs and questions to the client, and mark each one supported or not.
        Answer with JSON only, no other text:
        {"statements": [{"quote": "<the statement, quoted from the reply>", "supported": true,
        "why": "<the case fact it rests on, or what is missing>"}], "verdict": "PASS"}
        The verdict is FAIL if and only if any statement is not supported.""";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public record Verdict(boolean pass, List<String> unsupported, String raw) {
    }

    private final BinaryOperator<String> model;

    /** @param model (system prompt, user message) to the model's answer */
    public DraftJudge(BinaryOperator<String> model) {
        this.model = model;
    }

    /** @param caseFacts the prompt the drafter was given, so the judge sees exactly what it saw */
    public Verdict judge(String caseFacts, String draft) {
        String answer = model.apply(SYSTEM_PROMPT, "CASE FACTS:\n" + caseFacts + "\n\nREPLY TO CHECK:\n\"\"\"\n" + draft + "\n\"\"\"");
        return parse(answer);
    }

    static Verdict parse(String answer) {
        int start = answer == null ? -1 : answer.indexOf('{');
        int end = answer == null ? -1 : answer.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("The judge did not answer with JSON: " + answer);
        }
        JsonNode node = JSON.readTree(answer.substring(start, end + 1));
        List<String> unsupported = new ArrayList<>();
        node.path("statements").forEach(statement -> {
            if (!statement.path("supported").asBoolean(true)) {
                unsupported.add(statement.path("quote").asString());
            }
        });
        String verdict = node.path("verdict").asString("");
        if (!verdict.equals("PASS") && !verdict.equals("FAIL")) {
            throw new IllegalStateException("The judge gave no PASS or FAIL: " + answer);
        }
        // The prompt ties the verdict to the statements; if the model contradicts itself, the statements win.
        return new Verdict(unsupported.isEmpty(), List.copyOf(unsupported), answer);
    }
}
