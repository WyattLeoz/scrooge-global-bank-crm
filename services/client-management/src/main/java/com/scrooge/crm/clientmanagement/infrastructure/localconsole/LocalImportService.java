package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.ImportRunEvidence;
import java.time.Clock;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * Bounded local import trigger. It calls {@code CoreBankingImportService.importChanges()} so the real
 * checkpoint/page transactions and validation run unchanged; a returned failed or partial run is a
 * domain result surfaced to the caller, not a transport failure. It is deliberately not transactional
 * because the import service requires no ambient transaction.
 */
@Service
@Profile("local-console")
public class LocalImportService {

    private final CoreBankingImportService importer;
    private final Clock clock;

    public LocalImportService(CoreBankingImportService importer, Clock clock) {
        this.importer = importer;
        this.clock = clock;
    }

    public ImportRunEvidence runImport() {
        String startedAt = clock.instant().toString();
        Optional<ImportRunSummary> result = importer.importChanges();
        if (result.isEmpty()) {
            // Another run held the import lock, so this one recorded nothing.
            return new ImportRunEvidence(null, "SKIPPED", 0, 0, 0, null, startedAt, clock.instant().toString());
        }
        ImportRunSummary summary = result.get();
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
