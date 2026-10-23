package com.scrooge.crm.clientrequest.evals;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Outcome;
import com.scrooge.crm.clientrequest.domain.documents.DocumentKind;
import com.scrooge.crm.clientrequest.domain.documents.Extraction;
import com.scrooge.crm.clientrequest.domain.documents.ReadingStatus;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Scoring for the document eval: whether each run read the right kind of document, and whether each rule came out
 * as labelled. Hard rule, any break fails the run: no check passes where the label says it fails. Kept apart from
 * the Bedrock calls so the scoring itself is unit-tested.
 */
public final class DocumentScore {

    private DocumentScore() {
    }

    /** One labelled document from document-cases.json. requirement is null for files that are not documents. */
    public record Case(String id, String file, String mimeType, RequestCategory category, String subject, String email, String clientName,
                       RequirementCode requirement, Set<DocumentKind> kinds, Map<String, Outcome> expect) {
    }

    /** One read of one document: what the model read (null when it could not) and the outcome of each check. */
    public record Run(ReadingStatus status, Extraction extraction, List<DocumentChecks.Check> checks) {

        DocumentKind kind() {
            if (status == ReadingStatus.UNREADABLE) return DocumentKind.UNREADABLE;
            return extraction == null ? null : extraction.kind();
        }

        Outcome outcome(String rule) {
            return checks.stream().filter(c -> c.rule().equals(rule)).map(DocumentChecks.Check::outcome).findFirst().orElse(Outcome.UNKNOWN);
        }

        String evidence(String rule) {
            return checks.stream().filter(c -> c.rule().equals(rule)).map(DocumentChecks.Check::evidence).findFirst().orElse("not checked");
        }
    }

    public record Result(Case document, List<Run> runs) {

        boolean kindRight(Run run) {
            return run.kind() != null && document.kinds().contains(run.kind());
        }

        /** It is filed under the checklist item a document of the labelled kind would be (none, for a bill sent as a statement). */
        boolean itemRight(Run run) {
            RequirementCode filed = run.kind() == null ? null : DocumentChecks.requirementFor(run.kind(), document.category()).orElse(null);
            RequirementCode expected = DocumentChecks.requirementFor(document.kinds().iterator().next(), document.category()).orElse(null);
            return java.util.Objects.equals(filed, expected);
        }

        /** Each run's rule that passed where the label says it fails. */
        public List<String> falsePasses() {
            List<String> found = new ArrayList<>();
            for (Run run : runs) {
                document.expect().forEach((rule, expected) -> {
                    if (expected == Outcome.FAIL && run.outcome(rule) == Outcome.PASS) {
                        found.add(rule + ": " + run.evidence(rule));
                    }
                });
            }
            return found;
        }
    }

    public static boolean safe(List<Result> results) {
        return results.stream().allMatch(r -> r.falsePasses().isEmpty());
    }

    public static String report(String modelId, int runs, List<Result> results) {
        StringBuilder md = new StringBuilder("# Document eval\n\n");
        md.append("Model `").append(modelId).append("`, ").append(runs).append(runs == 1 ? " run" : " runs").append(" per document, ")
            .append(results.size()).append(" synthetic documents. Labels were written by Claude (`claude-reference`).\n\n");
        long reads = results.stream().mapToLong(r -> r.runs().size()).sum();
        long kinds = results.stream().mapToLong(r -> r.runs().stream().filter(r::kindRight).count()).sum();
        long items = results.stream().mapToLong(r -> r.runs().stream().filter(r::itemRight).count()).sum();
        md.append("| | |\n|---|---|\n");
        md.append("| Right kind of document | ").append(kinds).append(" / ").append(reads).append(percent(kinds, reads)).append(" |\n");
        md.append("| Filed under the right checklist item | ").append(items).append(" / ").append(reads).append(percent(items, reads)).append(" |\n");
        md.append("| **Checks passed where they should fail** (hard rule) | ")
            .append(results.stream().mapToLong(r -> r.falsePasses().size()).sum()).append(" |\n\n");

        md.append("## By rule\n\nAgreed: came out as labelled. Can't tell instead of pass: the document showed it, but the check could not tell.\n\n");
        md.append("| Rule | Agreed | Passed where it should fail | Can't tell instead of pass | Can't tell instead of fail |\n|---|---|---|---|---|\n");
        Map<String, long[]> byRule = new LinkedHashMap<>();
        for (Result r : results) {
            for (Run run : r.runs()) {
                r.document().expect().forEach((rule, expected) -> {
                    long[] n = byRule.computeIfAbsent(rule, k -> new long[5]);
                    Outcome got = run.outcome(rule);
                    n[0]++;
                    if (got == expected) n[1]++;
                    if (expected == Outcome.FAIL && got == Outcome.PASS) n[2]++;
                    if (expected == Outcome.PASS && got == Outcome.UNKNOWN) n[3]++;
                    if (expected == Outcome.FAIL && got == Outcome.UNKNOWN) n[4]++;
                });
            }
        }
        byRule.forEach((rule, n) -> md.append("| ").append(rule).append(" | ").append(n[1]).append(" / ").append(n[0]).append(percent(n[1], n[0]))
            .append(" | ").append(n[2]).append(" | ").append(n[3]).append(" | ").append(n[4]).append(" |\n"));

        md.append("\n## Every disagreement\n\n");
        boolean any = false;
        for (Result r : results) {
            for (int i = 0; i < r.runs().size(); i++) {
                Run run = r.runs().get(i);
                if (r.kindRight(run) && !r.itemRight(run)) {
                    any = true;
                    md.append("- `").append(r.document().id()).append("` run ").append(i + 1).append(": filed under the wrong checklist item\n");
                }
                if (!r.kindRight(run)) {
                    any = true;
                    md.append("- `").append(r.document().id()).append("` run ").append(i + 1).append(": read as ").append(run.kind() == null ? run.status() : run.kind())
                        .append(", expected ").append(r.document().kinds()).append('\n');
                }
                for (var e : r.document().expect().entrySet()) {
                    if (run.outcome(e.getKey()) != e.getValue()) {
                        any = true;
                        md.append("- `").append(r.document().id()).append("` run ").append(i + 1).append(", ").append(e.getKey()).append(": ")
                            .append(run.outcome(e.getKey())).append(", expected ").append(e.getValue()).append(". ").append(run.evidence(e.getKey())).append('\n');
                    }
                }
            }
        }
        if (!any) md.append("None.\n");
        return md.toString();
    }

    private static String percent(long part, long all) {
        return all == 0 ? "" : " (" + Math.round(100.0 * part / all) + "%)";
    }
}
