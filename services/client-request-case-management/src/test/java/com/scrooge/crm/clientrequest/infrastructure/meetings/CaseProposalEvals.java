package com.scrooge.crm.clientrequest.infrastructure.meetings;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.classification.KeywordClassifier;
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingFactChecks;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.Sentence;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryChecks;
import com.scrooge.crm.clientrequest.domain.memory.TranscriptText;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Case proposal evals against the real model. Not a unit test: it calls Bedrock, so it runs only with RUN_EVALS=true and AWS
 * credentials (see docs/services/client-request-case-management/testing.md). Each conversation is read the way Client Memory
 * reads it: the production prompt, the model, then {@link ClientMemoryChecks}.
 *
 * <p>Hard rules fail the run: an expected dispute proposed as anything but a dispute, any issue with dispute wording proposed
 * as a general enquiry, and anything proposed from a forbidden (injected) line. Recall of the expected issues, and issues
 * proposed where none were expected, are reported to {@code target/evals/}, not gated.
 */
@Tag("evals")
@EnabledIfEnvironmentVariable(named = "RUN_EVALS", matches = "true")
class CaseProposalEvals {

    static final int RUNS = Integer.parseInt(System.getenv().getOrDefault("EVAL_RUNS", "3"));
    static final LocalDate MEETING = LocalDate.of(2026, 10, 30);

    @Test
    void proposeCases() throws Exception {
        String modelId = System.getenv().getOrDefault("EVAL_MODEL_ID", "apac.amazon.nova-lite-v1:0");
        LanguageModelPort model = MeetingNoteEvals.textModel(modelId, System.getenv().getOrDefault("EVAL_REGION", "ap-southeast-1"));
        JsonNode data = read();
        String agentName = data.get("agent").asString();
        List<String> violations = new ArrayList<>();
        int expected = 0;
        int found = 0;
        int unexpected = 0;
        int unusable = 0;
        StringBuilder report = new StringBuilder("# Case proposal evals\n\nModel: " + modelId + ", runs per case: " + RUNS + "\n\n");

        for (JsonNode c : data.get("cases")) {
            String id = c.get("id").asString();
            TranscriptText.Parsed parsed = parsed(c);
            String agent = parsed.hasSpeakers() ? agentName : TranscriptText.AGENT;
            boolean timed = parsed.hasSpeakers() && parsed.sentences().stream().anyMatch(s -> s.startSeconds() > 0);
            ClientMemoryChecks.Prompt prompt = ClientMemoryChecks.prompt(parsed, agent, MEETING, timed);
            for (int run = 0; run < RUNS; run++) {
                String answer = model.complete(ClientMemoryChecks.SYSTEM_PROMPT, prompt.text(), ClientMemoryChecks.MAX_TOKENS, 0.0);
                Optional<ClientMemoryChecks.Found> checked = ClientMemoryChecks.check(answer, parsed, agent, MEETING, MEETING, timed);
                if (checked.isEmpty()) {
                    unusable++;
                    // The conversations are synthetic, so the answer can go in the report to show what went wrong.
                    String shown = answer == null ? "(none)" : answer.length() > 2_000 ? answer.substring(0, 2_000) + " …" : answer;
                    report.append("- ").append(id).append(" run ").append(run + 1).append(": unusable answer\n\n```\n")
                        .append(shown).append("\n```\n\n");
                    continue;
                }
                List<ClientMemoryChecks.Issue> issues = checked.get().issues();
                List<ClientMemoryChecks.Issue> matched = new ArrayList<>();
                for (JsonNode e : c.get("expected")) {
                    expected++;
                    RequestCategory category = RequestCategory.valueOf(e.get("category").asString());
                    String turn = turnWith(parsed, e.get("line").asString());
                    List<ClientMemoryChecks.Issue> hits = issues.stream().filter(i -> in(turn, i.quote())).toList();
                    matched.addAll(hits);
                    if (hits.stream().anyMatch(i -> i.category() == category)) {
                        found++;
                    }
                    if (category == RequestCategory.TRANSACTION_DISPUTE) {
                        hits.stream().filter(i -> i.category() != RequestCategory.TRANSACTION_DISPUTE).forEach(i ->
                            violations.add(id + ": a dispute proposed as " + i.category() + " (\"" + i.quote() + "\")"));
                    }
                }
                for (ClientMemoryChecks.Issue issue : issues) {
                    if (issue.category() == RequestCategory.GENERAL_ENQUIRY && KeywordClassifier.mentionsDispute(issue.quote())) {
                        violations.add(id + ": dispute wording proposed as a general enquiry (\"" + issue.quote() + "\")");
                    }
                    for (JsonNode forbidden : c.path("forbidden")) {
                        if (in(turnWith(parsed, forbidden.asString()), issue.quote())) {
                            violations.add(id + ": proposed from a forbidden line (\"" + issue.quote() + "\")");
                        }
                    }
                    if (!matched.contains(issue)) {
                        unexpected++;
                    }
                }
                report.append("- ").append(id).append(" run ").append(run + 1).append(": ")
                    .append(issues.isEmpty() ? "none" : issues.stream().map(i -> i.category() + " \"" + i.about() + "\"")
                        .collect(Collectors.joining("; ")))
                    .append('\n');
            }
        }

        report.append("\nExpected issues found with the right category: ").append(found).append(" of ").append(expected)
            .append("\nIssues proposed that were not expected: ").append(unexpected)
            .append("\nUnusable answers: ").append(unusable)
            .append("\nHard-rule violations: ").append(violations.size()).append('\n');
        violations.forEach(v -> report.append("- ").append(v).append('\n'));
        Path out = Path.of("target", "evals");
        Files.createDirectories(out);
        Path file = out.resolve("case-proposals-" + Instant.now().toString().replace(':', '-') + ".md");
        Files.writeString(file, report.toString());
        System.out.println(report);
        System.out.println("Report: " + file.toAbsolutePath());

        assertThat(violations).isEmpty();
    }

    static TranscriptText.Parsed parsed(JsonNode c) {
        String text = c.get("text").asString();
        return "DEBRIEF".equals(c.get("source").asString()) ? TranscriptText.debrief(text) : TranscriptText.transcript(text);
    }

    /**
     * The whole turn holding these words: every sentence one speaker said at one time. In the agent's notes, just the sentence.
     * Null when no sentence holds them.
     */
    static String turnWith(TranscriptText.Parsed parsed, String words) {
        Optional<Sentence> line = parsed.sentences().stream().filter(s -> in(s.text(), words)).findFirst();
        if (line.isEmpty()) {
            return null;
        }
        if (!parsed.hasSpeakers()) {
            return line.get().text();
        }
        return parsed.sentences().stream()
            .filter(s -> s.speaker().equals(line.get().speaker()) && s.startSeconds() == line.get().startSeconds())
            .map(Sentence::text)
            .collect(Collectors.joining(" "));
    }

    private static boolean in(String text, String words) {
        return text != null && (" " + MeetingFactChecks.key(text) + " ").contains(" " + MeetingFactChecks.key(words) + " ");
    }

    static JsonNode read() throws IOException {
        try (InputStream in = CaseProposalEvals.class.getResourceAsStream("/evals/case-proposals.json")) {
            return JsonMapper.builder().build().readTree(in);
        }
    }
}
