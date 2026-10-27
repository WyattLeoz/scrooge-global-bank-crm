package com.scrooge.crm.engagementoutreach.infrastructure.development;

import com.scrooge.crm.engagementoutreach.EngagementOutreachApplication;
import com.scrooge.crm.engagementoutreach.domain.scope.PublishedDataUnavailableException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.boot.SpringApplication;

/** Explicit one-shot development task; never invoked by a normal server startup. */
public final class DevelopmentSeedCommand {
    public static final String COMMAND = "seed-development";
    private DevelopmentSeedCommand() { }

    public record Settings(Duration waitTime, Instant minimumCapture) {
        public static Settings from(Map<String, String> environment) {
            if (!"true".equals(environment.get("CRM_OUTREACH_DEVELOPMENT_SEED_ENABLED"))
                    || !java.util.Set.of("dev", "local").contains(environment.getOrDefault("CRM_DEPLOYMENT_ENVIRONMENT", ""))
                    || !"integrated".equals(environment.get("CRM_OUTREACH_MODE"))) {
                throw new IllegalStateException("Development seed requires explicit enablement, dev/local environment and integrated mode");
            }
            int seconds = Integer.parseInt(environment.getOrDefault("CRM_OUTREACH_DEVELOPMENT_SEED_WAIT_SECONDS", "1200"));
            if (seconds < 0 || seconds > 1200) throw new IllegalArgumentException("Seed wait must be between 0 and 1200 seconds");
            Instant minimum = Instant.parse(environment.getOrDefault("CRM_OUTREACH_DEVELOPMENT_SEED_NOT_BEFORE", "1970-01-01T00:00:00Z"));
            return new Settings(Duration.ofSeconds(seconds), minimum);
        }
    }

    public static int execute() throws InterruptedException {
        Settings settings = Settings.from(System.getenv());
        // Command-line properties take precedence over inherited task environment variables.
        try (var context = SpringApplication.run(EngagementOutreachApplication.class,
                "--spring.main.web-application-type=none",
                "--crm.outreach.scheduling.enabled=false",
                "--crm.outreach.snapshot-sync.enabled=false",
                "--crm.outreach.jobs.enabled=false",
                "--crm.outreach.events.dispatch-enabled=false",
                "--crm.outreach.demo.seed-on-startup=false")) {
            var seeder = context.getBean(IntegratedDevelopmentSeeder.class);
            long deadline = System.nanoTime() + settings.waitTime().toNanos();
            do {
                try {
                    var report = seeder.seedOnce(settings.minimumCapture());
                    if (report.clients() > 0) {
                        System.out.println("Development outreach seed: " + report);
                        return 0;
                    }
                } catch (PublishedDataUnavailableException unavailable) {
                    // No writes commit without a fresh publication. Normal replicas perform sync.
                }
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) break;
                Thread.sleep(Math.min(10_000, Math.max(1, remaining / 1_000_000)));
            } while (!Thread.currentThread().isInterrupted());
            System.out.println("Development outreach seed deferred: fresh synchronized synthetic clients unavailable; retry on deploy/resume.");
            return 2;
        }
    }
}
