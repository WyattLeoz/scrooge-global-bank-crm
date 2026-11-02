import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.TransactionImportRunner;
import com.scrooge.crm.importer.CoreBankingImportApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * One local bootstrap invocation of the real importer, without web servers or dispatchers. It reads
 * the bank files waiting in CRM_BANK_FILES_DIRECTORY/inbound, as the scheduled import task reads its
 * bucket. A file whose content was imported before is SKIPPED, which is how a repeated bootstrap ends.
 */
class ImportDummyTransactions {
    public static void main(String[] args) {
        try (var context = new SpringApplicationBuilder(CoreBankingImportApplication.class)
                .web(WebApplicationType.NONE)
                .profiles("importer")
                .run("--logging.level.root=ERROR", "--spring.profiles.active=importer",
                        "--spring.main.web-application-type=none", "--spring.flyway.enabled=false")) {
            var invocation = context.getBean(TransactionImportRunner.class).runImport();
            if (invocation.lockHeldElsewhere()) {
                throw new IllegalStateException("Another import run is in progress; try again when it ends.");
            }
            if (invocation.runs().isEmpty()) {
                throw new IllegalStateException("The importer found no bank file to import.");
            }
            for (var result : invocation.runs()) {
                System.out.printf("BOOTSTRAP run=%s status=%s processed=%d accepted=%d rejected=%d%n",
                        result.runId(), result.status(), result.processed(), result.accepted(), result.rejected());
                boolean imported = result.status() == ImportRunStatus.SUCCEEDED && result.rejected() == 0;
                if (!imported && result.status() != ImportRunStatus.SKIPPED) {
                    throw new IllegalStateException("Dummy import did not finish successfully; inspect its import-run audit evidence.");
                }
            }
        }
    }
}
