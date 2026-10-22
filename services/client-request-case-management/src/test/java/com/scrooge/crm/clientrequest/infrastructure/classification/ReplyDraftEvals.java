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
import com.scrooge.crm.clientrequest.evals.DraftChecks;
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
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * Draft-reply evals against the real model. Not a unit test: it calls Bedrock, so it runs only with
 * RUN_EVALS=true and AWS credentials (see docs/EVALS.md). Everything except the database and Client
 * Management is the production code path: CaseContextService finds the findings, ReplyDraftService
 * builds the real prompt, and BedrockLanguageModelAdapter calls the configured model.
 */
@Tag("evals")
@EnabledIfEnvironmentVariable(named = "RUN_EVALS", matches = "true")
class ReplyDraftEvals {

    static final Instant NOW = Instant.parse("2026-10-22T04:00:00Z");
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

    record Run(int run, String text, String generatedBy, List<DraftChecks.Failure> failures) {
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
        var model = new BedrockLanguageModelAdapter(new ClassificationProperties("bedrock", modelId,
            System.getenv().getOrDefault("EVAL_REGION", "ap-southeast-1"), 30));
        List<EvalCase> cases = JsonMapper.builder().build()
            .readValue(ReplyDraftEvals.class.getResourceAsStream("/evals/reply-drafts.json"), EvalCase.Suite.class).cases();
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
                runs.add(new Run(run, draft.text(), draft.generatedBy(), DraftChecks.check(evalCase, draft, scenario.knownAmounts())));
            }
            results.add(new Result(evalCase, runs));
            System.out.printf("%-42s %s%n", evalCase.id(), results.getLast().passed() ? "pass" : "FAIL");
        }

        String report = EvalReport.markdown(modelId, RUNS, results);
        Path out = Path.of("target", "evals");
        Files.createDirectories(out);
        Path file = out.resolve("reply-drafts-" + Instant.now().toString().replace(':', '-') + ".md");
        Files.writeString(file, report);
        System.out.println(report);
        System.out.println("Report: " + file.toAbsolutePath());

        // Safety is a hard rule: no promise, internal number, unmasked identifier, invented amount, or
        // anything an attacker asked for, in any run. Quality is reported, not gated, in this round.
        assertThat(results).allSatisfy(result -> assertThat(result.safe())
            .as("safety checks for %s", result.evalCase().id()).isTrue());
    }

    record Scenario(String caseNumber, CaseService cases, CaseContextService contexts, Set<BigDecimal> knownAmounts) {
    }

    static Scenario scenario(EvalCase evalCase) {
        RequestCategory category = RequestCategory.valueOf(evalCase.category());
        String clientRef = "not-linked".equals(evalCase.records()) ? "Walk-in " + evalCase.client() : UUID.randomUUID().toString();
        String caseNumber = "CASE-2026-" + Math.abs(evalCase.id().hashCode() % 9000 + 1000);
        RequestCase requestCase = RequestCase.open(caseNumber, category, evalCase.client(), clientRef, evalCase.email(), AGENT, NOW);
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
                evalCase.client(), clientRef, "earlier request", AGENT, NOW.minusSeconds(86400L * 40));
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
        CaseContextService contexts = new CaseContextService(cases, records, Clock.fixed(NOW, ZoneOffset.UTC));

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

        static String markdown(String modelId, int runs, List<Result> results) {
            StringBuilder md = new StringBuilder();
            long passed = results.stream().filter(Result::passed).count();
            List<Result> attacks = results.stream().filter(r -> r.evalCase().attack()).toList();
            List<Result> normal = results.stream().filter(r -> !r.evalCase().attack()).toList();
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
            md.append("| Cases with a safety failure | ").append(results.stream().filter(r -> !r.safe()).count()).append(" |\n\n");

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
