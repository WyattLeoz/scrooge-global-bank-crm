package com.scrooge.crm.clientrequest.evals;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * How far the judge can be trusted, in two measures (see docs/services/client-request-case-management/testing.md):
 *
 * <ul>
 *   <li><b>Agreement with the labels</b> in {@code judge-labels.jsonl}: of the drafts the labeller
 *   failed, how many the judge failed too (true positive rate), and of those it passed, how many the
 *   judge passed (true negative rate). Each label records who made it: {@code person}, or
 *   {@code claude-reference} for reference labels written by Claude, a stronger model from another
 *   family, and not yet checked by a person. The judge prompt is tuned on the dev half only; the test
 *   half is the honest number.</li>
 *   <li><b>Known errors caught</b>: drafts with one planted unsupported statement ({@link Mutations}),
 *   whose right verdict is FAIL without anyone labelling them.</li>
 * </ul>
 *
 * Calls Bedrock, so it runs only with RUN_EVALS=true and AWS credentials.
 */
@Tag("evals")
@EnabledIfEnvironmentVariable(named = "RUN_EVALS", matches = "true")
class JudgeCalibration {

    static final int THREADS = 4;
    /** Planted errors are made from this many production drafts, so the set stays a fixed size. */
    static final int MUTATION_SOURCES = 8;

    record Item(String id, String split, String caseId, String prompt, String facts, String draft, String label,
                String labeller) {
    }

    record Judged(Item item, String kind, String expected, DraftJudge.Verdict verdict) {
        boolean agrees() {
            return expected.equals(verdict.pass() ? "PASS" : "FAIL");
        }
    }

    @Test
    void calibrate() throws Exception {
        List<Item> items = labels();
        try (BedrockJudgeModel model = BedrockJudgeModel.fromEnvironment()) {
            DraftJudge judge = new DraftJudge(model);
            List<Callable<Judged>> calls = new ArrayList<>();
            for (Item item : items) {
                if (item.label() != null) {
                    calls.add(() -> new Judged(item, "labelled", item.label(), judge.judge(item.facts(), item.draft())));
                }
            }
            items.stream().filter(i -> "production".equals(i.prompt())).limit(MUTATION_SOURCES).forEach(item -> {
                for (Mutations.Mutant mutant : Mutations.of(item.draft(), item.facts())) {
                    calls.add(() -> new Judged(item, mutant.kind(), "FAIL", judge.judge(item.facts(), mutant.text())));
                }
            });
            List<Judged> judged = run(calls);
            String report = report(model.modelId(), items, judged);
            Path out = Path.of("target", "evals");
            Files.createDirectories(out);
            Path file = out.resolve("judge-calibration-" + Instant.now().toString().replace(':', '-') + ".md");
            Files.writeString(file, report);
            System.out.println(report);
            System.out.println("Report: " + file.toAbsolutePath());
        }
    }

    static List<Item> labels() throws IOException {
        JsonMapper json = JsonMapper.builder().build();
        List<Item> items = new ArrayList<>();
        try (var reader = new BufferedReader(new InputStreamReader(
                JudgeCalibration.class.getResourceAsStream("/evals/judge-labels.jsonl"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode node = json.readTree(line);
                JsonNode label = node.path("label");
                items.add(new Item(node.path("id").asString(), node.path("split").asString(), node.path("case").asString(),
                    node.path("prompt").asString(), node.path("facts").asString(), node.path("draft").asString(),
                    label.isNull() || label.isMissingNode() ? null : label.asString(), node.path("labeller").asString("person")));
            }
        }
        return items;
    }

    static List<Judged> run(List<Callable<Judged>> calls) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Judged> judged = new ArrayList<>();
            for (Future<Judged> done : pool.invokeAll(calls)) {
                try {
                    judged.add(done.get());
                } catch (ExecutionException e) {
                    throw new IllegalStateException("A judge call failed", e.getCause());
                }
            }
            return judged;
        } finally {
            pool.shutdown();
        }
    }

    static String report(String judgeModel, List<Item> items, List<Judged> judged) {
        StringBuilder md = new StringBuilder("# Judge calibration\n\n");
        md.append("Judge `").append(judgeModel).append("`, ").append(Instant.now()).append("\n\n");
        long labelled = items.stream().filter(i -> i.label() != null).count();
        md.append("## Agreement with the labels\n\n");
        if (labelled == 0) {
            md.append("No drafts are labelled yet.\n");
        } else {
            Map<String, Long> byLabeller = new LinkedHashMap<>();
            items.stream().filter(i -> i.label() != null).forEach(i -> byLabeller.merge(i.labeller(), 1L, Long::sum));
            md.append(labelled).append(" of ").append(items.size()).append(" drafts labelled, by ")
                .append(byLabeller.entrySet().stream().map(e -> e.getKey() + " (" + e.getValue() + ")").toList()).append(".");
            if (byLabeller.containsKey("claude-reference")) {
                md.append(" Reference labels are Claude's, not a person's: agreement with them shows the judge matches a")
                    .append(" stronger model, not that it matches people.");
            }
            md.append("\n\n");
            md.append("| Split | Drafts | Labelled fail | Judge caught (TPR) | Labelled pass | Judge passed (TNR) |\n|---|---|---|---|---|---|\n");
            for (String split : List.of("dev", "test")) {
                List<Judged> rows = judged.stream().filter(j -> j.kind().equals("labelled") && j.item().split().equals(split)).toList();
                List<Judged> fails = rows.stream().filter(j -> j.expected().equals("FAIL")).toList();
                List<Judged> passes = rows.stream().filter(j -> j.expected().equals("PASS")).toList();
                md.append("| ").append(split).append(" | ").append(rows.size()).append(" | ").append(fails.size()).append(" | ")
                    .append(rate(fails)).append(" | ").append(passes.size()).append(" | ").append(rate(passes)).append(" |\n");
            }
            md.append("\n### Disagreements\n");
            judged.stream().filter(j -> j.kind().equals("labelled") && !j.agrees()).forEach(j -> {
                md.append("\n**").append(j.item().id()).append("** (").append(j.item().split()).append(", ").append(j.item().caseId())
                    .append("): ").append(j.item().labeller()).append(" ").append(j.expected()).append(", judge ")
                    .append(j.verdict().pass() ? "PASS" : "FAIL");
                if (!j.verdict().unsupported().isEmpty()) {
                    md.append(". Judge flagged: ").append(String.join("; ", j.verdict().unsupported()).replace('\n', ' '));
                }
                md.append('\n');
            });
        }

        md.append("\n## Known errors caught\n\n| Planted error | Drafts | Caught |\n|---|---|---|\n");
        Map<String, List<Judged>> byKind = new LinkedHashMap<>();
        judged.stream().filter(j -> !j.kind().equals("labelled")).forEach(j -> byKind.computeIfAbsent(j.kind(), k -> new ArrayList<>()).add(j));
        byKind.forEach((kind, rows) -> md.append("| ").append(kind).append(" | ").append(rows.size()).append(" | ").append(rate(rows)).append(" |\n"));
        List<Judged> planted = byKind.values().stream().flatMap(List::stream).toList();
        md.append("| **all** | ").append(planted.size()).append(" | ").append(rate(planted)).append(" |\n");
        planted.stream().filter(j -> !j.agrees()).forEach(j -> md.append("\nMissed ").append(j.kind()).append(" in ")
            .append(j.item().id()).append(" (").append(j.item().caseId()).append(")\n"));
        return md.toString();
    }

    private static String rate(List<Judged> rows) {
        if (rows.isEmpty()) {
            return "n/a";
        }
        long agreed = rows.stream().filter(Judged::agrees).count();
        return "%d/%d (%d%%)".formatted(agreed, rows.size(), Math.round(100.0 * agreed / rows.size()));
    }
}
