package com.scrooge.crm.engagementoutreach;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import com.scrooge.crm.engagementoutreach.infrastructure.development.DevelopmentSeedCommand;

/**
 * Engagement and Outreach: contact attempts, engagement state, campaign eligibility and agent
 * call queues. The only class in the root package.
 *
 * <p>ScheduledWorkersConfig enables normal replica workers; one-shot maintenance disables them.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class EngagementOutreachApplication {

    public static void main(String[] args) throws InterruptedException {
        String command = System.getenv("CRM_MAINTENANCE_COMMAND");
        if (command != null && !command.isBlank()) {
            if (!DevelopmentSeedCommand.COMMAND.equals(command)) throw new IllegalArgumentException("Unknown maintenance command");
            System.exit(DevelopmentSeedCommand.execute());
            return;
        }
        SpringApplication.run(EngagementOutreachApplication.class, args);
    }
}
