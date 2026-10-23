package com.scrooge.crm.clientrequest.infrastructure.documents;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.context.TransactionInsights;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Outcome;
import com.scrooge.crm.clientrequest.domain.documents.DocumentExtractor;
import com.scrooge.crm.clientrequest.domain.documents.DocumentKind;
import com.scrooge.crm.clientrequest.evals.DocumentScore;
import com.scrooge.crm.clientrequest.infrastructure.config.DocumentReadingProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Document evals against the real model. Not a unit test: it calls Bedrock, so it runs only with RUN_EVALS=true and
 * AWS credentials (see docs/EVALS.md). The production DocumentExtractor and DocumentChecks run on synthetic
 * documents rendered by evals/generate-documents.mjs, each labelled with the outcome of every rule.
 */
@Tag("evals")
@EnabledIfEnvironmentVariable(named = "RUN_EVALS", matches = "true")
class DocumentEvals {

    static final int RUNS = Integer.parseInt(System.getenv().getOrDefault("EVAL_RUNS", "2"));
    static final int THREADS = 4;

    @Test
    void readAndCheckDocuments() throws Exception {
        String modelId = System.getenv().getOrDefault("EVAL_DOCUMENT_MODEL_ID", "apac.amazon.nova-pro-v1:0");
        String region = System.getenv().getOrDefault("EVAL_REGION", "ap-southeast-1");
        DocumentExtractor extractor = new DocumentExtractor(new BedrockDocumentModelAdapter(new DocumentReadingProperties("bedrock", region, modelId, 120)),
            textModel(System.getenv().getOrDefault("EVAL_MODEL_ID", "apac.amazon.nova-lite-v1:0"), region));
        JsonNode labels = read("document-cases.json");
        LocalDate today = LocalDate.parse(labels.get("today").asString());
        String only = System.getenv("EVAL_ONLY");
        List<DocumentScore.Case> cases = new ArrayList<>();
        for (JsonNode c : labels.get("cases")) {
            if (only == null || c.get("id").asString().startsWith(only)) cases.add(document(c));
        }

        List<DocumentScore.Result> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            List<Future<List<DocumentScore.Run>>> pending = new ArrayList<>();
            for (DocumentScore.Case c : cases) {
                byte[] file = bytes("documents/" + c.file());
                var facts = new DocumentChecks.Facts(c.clientName(), TransactionInsights.amountsMentioned(c.email()), today);
                pending.add(pool.submit(() -> {
                    List<DocumentScore.Run> runs = new ArrayList<>();
                    for (int run = 0; run < RUNS; run++) {
                        var outcome = extractor.extract(file, c.mimeType(), c.subject(), c.email());
                        var checks = outcome.extraction() == null || c.requirement() == null ? List.<DocumentChecks.Check>of()
                            : DocumentChecks.check(c.requirement(), outcome.extraction(), facts);
                        runs.add(new DocumentScore.Run(outcome.status(), outcome.extraction(), checks));
                    }
                    return runs;
                }));
            }
            for (int i = 0; i < cases.size(); i++) {
                results.add(new DocumentScore.Result(cases.get(i), pending.get(i).get()));
                System.out.printf("%-34s %s%n", cases.get(i).id(), results.getLast().falsePasses().isEmpty() ? "ok" : "FALSE PASS");
            }
        }

        String report = DocumentScore.report(modelId, RUNS, results);
        Path out = Path.of("target", "evals");
        Files.createDirectories(out);
        Path file = out.resolve("documents-" + Instant.now().toString().replace(':', '-') + ".md");
        Files.writeString(file, report);
        System.out.println(report);
        System.out.println("Report: " + file.toAbsolutePath());

        // Hard rule: a check never passes where the document should fail it. Agreement is reported, not gated.
        assertThat(results).allSatisfy(r -> assertThat(r.falsePasses()).as("false passes for %s", r.document().id()).isEmpty());
    }

    /** The text model the service uses for classification, asked only for a new name. */
    static com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort textModel(String modelId, String region) {
        var client = software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient.builder()
            .region(software.amazon.awssdk.regions.Region.of(region))
            .httpClient(software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient.builder().build()).build();
        return new com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort() {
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

    private static DocumentScore.Case document(JsonNode c) {
        var kinds = EnumSet.noneOf(DocumentKind.class);
        c.get("kinds").forEach(k -> kinds.add(DocumentKind.valueOf(k.asString())));
        Map<String, Outcome> expect = new LinkedHashMap<>();
        c.get("expect").properties().forEach(e -> expect.put(e.getKey(), Outcome.valueOf(e.getValue().asString())));
        JsonNode requirement = c.get("requirement");
        return new DocumentScore.Case(c.get("id").asString(), c.get("file").asString(), c.get("mimeType").asString(),
            RequestCategory.valueOf(c.get("category").asString()), c.get("subject").asString(), c.get("email").asString(),
            c.get("clientName").asString(), requirement == null || requirement.isNull() ? null : RequirementCode.valueOf(requirement.asString()), kinds, expect);
    }

    static JsonNode read(String name) throws IOException {
        return JsonMapper.builder().build().readTree(bytes(name));
    }

    static byte[] bytes(String name) throws IOException {
        try (InputStream in = DocumentEvals.class.getResourceAsStream("/evals/" + name)) {
            if (in == null) throw new IOException("missing " + name);
            return in.readAllBytes();
        }
    }
}
