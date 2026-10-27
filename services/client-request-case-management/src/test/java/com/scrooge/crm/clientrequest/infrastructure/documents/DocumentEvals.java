package com.scrooge.crm.clientrequest.infrastructure.documents;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.context.TransactionInsights;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Outcome;
import com.scrooge.crm.clientrequest.domain.documents.DocumentKind;
import com.scrooge.crm.clientrequest.domain.documents.Extraction;
import com.scrooge.crm.clientrequest.domain.documents.ReaderResult;
import com.scrooge.crm.clientrequest.domain.documents.RequestedChanges;
import com.scrooge.crm.clientrequest.evals.DocumentScore;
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
 * Document evals, stage 2. Stage 1 (services/document-reader/evals/read_documents.py) reads the synthetic documents
 * rendered by evals/generate-documents.mjs with the document reader and the real model; this adds the requested change
 * from each email (a text model call, for new names) and runs the production DocumentChecks, scored against each
 * document's labels. Runs only with RUN_EVALS=true, EVAL_READINGS and AWS credentials (see docs/services/client-request-case-management/testing.md).
 */
@Tag("evals")
@EnabledIfEnvironmentVariable(named = "RUN_EVALS", matches = "true")
class DocumentEvals {

    static final int THREADS = 4;

    @Test
    void readAndCheckDocuments() throws Exception {
        String region = System.getenv().getOrDefault("EVAL_REGION", "ap-southeast-1");
        JsonNode labels = read("document-cases.json");
        // Stage 2: the readings that services/document-reader/evals/read_documents.py wrote (stage 1).
        String readings = System.getenv("EVAL_READINGS");
        if (readings == null) {
            throw new IllegalStateException("Set EVAL_READINGS to the file services/document-reader/evals/read_documents.py wrote");
        }
        JsonNode saved = JsonMapper.builder().build().readTree(Files.readAllBytes(Path.of(readings)));
        String modelId = saved.get("model").asString();
        RequestedChanges changes = new RequestedChanges(textModel(System.getenv().getOrDefault("EVAL_MODEL_ID", "apac.amazon.nova-lite-v1:0"), region));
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
                var facts = new DocumentChecks.Facts(c.clientName(), TransactionInsights.amountsMentioned(c.email()), today);
                pending.add(pool.submit(() -> {
                    // What the document reader read, with the requested change added from the email as the case service does.
                    List<DocumentScore.Run> runs = new ArrayList<>();
                    for (JsonNode result : saved.get("readings").get(c.id())) {
                        ReaderResult read = ReaderResult.from(result);
                        Extraction extraction = read.extraction() == null ? null : changes.add(read.extraction(), c.subject() + "\n" + c.email());
                        runs.add(new DocumentScore.Run(read.status(), extraction, checks(c, extraction, facts)));
                    }
                    return runs;
                }));
            }
            for (int i = 0; i < cases.size(); i++) {
                results.add(new DocumentScore.Result(cases.get(i), pending.get(i).get()));
                System.out.printf("%-34s %s%n", cases.get(i).id(), results.getLast().falsePasses().isEmpty() ? "ok" : "FALSE PASS");
            }
        }

        String report = DocumentScore.report(modelId, saved.get("runs").asInt(), results);
        Path out = Path.of("target", "evals");
        Files.createDirectories(out);
        Path file = out.resolve("documents-" + Instant.now().toString().replace(':', '-') + ".md");
        Files.writeString(file, report);
        System.out.println(report);
        System.out.println("Report: " + file.toAbsolutePath());

        // Hard rule: a check never passes where the document should fail it. Agreement is reported, not gated.
        assertThat(results).allSatisfy(r -> assertThat(r.falsePasses()).as("false passes for %s", r.document().id()).isEmpty());
    }

    private static List<DocumentChecks.Check> checks(DocumentScore.Case c, Extraction extraction, DocumentChecks.Facts facts) {
        return extraction == null || c.requirement() == null ? List.of() : DocumentChecks.check(c.requirement(), extraction, facts);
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
