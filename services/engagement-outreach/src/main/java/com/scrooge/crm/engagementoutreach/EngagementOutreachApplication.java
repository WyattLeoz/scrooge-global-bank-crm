package com.scrooge.crm.engagementoutreach;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Engagement and Outreach: contact attempts, callbacks and the Agent's call queue. The only class
 * in the root package.
 *
 * <p>The service has no one-shot maintenance commands. A task started with one fails at once
 * instead of running a server that never exits.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class EngagementOutreachApplication {

    public static void main(String[] args) {
        String command = System.getenv("CRM_MAINTENANCE_COMMAND");
        if (command != null && !command.isBlank()) {
            throw new IllegalArgumentException("Unknown maintenance command: Engagement and Outreach has none");
        }
        SpringApplication.run(EngagementOutreachApplication.class, args);
    }
}
