package com.scrooge.crm.clientmanagement.infrastructure.onboarding;

import com.scrooge.crm.clientmanagement.domain.onboarding.ClientOnboardingService;
import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingQueueMessage;
import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingQueuePort;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "crm.onboarding.poller.enabled", havingValue = "true", matchIfMissing = true)
public class OnboardingReadingsPoller {

    private static final Logger log = LoggerFactory.getLogger(OnboardingReadingsPoller.class);

    private final OnboardingQueuePort queuePort;
    private final ClientOnboardingService onboardingService;

    public OnboardingReadingsPoller(OnboardingQueuePort queuePort, ClientOnboardingService onboardingService) {
        this.queuePort = queuePort;
        this.onboardingService = onboardingService;
    }

    @Scheduled(fixedDelayString = "${crm.onboarding.poller.interval-ms:5000}")
    public void poll() {
        try {
            List<OnboardingQueueMessage> messages = queuePort.pollReadings();
            for (OnboardingQueueMessage message : messages) {
                try {
                    onboardingService.applyReading(message.s3Key(), message.status(), message.extractionJson());
                    queuePort.acknowledge(message.receiptHandle());
                } catch (Exception ex) {
                    log.error("Failed to apply reading for s3Key={}: {}", message.s3Key(), ex.getMessage(), ex);
                }
            }
        } catch (Exception ex) {
            log.error("Error occurred while polling onboarding readings: {}", ex.getMessage(), ex);
        }
    }
}
