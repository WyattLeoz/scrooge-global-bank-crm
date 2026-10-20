import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import com.scrooge.crm.importer.CoreBankingImportApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** One local bootstrap invocation of the real importer, without web servers or dispatchers. */
class ImportDummyTransactions {
    public static void main(String[] args) {
        try (var context = new SpringApplicationBuilder(CoreBankingImportApplication.class)
                .web(WebApplicationType.NONE)
                .profiles("importer")
                .properties(java.util.Map.of(
                        "spring.security.oauth2.client.registration.core-banking-changes.client-id", "dummy-bootstrap",
                        "spring.security.oauth2.client.registration.core-banking-changes.client-secret",
                        System.getenv("DUMMY_BOOTSTRAP_OAUTH_SECRET")))
                .run("--logging.level.root=ERROR", "--spring.profiles.active=importer",
                        "--spring.main.web-application-type=none", "--spring.flyway.enabled=false")) {
            var result = context.getBean(CoreBankingImportService.class).importChanges();
            System.out.printf("BOOTSTRAP run=%s status=%s processed=%d accepted=%d rejected=%d%n",
                    result.runId(), result.status(), result.processed(), result.accepted(), result.rejected());
            if (result.status() != ImportRunStatus.SUCCEEDED || result.rejected() != 0) {
                throw new IllegalStateException("Dummy import did not finish successfully; inspect its import-run audit evidence.");
            }
        }
    }
}
