package com.scrooge.crm.clientmanagement.infrastructure.ses;

import com.scrooge.crm.clientmanagement.domain.notification.EmailDeliveryException;
import com.scrooge.crm.clientmanagement.domain.notification.EmailDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.infrastructure.config.SesProperties;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.Body;
import software.amazon.awssdk.services.sesv2.model.Content;
import software.amazon.awssdk.services.sesv2.model.Destination;
import software.amazon.awssdk.services.sesv2.model.EmailContent;
import software.amazon.awssdk.services.sesv2.model.Message;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

@Component
public class SesEmailDeliveryAdapter implements EmailDeliveryPort {

    private static final Logger log = LoggerFactory.getLogger(SesEmailDeliveryAdapter.class);

    private final SesV2Client sesClient;
    private final SesProperties properties;

    public SesEmailDeliveryAdapter(SesV2Client sesClient, SesProperties properties) {
        this.sesClient = sesClient;
        this.properties = properties;
    }

    @Override
    public void sendNotification(String recipientEmail, EmailEventType eventType, UUID eventId, String correlationId) {
        String subject = buildSubject(eventType);
        String bodyText = buildBodyText(eventType);

        SendEmailRequest request = SendEmailRequest.builder()
            .fromEmailAddress(properties.fromAddress())
            .destination(Destination.builder().toAddresses(recipientEmail).build())
            .content(EmailContent.builder()
                .simple(Message.builder()
                    .subject(Content.builder().data(subject).charset("UTF-8").build())
                    .body(Body.builder()
                        .text(Content.builder().data(bodyText).charset("UTF-8").build())
                        .build())
                    .build())
                .build())
            .build();

        try {
            sesClient.sendEmail(request);
            log.debug("Dispatched notification email for event {} to recipient", eventId);
        } catch (SdkException e) {
            log.error("Failed to send notification email via SES for event {}: {}", eventId, e.getMessage());
            throw new EmailDeliveryException("Failed to send email via SES: " + e.getMessage(), e);
        }
    }

    private String buildSubject(EmailEventType eventType) {
        return switch (eventType) {
            case CLIENT_CREATED -> "Scrooge CRM — Client Profile Created";
            case VERIFICATION_CHANGED -> "Scrooge CRM — Onboarding Verification Status Updated";
            case PROFILE_UPDATED -> "Scrooge CRM — Profile Information Updated";
            case CLIENT_DELETED -> "Scrooge CRM — Profile Deactivated";
            case ACCOUNT_CREATED -> "Scrooge CRM — Bank Account Opened";
            case ACCOUNT_DELETED -> "Scrooge CRM — Bank Account Closed";
            case ONBOARDING_MAGIC_LINK -> "Scrooge CRM — Complete Your Identity Verification";
        };
    }

    private String buildBodyText(EmailEventType eventType) {
        return switch (eventType) {
            case CLIENT_CREATED -> """
                Dear Client,

                Your profile has been successfully created in Scrooge CRM.

                Please contact your designated agent about the onboarding identity check. This course-project demonstration uses synthetic identification evidence only; do not email or upload a real identity document.

                For your privacy and security, this notification does not contain personal or account details. If you have any questions or notice any errors, please contact your designated agent directly.

                Sincerely,
                Scrooge CRM Support
                """;
            case VERIFICATION_CHANGED -> """
                Dear Client,

                Your onboarding verification status has been updated in Scrooge CRM.

                For your privacy and security, this notification does not contain personal or account details. If you have questions regarding your onboarding status, please contact your designated agent directly.

                Sincerely,
                Scrooge CRM Support
                """;
            case PROFILE_UPDATED -> """
                Dear Client,

                Your client profile contact or address details have been updated in Scrooge CRM.

                For your privacy and security, this notification does not display personal details or snapshot values. If you did not request this update or if any information is incorrect, please contact your designated agent immediately outside this application.

                Sincerely,
                Scrooge CRM Support
                """;
            case CLIENT_DELETED -> """
                Dear Client,

                Your client profile has been deactivated and marked closed in Scrooge CRM.

                If you have questions regarding your account status or profile closure, please contact your designated agent directly.

                Sincerely,
                Scrooge CRM Support
                """;
            case ACCOUNT_CREATED -> """
                Dear Client,

                An account has been opened and recorded against your client profile in Scrooge CRM.

                For your privacy and security, this notification does not contain account identifiers, amounts, or other account details. If you did not expect this change, please contact your designated agent directly.

                Sincerely,
                Scrooge CRM Support
                """;
            case ACCOUNT_DELETED -> """
                Dear Client,

                An account has been closed and marked deleted against your client profile in Scrooge CRM.

                For your privacy and security, this notification does not contain account identifiers, amounts, or other account details. If you did not expect this change, please contact your designated agent directly.

                Sincerely,
                Scrooge CRM Support
                """;
            case ONBOARDING_MAGIC_LINK -> """
                Dear Client,

                Please complete your identity and proof of address document verification using the onboarding link provided by your agent.

                For your security, this verification link is valid for 48 hours. If you did not request this link or have questions, please contact your designated agent directly.

                Sincerely,
                Scrooge CRM Support
                """;
        };
    }
}
