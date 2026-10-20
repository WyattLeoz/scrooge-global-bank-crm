package com.scrooge.crm.clientmanagement.infrastructure.lambda;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import com.scrooge.crm.importer.CoreBankingImportApplication;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;

/**
 * Thin AWS Lambda entry point for the hourly core-banking import. It invokes
 * {@link CoreBankingImportService#importChanges()} <strong>exactly once</strong> per Lambda
 * invocation and returns only the sanitized terminal summary.
 *
 * <p>
 * The handler starts a minimal, headless {@link CoreBankingImportApplication} context on the first
 * invocation (the container reuses it across warm invocations) and closes it on
 * {@link #close()}, which the Lambda runtime calls during container shutdown. The context is
 * deliberately not the full application: the importer process must not start a servlet container, an
 * in-process import trigger, or any outbox/retention scheduler that the continuously running ECS
 * service owns.
 *
 * <p>
 * Only the run identifier, terminal status, and counts leave the process. Transaction payloads,
 * amounts, tokens, and secrets are never present, and the opaque committed source cursor is
 * deliberately omitted from the result: it is durable in the checkpoint, not in the Lambda response.
 * A terminal {@code FAILED} run raises {@link ImportInvocationException} so the EventBridge Scheduler
 * retry policy and dead-letter queue observe the failure.
 */
public class CoreBankingImportLambdaHandler
    implements RequestHandler<Map<String, Object>, Map<String, Object>>, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(CoreBankingImportLambdaHandler.class);

    private final Object contextLock = new Object();

    private volatile ConfigurableApplicationContext applicationContext;
    private volatile CoreBankingImportService importService;
    private volatile String legalEntityId;

    /** Production constructor: the Lambda container boots the headless import context lazily. */
    public CoreBankingImportLambdaHandler() {
        // The legal entity and import service are resolved from the headless context on first use.
    }

    /**
     * Test seam: inject an already-constructed import service so the single-invocation and sanitized
     * output contract can be proven without booting a database-backed context.
     */
    CoreBankingImportLambdaHandler(CoreBankingImportService importService, String legalEntityId) {
        if (importService == null) {
            throw new IllegalArgumentException("Import service is required for the test seam");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("Legal entity ID is required");
        }
        this.importService = importService;
        this.legalEntityId = legalEntityId;
    }

    @Override
    public Map<String, Object> handleRequest(Map<String, Object> input, Context lambdaContext) {
        CoreBankingImportService service = service();
        ImportRunSummary summary = service.importChanges();
        String resolvedLegalEntity = resolvedLegalEntityId();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runId", summary.runId().toString());
        result.put("status", summary.status().name());
        result.put("processed", summary.processed());
        result.put("accepted", summary.accepted());
        result.put("rejected", summary.rejected());
        result.put("legalEntityId", resolvedLegalEntity);

        if (summary.status() == ImportRunStatus.FAILED) {
            // The Failed status already recorded its safe failure category in the run and audit
            // evidence; surface a payload-free signal so the Scheduler retry/DLQ policy applies.
            throw new ImportInvocationException(
                "Core-banking import run " + summary.runId() + " failed; see the run audit evidence for "
                    + "the safe failure category");
        }

        log.info("Core-banking import invocation completed as {} for run {}", summary.status(), summary.runId());
        return result;
    }

    private CoreBankingImportService service() {
        CoreBankingImportService existing = importService;
        if (existing != null) {
            return existing;
        }
        synchronized (contextLock) {
            if (importService == null) {
                // Terraform supplies only the secret ARNs; the importer reads the values at runtime so
                // no credential is ever a Lambda environment value or a Terraform state value.
                Map<String, String> secretDefaults = resolveSecretDefaults();
                applicationContext = new SpringApplicationBuilder(CoreBankingImportApplication.class)
                    .web(org.springframework.boot.WebApplicationType.NONE)
                    .profiles("importer")
                    .properties(asKeyValueArray(secretDefaults))
                    .run();
                importService = applicationContext.getBean(CoreBankingImportService.class);
                legalEntityId = applicationContext.getEnvironment()
                    .getRequiredProperty("crm.core-banking.legal-entity-id");
            }
            return importService;
        }
    }

    private Map<String, String> resolveSecretDefaults() {
        try (SecretsManagerClient client = SecretsManagerClient.create()) {
            return new SecretsManagerImporterSecretResolver(client, System.getenv()).resolve();
        }
    }

    /** Converts resolved property pairs into the {@code key=value} form the builder accepts. */
    private static String[] asKeyValueArray(Map<String, String> properties) {
        return properties.entrySet().stream()
            .map(entry -> entry.getKey() + "=" + entry.getValue())
            .toArray(String[]::new);
    }

    private String resolvedLegalEntityId() {
        String resolved = legalEntityId;
        if (resolved != null) {
            return resolved;
        }
        // service() has already booted the context and resolved the legal entity.
        return applicationContext.getEnvironment().getRequiredProperty("crm.core-banking.legal-entity-id");
    }

    /** Closes the headless context when the Lambda container shuts down. */
    @Override
    public void close() {
        ConfigurableApplicationContext context = applicationContext;
        if (context != null) {
            context.close();
        }
    }
}
