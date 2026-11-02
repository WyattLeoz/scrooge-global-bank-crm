import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import com.scrooge.crm.importer.CoreBankingImportApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** One local bootstrap invocation of the real importer, without web servers or dispatchers. */
class ImportDummyTransactions {
    public static void main(String[] args) {
        // The bank credentials come from CRM_CORE_BANKING_CLIENT_ID and _SECRET, as for the import task.
        try (var context = new SpringApplicationBuilder(CoreBankingImportApplication.class)
                .web(WebApplicationType.NONE)
                .profiles("importer")
                .run("--logging.level.root=ERROR", "--spring.profiles.active=importer",
                        "--spring.main.web-application-type=none", "--spring.flyway.enabled=false")) {
            var result = context.getBean(CoreBankingImportService.class).importChanges()
                    .orElseThrow(() -> new IllegalStateException("Another import run is in progress; try again when it ends."));
            System.out.printf("BOOTSTRAP run=%s status=%s processed=%d accepted=%d rejected=%d%n",
                    result.runId(), result.status(), result.processed(), result.accepted(), result.rejected());
            if (result.status() != ImportRunStatus.SUCCEEDED || result.rejected() != 0) {
                throw new IllegalStateException("Dummy import did not finish successfully; inspect its import-run audit evidence.");
            }
        }
    }
}
