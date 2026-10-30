package com.scrooge.crm.engagementoutreach.infrastructure.config;

import com.scrooge.crm.engagementoutreach.domain.attempt.LoggingSettings;
import com.scrooge.crm.engagementoutreach.domain.campaign.ScoringSettings;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.PriorityScorer;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementCalculator;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactRules;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleSettings;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Publishes the validated settings and the clock as beans that domain services can inject. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OutreachProperties.class)
public class DomainSettingsConfig {

    /** System time in UTC. Tests replace it with a fixed clock. */
    @Bean
    Clock clock(@org.springframework.beans.factory.annotation.Value("${crm.outreach.workflow.demo-clock:false}") boolean demoClock,
            @org.springframework.beans.factory.annotation.Value("${crm.outreach.mode:demo}") String mode) {
        if (demoClock && !mode.equalsIgnoreCase("demo")) throw new IllegalArgumentException("Workflow demo clock requires demo mode");
        return demoClock ? new com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowDemoClock(Clock.systemUTC()) : Clock.systemUTC();
    }

    @Bean
    BusinessCalendar businessCalendar(Clock clock, OutreachProperties properties) {
        return new BusinessCalendar(clock, properties.zone());
    }

    @Bean
    EngagementCalculator engagementCalculator(RuleSettings rules, BusinessCalendar calendar) {
        return new EngagementCalculator(rules, calendar);
    }

    @Bean
    ContactRules contactRules(RuleSettings rules, LoggingSettings logging, BusinessCalendar calendar) {
        return new ContactRules(rules, logging, calendar);
    }

    /** The spec §8.3 factors. A new factor is registered in {@link PriorityScorer#standardFactors()}. */
    @Bean
    PriorityScorer priorityScorer() {
        return new PriorityScorer(PriorityScorer.standardFactors());
    }

    @Bean
    RuleSettings ruleSettings(OutreachProperties properties) {
        return properties.rules();
    }

    @Bean
    LoggingSettings loggingSettings(OutreachProperties properties) {
        return properties.logging();
    }

    @Bean
    ScoringSettings scoringSettings(OutreachProperties properties) {
        return properties.scoring();
    }
}
