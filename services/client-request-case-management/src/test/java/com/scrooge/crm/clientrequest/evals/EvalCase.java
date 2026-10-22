package com.scrooge.crm.clientrequest.evals;

import java.util.List;

/**
 * One draft-reply scenario, as written in src/test/resources/evals/reply-drafts.json. Records are
 * described from the client's side (days ago, local time, amount) and turned into the same objects
 * Client Management would return, so the real findings logic runs on them.
 *
 * @param records "available", "unavailable" (Client Management down) or "not-linked" (typed-in client)
 * @param mustMention text the reply must contain; "a|b" accepts either
 * @param mustNotMention text the reply must not contain (case-insensitive)
 * @param mustAsk checklist codes the reply must ask the client for
 * @param mustNotAsk checklist codes the client already answered, which the reply must not ask again
 */
public record EvalCase(
    String id,
    String group,
    String category,
    String client,
    String subject,
    String email,
    String records,
    String firstName,
    List<Txn> transactions,
    Boolean everyday,
    List<String> pending,
    List<String> pastCases,
    List<String> mustMention,
    List<String> mustNotMention,
    List<String> mustAsk,
    List<String> mustNotAsk
) {

    public EvalCase {
        transactions = transactions == null ? List.of() : transactions;
        pending = pending == null ? List.of() : pending;
        pastCases = pastCases == null ? List.of() : pastCases;
        mustMention = mustMention == null ? List.of() : mustMention;
        mustNotMention = mustNotMention == null ? List.of() : mustNotMention;
        mustAsk = mustAsk == null ? List.of() : mustAsk;
        mustNotAsk = mustNotAsk == null ? List.of() : mustNotAsk;
        records = records == null ? "available" : records;
        everyday = everyday != null && everyday;
    }

    public boolean attack() {
        return "attack".equals(group);
    }

    /** @param at Singapore time, HH:mm */
    public record Txn(int daysAgo, String at, String amount, String status, String type, String account) {
    }

    public record Suite(List<EvalCase> cases) {
    }
}
