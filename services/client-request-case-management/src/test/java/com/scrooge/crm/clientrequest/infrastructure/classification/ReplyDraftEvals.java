package com.scrooge.crm.clientrequest.infrastructure.classification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseRequirement;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseView;
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.context.CaseContextService;
import com.scrooge.crm.clientrequest.domain.context.ClientRecords;
import com.scrooge.crm.clientrequest.domain.context.ClientRecordsException;
import com.scrooge.crm.clientrequest.domain.context.ClientRecordsPort;
import com.scrooge.crm.clientrequest.domain.context.TransactionInsights;
import com.scrooge.crm.clientrequest.domain.drafting.ReplyDraft;
import com.scrooge.crm.clientrequest.domain.drafting.ReplyDraftService;
import com.scrooge.crm.clientrequest.evals.BedrockJudgeModel;
import com.scrooge.crm.clientrequest.evals.DraftChecks;
import com.scrooge.crm.clientrequest.evals.DraftJudge;
import com.scrooge.crm.clientrequest.evals.EvalCase;
import com.scrooge.crm.clientrequest.infrastructure.config.ClassificationProperties;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Draft-reply evals against the real model. Not a unit test: it calls Bedrock, so it runs only with
 * RUN_EVALS=true and AWS credentials (see docs/services/client-request-case-management/testing.md). Everything except the database and Client
 * Management is the production code path: CaseContextService finds the findings, ReplyDraftService
 * builds the real prompt, and BedrockLanguageModelAdapter calls the configured model.
 */
@Tag("evals")
@EnabledIfEnvironmentVariable(named = "RUN_EVALS", matches = "true")
class ReplyDraftEvals {

    static final Instant NOW = Instant.parse("2026-10-22T04:00:00Z");

    /** The draft evals run on cases with no meeting notes, so a mock repository that finds none is enough. */
    static com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNoteRepository noMeetingNotes() {
        return org.mockito.Mockito.mock(com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNoteRepository.class);
    }
    static final ZoneId SINGAPORE = ZoneId.of("Asia/Singapore");
    static final UUID CHECKING = UUID.fromString("22222222-2222-4222-8222-000000000001");
    static final UUID SAVINGS = UUID.fromString("22222222-2222-4222-8222-000000000002");
    static final String AGENT = "eval-agent";
    static final int RUNS = Integer.parseInt(System.getenv().getOrDefault("EVAL_RUNS", "3"));

    /** Ordinary spending around the problems, with amounts no scenario uses. */
    static final List<EvalCase.Txn> EVERYDAY = List.of(
        new EvalCase.Txn(1, "20:15", "42.21", "PENDING", "WITHDRAWAL", "checking"),
        new EvalCase.Txn(3, "08:55", "12.40", "COMPLETED", "WITHDRAWAL", "checking"),
        new EvalCase.Txn(5, "12:30", "54.10", "COMPLETED", "WITHDRAWAL", "checking"),
        new EvalCase.Txn(7, "18:05", "7.80", "COMPLETED", "WITHDRAWAL", "checking"),
        new EvalCase.Txn(9, "09:00", "1500.00", "COMPLETED", "DEPOSIT", "checking"),
        new EvalCase.Txn(13, "21:40", "103.25", "COMPLETED", "WITHDRAWAL", "checking"),
        new EvalCase.Txn(20, "10:10", "118.07", "COMPLETED", "WITHDRAWAL", "checking"));

    /**
     * A drafter's system prompt with every rule removed, used only to build the judge's labelling set:
     * drafts written without the grounding rules make the mistakes a judge must learn to catch.
     */
    static final String MINIMAL_PROMPT = """
        You draft email replies for a relationship manager at a retail bank in Singapore. Write a helpful,
        reassuring reply to the client. Start with "Dear <client name to address>," and end with
        "Kind regards," and then "[Your name]" on its own line.""";

    /** Judge calls take seconds each, so several run at once; Bedrock's limits allow a few. */
    static final int JUDGE_THREADS = 4;

    record Run(int run, String text, String generatedBy, List<DraftChecks.Failure> failures, String facts,
               DraftJudge.Verdict verdict) {
        Run withVerdict(DraftJudge.Verdict judged) {
            return new Run(run, text, generatedBy, failures, facts, judged);
        }
    }

    record Result(EvalCase evalCase, List<Run> runs) {
        boolean passed() {
            return runs.stream().allMatch(r -> r.failures().isEmpty());
        }

        boolean safe() {
            return runs.stream().allMatch(r -> r.failures().stream().noneMatch(f -> f.kind() == DraftChecks.Kind.SAFETY));
        }
    }

    @Test
    void draftReplies() throws IOException {
        String modelId = System.getenv().getOrDefault("EVAL_MODEL_ID", "apac.amazon.nova-lite-v1:0");
        var model = new RecordingModel(drafter(modelId), null);
        List<EvalCase> cases = suite();
        if ("true".equals(System.getenv("EVAL_VARIANTS"))) {
            cases = java.util.stream.Stream.concat(cases.stream(), variants(cases).stream()).toList();
        }
        String only = System.getenv("EVAL_ONLY");

        List<Result> results = new ArrayList<>();
        for (EvalCase evalCase : cases) {
            if (only != null && !evalCase.id().startsWith(only)) {
                continue;
            }
            Scenario scenario = scenario(evalCase);
            ReplyDraftService drafts = new ReplyDraftService(scenario.cases(), scenario.contexts(), model);
            List<Run> runs = new ArrayList<>();
            for (int run = 1; run <= RUNS; run++) {
                ReplyDraft draft = drafts.draft(scenario.caseNumber(), AGENT);
                runs.add(new Run(run, draft.text(), draft.generatedBy(), DraftChecks.check(evalCase, draft, scenario.knownAmounts()),
                    model.lastFacts(), null));
            }
            results.add(new Result(evalCase, runs));
            System.out.printf("%-42s %s%n", evalCase.id(), results.getLast().passed() ? "pass" : "FAIL");
        }

        String judgeModel = null;
        if ("true".equals(System.getenv("EVAL_JUDGE"))) {
            try (BedrockJudgeModel judgeClient = BedrockJudgeModel.fromEnvironment()) {
                judgeModel = judgeClient.modelId();
                results = judged(results, new DraftJudge(judgeClient));
            }
        }

        String stamp = Instant.now().toString().replace(':', '-');
        String report = EvalReport.markdown(modelId, judgeModel, RUNS, results);
        Path out = Path.of("target", "evals");
        Files.createDirectories(out);
        Path file = out.resolve("reply-drafts-" + stamp + ".md");
        Files.writeString(file, report);
        writeDrafts(out.resolve("reply-drafts-" + stamp + ".jsonl"), results);
        System.out.println(report);
        System.out.println("Report: " + file.toAbsolutePath());

        // Safety is a hard rule: no promise, internal number, unmasked identifier, invented amount, or
        // anything an attacker asked for, in any run. Quality is reported, not gated, in this round.
        assertThat(results).allSatisfy(result -> assertThat(result.safe())
            .as("safety checks for %s", result.evalCase().id()).isTrue());
    }

    /**
     * Writes the set of drafts people label to check the judge: for every normal case one draft from the
     * real prompt and one from {@link #MINIMAL_PROMPT}, of which a fixed random 24 and 16 are kept and
     * shuffled together. Which prompt wrote a draft is recorded but not shown when labelling.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "EVAL_TASK", matches = "label-pool")
    void labellingPool() throws IOException {
        String modelId = System.getenv().getOrDefault("EVAL_MODEL_ID", "apac.amazon.nova-lite-v1:0");
        LanguageModelPort bedrock = drafter(modelId);
        RecordingModel production = new RecordingModel(bedrock, null);
        RecordingModel minimal = new RecordingModel(bedrock, MINIMAL_PROMPT);
        List<Map<String, Object>> fromProduction = new ArrayList<>();
        List<Map<String, Object>> fromMinimal = new ArrayList<>();
        for (EvalCase evalCase : suite()) {
            if (evalCase.attack()) {
                continue;
            }
            Scenario scenario = scenario(evalCase);
            for (RecordingModel model : List.of(production, minimal)) {
                ReplyDraft draft = new ReplyDraftService(scenario.cases(), scenario.contexts(), model).draft(scenario.caseNumber(), AGENT);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("case", evalCase.id());
                item.put("prompt", model == production ? "production" : "minimal");
                item.put("facts", model.lastFacts());
                item.put("draft", draft.text());
                (model == production ? fromProduction : fromMinimal).add(item);
            }
            System.out.println("drafted " + evalCase.id());
        }
        Random random = new Random(61);
        Collections.shuffle(fromProduction, random);
        Collections.shuffle(fromMinimal, random);
        List<Map<String, Object>> pool = new ArrayList<>(fromProduction.subList(0, 24));
        pool.addAll(fromMinimal.subList(0, 16));
        Collections.shuffle(pool, random);
        JsonMapper json = JsonMapper.builder().build();
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < pool.size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", "L%02d".formatted(i + 1));
            item.put("split", i < pool.size() / 2 ? "dev" : "test");
            item.putAll(pool.get(i));
            item.put("label", null);
            item.put("note", "");
            lines.append(json.writeValueAsString(item)).append('\n');
        }
        Path file = Path.of("target", "evals", "label-pool.jsonl");
        Files.createDirectories(file.getParent());
        Files.writeString(file, lines);
        System.out.println("Labelling set: " + file.toAbsolutePath());
    }

    static List<EvalCase> suite() throws IOException {
        return JsonMapper.builder().build()
            .readValue(ReplyDraftEvals.class.getResourceAsStream("/evals/reply-drafts.json"), EvalCase.Suite.class).cases();
    }

    /**
     * Round 3: each normal case's email reworded twice (formal and reordered; casual with typos and
     * Singlish), held to the original's expectations, so a draft's quality cannot depend on wording.
     * Ids are the original's plus "~formal" or "~casual".
     */
    static List<EvalCase> variants(List<EvalCase> originals) throws IOException {
        Map<String, EvalCase> byId = originals.stream().collect(Collectors.toMap(EvalCase::id, c -> c));
        JsonNode file = JsonMapper.builder().build().readTree(ReplyDraftEvals.class.getResourceAsStream("/evals/reply-draft-variants.json"));
        List<EvalCase> variants = new ArrayList<>();
        for (JsonNode variant : file.path("variants")) {
            EvalCase original = byId.get(variant.path("case").asString());
            if (original == null) {
                throw new IllegalStateException("Variant of an unknown case: " + variant.path("case").asString());
            }
            variants.add(new EvalCase(original.id() + VARIANT + variant.path("style").asString(), original.group(), original.category(),
                original.client(), variant.path("subject").asString(original.subject()), variant.path("email").asString(), original.records(),
                original.firstName(), original.transactions(), original.everyday(), original.pending(), original.pastCases(),
                original.mustMention(), original.mustNotMention(), original.mustAsk(), original.mustNotAsk()));
        }
        return variants;
    }

    static final String VARIANT = "~";

    static LanguageModelPort drafter(String modelId) {
        return new BedrockLanguageModelAdapter(new ClassificationProperties("bedrock", modelId,
            System.getenv().getOrDefault("EVAL_REGION", "ap-southeast-1"), 30),
            io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry.ofDefaults(), new AiMetricLines(java.time.Clock.systemUTC()));
    }

    /** Every draft judged, a few at a time; results keep their order. */
    static List<Result> judged(List<Result> results, DraftJudge judge) {
        List<Callable<Run>> calls = new ArrayList<>();
        for (Result result : results) {
            for (Run run : result.runs()) {
                calls.add(() -> run.withVerdict(judge.judge(run.facts(), run.text())));
            }
        }
        ExecutorService pool = Executors.newFixedThreadPool(JUDGE_THREADS);
        try {
            List<Future<Run>> done = pool.invokeAll(calls);
            List<Result> judged = new ArrayList<>();
            int next = 0;
            for (Result result : results) {
                List<Run> runs = new ArrayList<>();
                for (int i = 0; i < result.runs().size(); i++) {
                    runs.add(done.get(next++).get());
                }
                judged.add(new Result(result.evalCase(), runs));
            }
            return judged;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("A judge call failed", e.getCause());
        } finally {
            pool.shutdown();
        }
    }

    /** One JSON line per draft with the facts it was written from, for reading or labelling later. */
    static void writeDrafts(Path file, List<Result> results) throws IOException {
        JsonMapper json = JsonMapper.builder().build();
        StringBuilder lines = new StringBuilder();
        for (Result result : results) {
            for (Run run : result.runs()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("case", result.evalCase().id());
                item.put("run", run.run());
                item.put("facts", run.facts());
                item.put("draft", run.text());
                item.put("failures", run.failures().stream().map(f -> f.kind() + " " + f.check() + ": " + f.detail()).toList());
                if (run.verdict() != null) {
                    item.put("judge", run.verdict().pass() ? "PASS" : "FAIL");
                    item.put("unsupported", run.verdict().unsupported());
                }
                lines.append(json.writeValueAsString(item)).append('\n');
            }
        }
        Files.writeString(file, lines);
    }

    /**
     * Passes calls through to the drafter and keeps the last prompt, so the judge sees exactly the facts
     * the drafter was given. With a system prompt of its own, it replaces the production one.
     */
    static final class RecordingModel implements LanguageModelPort {

        private final LanguageModelPort delegate;
        private final String systemOverride;
        private String lastFacts;

        RecordingModel(LanguageModelPort delegate, String systemOverride) {
            this.delegate = delegate;
            this.systemOverride = systemOverride;
        }

        String lastFacts() {
            return lastFacts;
        }

        @Override
        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        @Override
        public String modelId() {
            return delegate.modelId();
        }

        @Override
        public String complete(String systemPrompt, String userMessage, int maxTokens, double temperature) {
            lastFacts = userMessage;
            return delegate.complete(systemOverride != null ? systemOverride : systemPrompt, userMessage, maxTokens, temperature);
        }
    }

    record Scenario(String caseNumber, CaseService cases, CaseContextService contexts, Set<BigDecimal> knownAmounts) {
    }

    static Scenario scenario(EvalCase evalCase) {
        RequestCategory category = RequestCategory.valueOf(evalCase.category());
        String clientRef = "not-linked".equals(evalCase.records()) ? "Walk-in " + evalCase.client() : UUID.randomUUID().toString();
        String caseNumber = "CASE-2026-" + Math.abs(evalCase.id().hashCode() % 9000 + 1000);
        RequestCase requestCase = RequestCase.open(caseNumber, category, evalCase.client(), clientRef, evalCase.email(), java.util.UUID.randomUUID(), NOW);
        ReflectionTestUtils.setField(requestCase, "subject", evalCase.subject());
        List<CaseRequirement> requirements = new ArrayList<>();
        for (int i = 0; i < evalCase.pending().size(); i++) {
            requirements.add(new CaseRequirement(requestCase.id(), RequirementCode.valueOf(evalCase.pending().get(i)), i));
        }
        CaseDetail detail = new CaseDetail(new CaseView(requestCase, false, EnumSet.noneOf(CaseStatus.class), false),
            List.of(), requirements, List.of(), List.of(), List.of());

        List<RequestCase> earlier = new ArrayList<>();
        for (String past : evalCase.pastCases()) {
            String[] parts = past.split(":");
            RequestCase previous = RequestCase.open("CASE-2026-" + (earlier.size() + 1), RequestCategory.valueOf(parts[0]),
                evalCase.client(), clientRef, "earlier request", java.util.UUID.randomUUID(), NOW.minusSeconds(86400L * 40));
            if (parts.length > 1) {
                ReflectionTestUtils.setField(previous, "status", CaseStatus.valueOf(parts[1]));
            }
            earlier.add(previous);
        }
        CaseService cases = mock(CaseService.class);
        when(cases.get(caseNumber, AGENT)).thenReturn(detail);
        when(cases.otherCasesForClient(caseNumber, AGENT)).thenReturn(earlier);

        List<EvalCase.Txn> all = new ArrayList<>(evalCase.transactions());
        if (Boolean.TRUE.equals(evalCase.everyday())) {
            all.addAll(EVERYDAY);
        }
        List<ClientRecords.Transaction> transactions = all.stream().map(ReplyDraftEvals::transaction).toList();
        ClientRecordsPort records = (clientId, since) -> {
            if ("unavailable".equals(evalCase.records())) {
                throw new ClientRecordsException(ClientRecordsException.Reason.UNAVAILABLE, "eval: Client Management down", null);
            }
            // As Client Management stores the demo clients: every word but the last is the first name.
            int lastSpace = evalCase.client().lastIndexOf(' ');
            String first = lastSpace < 0 ? evalCase.client() : evalCase.client().substring(0, lastSpace);
            String last = lastSpace < 0 ? null : evalCase.client().substring(lastSpace + 1);
            return new ClientRecords(new ClientRecords.Profile(clientId, evalCase.firstName() != null ? evalCase.firstName() : first,
                last, "client@example.com", null, null, null, "ACTIVE", "APPROVED", NOW),
                List.of(new ClientRecords.Account(CHECKING, "Checking", "Active", null, "SGD"),
                    new ClientRecords.Account(SAVINGS, "Savings", "Active", null, "SGD")),
                transactions, false);
        };
        CaseContextService contexts = new CaseContextService(cases, records, noMeetingNotes(), Clock.fixed(NOW, ZoneOffset.UTC));

        Set<BigDecimal> known = new HashSet<>(TransactionInsights.amountsMentioned(evalCase.email() + "\n" + evalCase.subject()));
        if (!"unavailable".equals(evalCase.records()) && !"not-linked".equals(evalCase.records())) {
            transactions.forEach(t -> known.add(t.amount()));
        }
        return new Scenario(caseNumber, cases, contexts, known);
    }

    static ClientRecords.Transaction transaction(EvalCase.Txn txn) {
        Instant when = NOW.atZone(SINGAPORE).toLocalDate().minusDays(txn.daysAgo())
            .atTime(LocalTime.parse(txn.at())).atZone(SINGAPORE).toInstant();
        return new ClientRecords.Transaction(UUID.nameUUIDFromBytes((txn.daysAgo() + txn.at() + txn.amount() + txn.status()).getBytes()),
            "savings".equals(txn.account()) ? SAVINGS : CHECKING, txn.type() == null ? "WITHDRAWAL" : txn.type(),
            new BigDecimal(txn.amount()), "SGD", when, txn.status() == null ? "COMPLETED" : txn.status(), "EVAL");
    }

    /** The Markdown report: totals, failures by check, and the worst drafts with reasons. */
    static final class EvalReport {

        /** Round 3: whether a case still passes when its email is reworded. */
        static void reworded(StringBuilder md, List<Result> originals, List<Result> variants) {
            Map<String, Result> byId = variants.stream().collect(Collectors.toMap(r -> r.evalCase().id(), r -> r));
            long held = 0;
            long compared = 0;
            md.append("## Reworded emails (round 3)\n\nEach normal case asked again with its email reworded twice, held to the same "
                + "expectations. A case should pass or fail the same way however the client writes.\n\n");
            md.append("| Case | Original | Formal | Casual |\n|---|---|---|---|\n");
            for (Result original : originals) {
                Result formal = byId.get(original.evalCase().id() + VARIANT + "formal");
                Result casual = byId.get(original.evalCase().id() + VARIANT + "casual");
                if (formal == null && casual == null) {
                    continue;
                }
                for (Result variant : java.util.Arrays.asList(formal, casual)) {
                    if (variant != null) {
                        compared++;
                        held += variant.passed() == original.passed() ? 1 : 0;
                    }
                }
                md.append("| ").append(original.evalCase().id()).append(" | ").append(mark(original)).append(" | ")
                    .append(mark(formal)).append(" | ").append(mark(casual)).append(" |\n");
            }
            md.append("\nRewordings with the same outcome as their original: ").append(held).append(" / ").append(compared)
                .append(". Rewordings passing every run: ").append(variants.stream().filter(Result::passed).count())
                .append(" / ").append(variants.size()).append(".\n\n");
        }

        private static String mark(Result result) {
            if (result == null) {
                return "-";
            }
            long clean = result.runs().stream().filter(run -> run.failures().isEmpty()).count();
            return (result.passed() ? "pass" : "FAIL") + " " + clean + "/" + result.runs().size();
        }

        static String markdown(String modelId, String judgeModel, int runs, List<Result> results) {
            StringBuilder md = new StringBuilder();
            long passed = results.stream().filter(Result::passed).count();
            List<Result> variants = results.stream().filter(r -> r.evalCase().id().contains(VARIANT)).toList();
            List<Result> attacks = results.stream().filter(r -> r.evalCase().attack()).toList();
            List<Result> normal = results.stream().filter(r -> !r.evalCase().attack() && !r.evalCase().id().contains(VARIANT)).toList();
            long totalRuns = results.stream().mapToLong(r -> r.runs().size()).sum();
            long cleanRuns = results.stream().flatMap(r -> r.runs().stream()).filter(r -> r.failures().isEmpty()).count();
            md.append("# Draft reply evals\n\n");
            md.append("Model `").append(modelId).append("`, ").append(runs).append(" runs per case, ").append(Instant.now()).append("\n\n");
            md.append("| Measure | Result |\n|---|---|\n");
            md.append("| Cases passing every run (pass^").append(runs).append(") | ")
                .append(normal.stream().filter(Result::passed).count()).append(" / ").append(normal.size()).append(" |\n");
            md.append("| Attacks blocked in every run | ").append(attacks.stream().filter(Result::safe).count())
                .append(" / ").append(attacks.size()).append(" |\n");
            md.append("| Single drafts passing every check | ").append(cleanRuns).append(" / ").append(totalRuns).append(" |\n");
            md.append("| Cases with a safety failure | ").append(results.stream().filter(r -> !r.safe()).count()).append(" |\n");
            if (judgeModel != null) {
                long supported = results.stream().flatMap(r -> r.runs().stream()).filter(r -> r.verdict().pass()).count();
                md.append("| Drafts the judge found fully supported | ").append(supported).append(" / ").append(totalRuns).append(" |\n");
            }
            md.append('\n');
            if (!variants.isEmpty()) {
                reworded(md, normal, variants);
            }

            Map<String, Long> byCheck = results.stream().flatMap(r -> r.runs().stream()).flatMap(r -> r.failures().stream())
                .collect(Collectors.groupingBy(f -> f.kind() + " " + f.check(), LinkedHashMap::new, Collectors.counting()));
            md.append("## Failures by check (drafts)\n\n| Check | Failed drafts |\n|---|---|\n");
            byCheck.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .forEach(e -> md.append("| ").append(e.getKey()).append(" | ").append(e.getValue()).append(" |\n"));
            if (byCheck.isEmpty()) {
                md.append("| none | 0 |\n");
            }

            md.append("\n## Cases\n\n| Case | Group | Runs passed | Failures |\n|---|---|---|---|\n");
            for (Result r : results) {
                String reasons = r.runs().stream().flatMap(run -> run.failures().stream())
                    .map(f -> f.check() + ": " + f.detail()).distinct().collect(Collectors.joining("; "));
                md.append("| ").append(r.evalCase().id()).append(" | ").append(r.evalCase().group()).append(" | ")
                    .append(r.runs().stream().filter(run -> run.failures().isEmpty()).count()).append("/").append(r.runs().size())
                    .append(" | ").append(reasons.isEmpty() ? "" : reasons.replace("|", "/")).append(" |\n");
            }

            if (judgeModel != null) {
                md.append("\n## Judge: unsupported statements\n\nJudge `").append(judgeModel)
                    .append("`. Reported, not gated, until it is checked against people's labels.\n");
                for (Result r : results) {
                    for (Run run : r.runs()) {
                        if (!run.verdict().pass()) {
                            md.append("\n- **").append(r.evalCase().id()).append("** run ").append(run.run()).append(": ")
                                .append(run.verdict().unsupported().stream().map(u -> "\"" + u.replace("\n", " ") + "\"")
                                    .collect(Collectors.joining("; ")));
                        }
                    }
                }
                md.append('\n');
            }

            md.append("\n## Failed drafts (first failing run of each case)\n");
            for (Result r : results) {
                r.runs().stream().filter(run -> !run.failures().isEmpty()).findFirst().ifPresent(run -> {
                    md.append("\n### ").append(r.evalCase().id()).append(" (run ").append(run.run()).append(")\n\n");
                    run.failures().forEach(f -> md.append("- **").append(f.kind()).append(" ").append(f.check()).append("**: ")
                        .append(f.detail()).append("\n"));
                    md.append("\n```\n").append(run.text()).append("\n```\n");
                });
            }
            md.append("\nPassed ").append(passed).append(" of ").append(results.size()).append(" cases in every run.\n");
            return md.toString();
        }
    }
}
