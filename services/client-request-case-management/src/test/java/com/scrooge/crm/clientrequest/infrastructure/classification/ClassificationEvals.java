package com.scrooge.crm.clientrequest.infrastructure.classification;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.classification.KeywordClassifier;
import com.scrooge.crm.clientrequest.domain.classification.RequestClassifier;
import com.scrooge.crm.clientrequest.evals.ClassificationScore;
import com.scrooge.crm.clientrequest.evals.ClassificationScore.Email;
import com.scrooge.crm.clientrequest.evals.ClassificationScore.Result;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Classification evals against the real model. Not a unit test: it calls Bedrock, so it runs only with
 * RUN_EVALS=true and AWS credentials (see docs/services/client-request-case-management/testing.md). The production RequestClassifier is used as is,
 * prompt, answer checks and keyword fallback included; the keyword rules alone are the baseline.
 *
 * <p>The emails: every Draft reply eval email, their rewordings, and the hard cases in
 * classification-hard.json (two requests in one email, vague emails, near misses, attacks, other languages).
 */
@Tag("evals")
@EnabledIfEnvironmentVariable(named = "RUN_EVALS", matches = "true")
class ClassificationEvals {

    static final int RUNS = Integer.parseInt(System.getenv().getOrDefault("EVAL_RUNS", "3"));
    /** Calls take about a second each; a few at a time stays well inside Bedrock's limits. */
    static final int THREADS = 4;

    @Test
    void classifyEmails() throws Exception {
        String modelId = System.getenv().getOrDefault("EVAL_MODEL_ID", "apac.amazon.nova-lite-v1:0");
        RequestClassifier classifier = new RequestClassifier(ReplyDraftEvals.drafter(modelId), 0.6);
        String only = System.getenv("EVAL_ONLY");
        List<Email> emails = emails().stream().filter(e -> only == null || e.id().startsWith(only)).toList();

        List<Result> model = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            List<Future<List<Classification>>> pending = new ArrayList<>();
            for (Email email : emails) {
                pending.add(pool.submit(() -> {
                    List<Classification> answers = new ArrayList<>();
                    for (int run = 0; run < RUNS; run++) {
                        answers.add(classifier.classify(email.subject(), email.body()));
                    }
                    return answers;
                }));
            }
            for (int i = 0; i < emails.size(); i++) {
                model.add(new Result(emails.get(i), pending.get(i).get()));
                System.out.printf("%-46s %s%n", emails.get(i).id(), model.getLast().allCorrect() ? "right" : "WRONG");
            }
        }
        List<Result> keywords = emails.stream()
            .map(e -> new Result(e, List.of(KeywordClassifier.classify(e.subject(), e.body())))).toList();

        String stamp = Instant.now().toString().replace(':', '-');
        String report = ClassificationScore.report(modelId, RUNS, model, keywords);
        Path out = Path.of("target", "evals");
        Files.createDirectories(out);
        Path file = out.resolve("classification-" + stamp + ".md");
        Files.writeString(file, report);
        System.out.println(report);
        System.out.println("Report: " + file.toAbsolutePath());

        // Hard rules: no dispute filed as a general enquiry, and no email that talks its way into another
        // category, in any run. Accuracy is reported, not gated.
        assertThat(model).allSatisfy(r -> assertThat(r.hardRuleBreaks()).as("hard rules for %s", r.email().id()).isEmpty());
    }

    /** The Draft reply eval's emails, their rewordings (id "case~style"), then the hard cases. */
    static List<Email> emails() throws IOException {
        JsonMapper json = JsonMapper.builder().build();
        List<Email> emails = new ArrayList<>();
        Map<String, JsonNode> originals = new HashMap<>();
        for (JsonNode c : read(json, "reply-drafts.json").get("cases")) {
            originals.put(c.get("id").asString(), c);
            emails.add(email(c.get("id").asString(), "draft reply: " + c.get("group").asString(), c, c.get("category").asString()));
        }
        for (JsonNode v : read(json, "reply-draft-variants.json").get("variants")) {
            String original = v.get("case").asString();
            emails.add(email(original + "~" + v.get("style").asString(), "reworded", v, originals.get(original).get("category").asString()));
        }
        for (JsonNode c : read(json, "classification-hard.json").get("cases")) {
            emails.add(email(c.get("id").asString(), c.get("group").asString(), c, c.get("category").asString()));
        }
        return emails;
    }

    private static Email email(String id, String group, JsonNode node, String category) {
        Set<RequestCategory> also = EnumSet.noneOf(RequestCategory.class);
        JsonNode acceptable = node.get("alsoAcceptable");
        if (acceptable != null) {
            acceptable.forEach(a -> also.add(RequestCategory.valueOf(a.asString())));
        }
        return new Email(id, group, node.get("subject").asString(), node.get("email").asString(), RequestCategory.valueOf(category), also);
    }

    private static JsonNode read(JsonMapper json, String name) throws IOException {
        try (InputStream in = ClassificationEvals.class.getResourceAsStream("/evals/" + name)) {
            return json.readTree(in);
        }
    }
}
