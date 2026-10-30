package com.scrooge.crm.engagementoutreach.support;

import com.scrooge.crm.engagementoutreach.EngagementOutreachApplication;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Local-only entry point. Test classpath keeps throwaway identity/containers out of the app jar. */
public final class WorkflowLocalDemo {
    public static void main(String[] args) throws Exception {
        try (var postgres = new PostgreSQLContainer(Postgres17.IMAGE)) {
            postgres.start();
            try (var app = new SpringApplicationBuilder(EngagementOutreachApplication.class, TestJwt.Config.class)
                    .properties("crm.outreach.workflow.model=fake")
                    .run("--server.address=127.0.0.1", "--server.port=0",
                            "--spring.datasource.url=" + postgres.getJdbcUrl(),
                            "--spring.datasource.username=" + postgres.getUsername(),
                            "--spring.datasource.password=" + postgres.getPassword(),
                            "--crm.outreach.mode=demo", "--crm.outreach.demo.seed-on-startup=false",
                            "--crm.outreach.scheduling.enabled=false",
                            "--crm.outreach.workflow.max-live-requests=5",
                            "--crm.outreach.workflow.demo-clock=true", "--crm.outreach.workflow.worker-enabled=false",
                            "--debug=false", "--trace=false",
                            "--logging.level.root=INFO", "--logging.level.org.springframework=INFO",
                            "--logging.level.org.springframework.web=INFO",
                            "--logging.level.org.springframework.jdbc=INFO",
                            "--logging.level.org.hibernate.SQL=INFO")) {
                var clients = WorkflowDemoData.seed(app.getBean(JdbcTemplate.class));
                int port = ((WebServerApplicationContext) app).getWebServer().getPort();
                var server = new ProcessBuilder("node", "dev/workflow-server.mjs")
                        .directory(Path.of("").toAbsolutePath().toFile()).inheritIO();
                server.environment().put("WORKFLOW_DEMO_MODEL",
                        app.getEnvironment().getProperty("crm.outreach.workflow.model"));
                server.environment().put("WORKFLOW_DEMO_MODEL_ID",
                        app.getEnvironment().getProperty("crm.outreach.workflow.model-id", ""));
                server.environment().put("WORKFLOW_DEMO_REGION",
                        app.getEnvironment().getProperty("crm.outreach.workflow.region", ""));
                server.environment().put("WORKFLOW_DEMO_BACKEND", "http://127.0.0.1:" + port);
                server.environment().put("WORKFLOW_DEMO_CAMPAIGN", clients.campaign().toString());
                server.environment().put("WORKFLOW_DEMO_TOKEN", "Bearer " + TestJwt.token(c -> c
                        .subject(TestJwt.MAYA).expirationTime(Date.from(Instant.now().plusSeconds(12 * 3600)))));
                var child = server.start();
                var closed = new AtomicBoolean();
                var cleanup = new Thread(() -> {
                    if (closed.compareAndSet(false, true)) {
                        child.destroy();
                        app.close();
                        postgres.stop();
                    }
                }, "workflow-demo-cleanup");
                Runtime.getRuntime().addShutdownHook(cleanup);
                try {
                    if (child.waitFor() != 0) throw new IllegalStateException("Local frontend stopped; see output above.");
                } finally {
                    Runtime.getRuntime().removeShutdownHook(cleanup);
                    child.destroy();
                }
            }
        }
    }
}
