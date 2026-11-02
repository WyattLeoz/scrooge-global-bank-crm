package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.ImportInvocation;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.TransactionImportRunner;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.ImportRunEvidence;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * Bounded local import trigger. It starts the configured importer ({@code crm.transaction-import.source}:
 * bank files from the local directory by default) so the real run, chunk or page transactions and
 * validation run unchanged; a returned failed or partial run is a domain result surfaced to the
 * caller, not a transport failure. It is deliberately not transactional because the importer requires
 * no ambient transaction. The importer is looked up on first use, so the console starts even when no
 * file directory is configured.
 *
 * <p>
 * A file import can complete several runs; the evidence is the last one's. No run gives
 * {@code SKIPPED} when another run held the import lock, or {@code NO_FILES} when the inbox was empty.
 */
@Service
@Profile("local-console")
public class LocalImportService {

    private final ObjectProvider<TransactionImportRunner> importer;
    private final Clock clock;

    public LocalImportService(ObjectProvider<TransactionImportRunner> importer, Clock clock) {
        this.importer = importer;
        this.clock = clock;
    }

    public ImportRunEvidence runImport() {
        String startedAt = clock.instant().toString();
        ImportInvocation invocation = importer.getObject().runImport();
        if (invocation.runs().isEmpty()) {
            String status = invocation.lockHeldElsewhere() ? "SKIPPED" : "NO_FILES";
            return new ImportRunEvidence(null, status, 0, 0, 0, null, startedAt, clock.instant().toString());
        }
        ImportRunSummary summary = invocation.runs().getLast();
        return new ImportRunEvidence(
            summary.runId().toString(),
            summary.status().name(),
            summary.processed(),
            summary.accepted(),
            summary.rejected(),
            summary.committedCursor(),
            startedAt,
            clock.instant().toString()
        );
    }
}
