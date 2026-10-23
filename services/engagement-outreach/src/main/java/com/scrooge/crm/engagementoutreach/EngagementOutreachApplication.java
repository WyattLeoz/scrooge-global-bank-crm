package com.scrooge.crm.engagementoutreach;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Engagement and Outreach: contact attempts, engagement state, campaign eligibility and agent
 * call queues. The only class in the root package.
 *
 * <p>Scheduling is enabled here because the nightly evaluation job and the event dispatcher run on
 * every replica and coordinate through the database, not through a leader elected elsewhere.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class EngagementOutreachApplication {

    public static void main(String[] args) {
        SpringApplication.run(EngagementOutreachApplication.class, args);
    }
}
