package com.scrooge.crm.usermanagement.infrastructure.ses;

import com.scrooge.crm.usermanagement.domain.notification.NotificationPort;
import com.scrooge.crm.usermanagement.domain.notification.NotificationResult;
import com.scrooge.crm.usermanagement.infrastructure.config.NotificationProperties;
import java.time.Instant;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.Body;
import software.amazon.awssdk.services.sesv2.model.Content;
import software.amazon.awssdk.services.sesv2.model.Destination;
import software.amazon.awssdk.services.sesv2.model.EmailContent;
import software.amazon.awssdk.services.sesv2.model.Message;
import software.amazon.awssdk.services.sesv2.model.MessageRejectedException;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

/** SES v2 delivery; messages are assembled only at send time and never enter the outbox. */
@Component
public class SesNotificationAdapter implements NotificationPort {
    private final SesV2Client ses;
    private final String sender;

    public SesNotificationAdapter(SesV2Client ses, NotificationProperties properties) {
        this.ses = ses;
        this.sender = properties.senderAddress();
    }

    @Override
    public NotificationResult sendEmailChangeCode(String address, String code, Instant expiresAt) {
        return send(address, "Confirm your CRM email change", "Your verification code is " + code + ". Sign in to Scrooge CRM with your current account, then open My profile and choose Confirm new email. Enter this code there before it expires.", "EMAIL_CHANGE_CODE");
    }

    @Override
    public NotificationResult sendEmailChangedNotice(String address, Instant changedAt) {
        return send(address, "Your CRM email changed", "Your CRM login email was changed.", "EMAIL_CHANGED_NOTICE");
    }

    private NotificationResult send(String address, String subject, String text, String type) {
        try {
            ses.sendEmail(SendEmailRequest.builder().fromEmailAddress(sender)
                    .destination(Destination.builder().toAddresses(address).build())
                    .content(EmailContent.builder().simple(Message.builder()
                            .subject(Content.builder().data(subject).build())
                            .body(Body.builder().text(Content.builder().data(text).build()).build()).build()).build()).build());
            return NotificationResult.delivered();
        } catch (MessageRejectedException rejected) {
            return NotificationResult.rejected("SES_MESSAGE_REJECTED");
        } catch (SdkException failure) {
            return NotificationResult.transientFailure("SES_" + type + "_UNAVAILABLE");
        }
    }
}
