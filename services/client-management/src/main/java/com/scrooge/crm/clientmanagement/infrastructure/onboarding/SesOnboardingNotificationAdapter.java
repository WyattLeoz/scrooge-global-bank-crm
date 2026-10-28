package com.scrooge.crm.clientmanagement.infrastructure.onboarding;

import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingNotificationPort;
import com.scrooge.crm.clientmanagement.infrastructure.config.SesProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.Body;
import software.amazon.awssdk.services.sesv2.model.Content;
import software.amazon.awssdk.services.sesv2.model.Destination;
import software.amazon.awssdk.services.sesv2.model.EmailContent;
import software.amazon.awssdk.services.sesv2.model.Message;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

@Component
public class SesOnboardingNotificationAdapter implements OnboardingNotificationPort {

    private static final Logger log = LoggerFactory.getLogger(SesOnboardingNotificationAdapter.class);

    private final SesV2Client sesClient;
    private final SesProperties sesProperties;
    private final String portalUrl;

    @Autowired
    public SesOnboardingNotificationAdapter(
        @Autowired(required = false) SesV2Client sesClient,
        @Autowired(required = false) SesProperties sesProperties,
        @Value("${crm.onboarding.portal-url:http://localhost:5173/onboard/verify}") String portalUrl
    ) {
        this.sesClient = sesClient;
        this.sesProperties = sesProperties;
        this.portalUrl = portalUrl;
    }

    @Override
    public void sendDirectMagicLinkEmail(String recipientEmail, String firstName, String lastName, String rawToken) {
        if (sesClient == null || sesProperties == null) {
            log.warn("SES client or properties not available; skipping direct magic link email to {}", recipientEmail);
            return;
        }
        try {
            String portalBase = (portalUrl != null && !portalUrl.isBlank()) ? portalUrl : "http://localhost:5173/onboard/verify";
            String linkUrl = portalBase + "?token=" + rawToken;
            String from = (sesProperties.fromAddress() != null && !sesProperties.fromAddress().isBlank())
                ? sesProperties.fromAddress()
                : "no-reply@scrooge.stream";
            String subject = "Scrooge CRM — Your Onboarding Verification Link";
            String body = """
                Dear %s %s,

                Please verify your identity and proof of address documents by opening your secure onboarding portal:

                %s

                This link will expire in 48 hours.

                Sincerely,
                Scrooge CRM Support
                """.formatted(firstName, lastName, linkUrl);

            log.info("Sending onboarding magic link email via SES from {} to {} with link {}", from, recipientEmail, linkUrl);

            SendEmailRequest request = SendEmailRequest.builder()
                .fromEmailAddress(from)
                .destination(Destination.builder().toAddresses(recipientEmail).build())
                .content(EmailContent.builder()
                    .simple(Message.builder()
                        .subject(Content.builder().data(subject).charset("UTF-8").build())
                        .body(Body.builder().text(Content.builder().data(body).charset("UTF-8").build()).build())
                        .build())
                    .build())
                .build();
            sesClient.sendEmail(request);
            log.info("Successfully dispatched onboarding magic link email via SES to {}", recipientEmail);
        } catch (Exception e) {
            log.error("Failed to send direct magic link email via SES to {}: {}", recipientEmail, e.getMessage(), e);
        }
    }
}
