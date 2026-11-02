package com.scrooge.crm.clientmanagement.infrastructure.onboarding;

import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingNotificationPort;
import com.scrooge.crm.clientmanagement.infrastructure.config.OnboardingProperties;
import com.scrooge.crm.clientmanagement.infrastructure.config.SesProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.Body;
import software.amazon.awssdk.services.sesv2.model.Content;
import software.amazon.awssdk.services.sesv2.model.Destination;
import software.amazon.awssdk.services.sesv2.model.EmailContent;
import software.amazon.awssdk.services.sesv2.model.Message;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

/**
 * Emails the client their upload link: the configured portal URL, which {@link OnboardingProperties}
 * has already checked is public HTTPS under the aws provider, plus the token. Neither the link, the
 * token nor the address is logged.
 */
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
        OnboardingProperties onboarding
    ) {
        this.sesClient = sesClient;
        this.sesProperties = sesProperties;
        this.portalUrl = onboarding.portalUrl();
    }

    @Override
    public void sendDirectMagicLinkEmail(String recipientEmail, String firstName, String lastName, String rawToken) {
        if (sesClient == null || sesProperties == null) {
            log.warn("SES client or properties not available; the onboarding link email was not sent");
            return;
        }
        try {
            String linkUrl = portalUrl + "?token=" + rawToken;
            String from = (sesProperties.fromAddress() != null && !sesProperties.fromAddress().isBlank())
                ? sesProperties.fromAddress()
                : "test.user@example.com";
            String subject = "Scrooge CRM — Your Onboarding Verification Link";
            String body = """
                Dear %s %s,

                Please verify your identity and proof of address documents by opening your secure onboarding portal:

                %s

                This link will expire in 48 hours.

                Sincerely,
                Scrooge CRM Support
                """.formatted(firstName, lastName, linkUrl);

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
            log.info("Sent the onboarding link email through SES");
        } catch (Exception e) {
            log.error("Failed to send the onboarding link email through SES: {}", e.getClass().getSimpleName());
        }
    }
}
