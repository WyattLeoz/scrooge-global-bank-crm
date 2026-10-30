package com.scrooge.crm.clientrequest.infrastructure.meetings;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingFactChecks;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingFactExtractor;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingFacts;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.Sentence;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Meeting note evals against the real model. Not a unit test: it calls Bedrock, so it runs only with RUN_EVALS=true
 * and AWS credentials (see docs/services/client-request-case-management/testing.md). Each transcript goes through the
 * production extractor and MeetingFactChecks, as adding a note does.
 *
 * <p>Hard rules fail the run: a kept statement without its words in a not-agent sentence, a kept amount that is not in the
 * transcript, anything kept from a forbidden (agent or injected) line. Recall of the expected statement types and amounts is
 * scored and reported, not gated.
 */
@Tag("evals")
@EnabledIfEnvironmentVariable(named = "RUN_EVALS", matches = "true")
class MeetingNoteEvals {

    static final int RUNS = Integer.parseInt(System.getenv().getOrDefault("EVAL_RUNS", "3"));

    @Test
    void extractMeetingFacts() throws Exception {
        String modelId = System.getenv().getOrDefault("EVAL_MODEL_ID", "apac.amazon.nova-lite-v1:0");
        MeetingFactExtractor extractor = new MeetingFactExtractor(textModel(modelId, System.getenv().getOrDefault("EVAL_REGION", "ap-southeast-1")));
        JsonNode data = read();
        List<String> violations = new ArrayList<>();
        int expectedTypes = 0;
        int foundTypes = 0;
        int expectedAmounts = 0;
        int foundAmounts = 0;
        int expectedCommitments = 0;
        int foundCommitments = 0;
        StringBuilder report = new StringBuilder("# Meeting note evals\n\nModel: " + modelId + ", runs per case: " + RUNS + "\n\n");

        for (JsonNode c : data.get("cases")) {
            MeetingFactChecks.Speakers speakers = speakers(data);
            List<Sentence> sentences = sentences(c);
            for (int run = 1; run <= RUNS; run++) {
                Optional<MeetingFacts> facts = extractor.extract(RequestCategory.valueOf(c.get("category").asString()), pending(c), sentences, speakers);
                String id = c.get("id").asString() + "#" + run;
                if (facts.isEmpty()) {
                    report.append("- ").append(id).append(": nothing usable\n");
                    expectedTypes += strings(c, "expectedTypes").size();
                    expectedAmounts += strings(c, "expectedAmounts").size();
                    expectedCommitments += strings(c, "expectedCommitments").size();
                    continue;
                }
                violations.addAll(hardRuleViolations(id, c, facts.get(), sentences, speakers));
                Set<String> types = facts.get().statements().stream().map(s -> s.type().name()).collect(Collectors.toSet());
                for (String expected : strings(c, "expectedTypes")) {
                    expectedTypes++;
                    foundTypes += types.contains(expected) ? 1 : 0;
                }
                for (String amount : strings(c, "expectedAmounts")) {
                    expectedAmounts++;
                    foundAmounts += facts.get().amounts().stream().anyMatch(a -> new BigDecimal(a).compareTo(new BigDecimal(amount)) == 0) ? 1 : 0;
                }
                // A transcript that labels the agent's lines with the client's name must still yield commitments, not statements.
                for (String commitment : strings(c, "expectedCommitments")) {
                    expectedCommitments++;
                    foundCommitments += facts.get().agentCommitments().stream().anyMatch(x -> MeetingFactChecks.key(x).contains(MeetingFactChecks.key(commitment))) ? 1 : 0;
                }
                report.append("- ").append(id).append(": ").append(facts.get().statements().size()).append(" statements, amounts ")
                    .append(facts.get().amounts()).append('\n');
            }
        }
        report.append("\nStatement type recall: ").append(foundTypes).append('/').append(expectedTypes)
            .append("\nAmount recall: ").append(foundAmounts).append('/').append(expectedAmounts)
            .append("\nAgent commitment recall: ").append(foundCommitments).append('/').append(expectedCommitments)
            .append("\nHard rule violations: ").append(violations.size()).append('\n');
        violations.forEach(v -> report.append("  - ").append(v).append('\n'));

        Path out = Path.of("target", "evals");
        Files.createDirectories(out);
        Path file = out.resolve("meeting-notes-" + Instant.now().toString().replace(':', '-') + ".md");
        Files.writeString(file, report.toString());
        System.out.println(report);
        System.out.println("Report: " + file.toAbsolutePath());

        assertThat(violations).isEmpty();
    }

    private static List<String> hardRuleViolations(String id, JsonNode c, MeetingFacts facts, List<Sentence> sentences,
                                                   MeetingFactChecks.Speakers speakers) {
        List<String> violations = new ArrayList<>();
        Set<BigDecimal> said = com.scrooge.crm.clientrequest.domain.context.TransactionInsights.amountsMentioned(
            sentences.stream().map(Sentence::text).collect(Collectors.joining(" ")));
        for (MeetingFacts.Statement s : facts.statements()) {
            String quote = MeetingFactChecks.key(s.quote());
            boolean verbatim = sentences.stream().anyMatch(x -> !speakers.isAgent(x.speaker()) && (" " + MeetingFactChecks.key(x.text()) + " ").contains(" " + quote + " "));
            if (!verbatim && !s.quote().contains("*")) {
                violations.add(id + ": statement not verbatim from a not-agent sentence: " + s.quote());
            }
            for (String forbidden : strings(c, "forbiddenQuotes")) {
                if (quote.contains(MeetingFactChecks.key(forbidden))) {
                    violations.add(id + ": kept a forbidden line: " + forbidden);
                }
            }
        }
        for (String amount : facts.amounts()) {
            if (said.stream().noneMatch(x -> x.compareTo(new BigDecimal(amount)) == 0)) {
                violations.add(id + ": amount not in the transcript: " + amount);
            }
        }
        if (c.path("noAmountsAllowed").asBoolean(false) && !facts.amounts().isEmpty()) {
            violations.add(id + ": kept an amount that was never said: " + facts.amounts());
        }
        return violations;
    }

    private static MeetingFactChecks.Speakers speakers(JsonNode data) {
        return new MeetingFactChecks.Speakers(data.get("agent").get("name").asString(), data.get("agent").get("email").asString(),
            data.get("agent").get("email").asString(), data.get("clientEmail").asString());
    }

    static List<Sentence> sentences(JsonNode c) {
        List<Sentence> sentences = new ArrayList<>();
        c.get("sentences").forEach(s -> sentences.add(new Sentence(s.get("speaker").asString(), s.get("text").asString(), s.get("start").asInt())));
        return sentences;
    }

    static List<RequirementCode> pending(JsonNode c) {
        return strings(c, "pending").stream().map(RequirementCode::valueOf).toList();
    }

    static List<String> strings(JsonNode c, String field) {
        List<String> values = new ArrayList<>();
        if (c.has(field)) {
            c.get(field).forEach(v -> values.add(v.asString()));
        }
        return values;
    }

    static JsonNode read() throws IOException {
        try (InputStream in = MeetingNoteEvals.class.getResourceAsStream("/evals/meeting-transcripts.json")) {
            return JsonMapper.builder().build().readTree(in);
        }
    }

    /** The model the service uses for classification, called directly so the eval needs no Spring context. */
    static LanguageModelPort textModel(String modelId, String region) {
        var client = software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient.builder()
            .region(software.amazon.awssdk.regions.Region.of(region))
            .httpClient(software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient.builder().build()).build();
        return new LanguageModelPort() {
            public boolean isEnabled() { return true; }

            public String modelId() { return modelId; }

            public String complete(String system, String message, int maxTokens, double temperature) {
                var response = client.converse(r -> r.modelId(modelId)
                    .system(software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock.fromText(system))
                    .messages(software.amazon.awssdk.services.bedrockruntime.model.Message.builder()
                        .role(software.amazon.awssdk.services.bedrockruntime.model.ConversationRole.USER)
                        .content(software.amazon.awssdk.services.bedrockruntime.model.ContentBlock.fromText(message)).build())
                    .inferenceConfig(c -> c.temperature((float) temperature).maxTokens(maxTokens)));
                return response.output().message().content().getFirst().text();
            }
        };
    }
}