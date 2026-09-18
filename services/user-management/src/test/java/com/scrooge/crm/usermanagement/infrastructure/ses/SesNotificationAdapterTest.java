package com.scrooge.crm.usermanagement.infrastructure.ses;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.notification.NotificationResult;
import com.scrooge.crm.usermanagement.infrastructure.config.NotificationProperties;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

class SesNotificationAdapterTest {

    private final SesV2Client ses = mock(SesV2Client.class);
    private final SesNotificationAdapter adapter = new SesNotificationAdapter(ses,
            new NotificationProperties("sender@bank.com", "ap-southeast-1"));

    @Test
    void sendsTheCodeOnlyAtTheProviderBoundary() {
        assertThat(adapter.sendEmailChangeCode("new@bank.com", "12345678", Instant.parse("2026-09-15T12:30:00Z")))
                .isEqualTo(NotificationResult.delivered());

        ArgumentCaptor<SendEmailRequest> request = ArgumentCaptor.forClass(SendEmailRequest.class);
        verify(ses).sendEmail(request.capture());
        assertThat(request.getValue().fromEmailAddress()).isEqualTo("sender@bank.com");
        assertThat(request.getValue().destination().toAddresses()).containsExactly("new@bank.com");
        assertThat(request.getValue().content().simple().body().text().data()).contains("12345678");
    }

    @Test
    void providerOutagesReturnAFixedRetryCode() {
        when(ses.sendEmail(any(SendEmailRequest.class))).thenThrow(SdkClientException.builder().message("address leaked here").build());

        assertThat(adapter.sendEmailChangedNotice("old@bank.com", Instant.now()))
                .isEqualTo(NotificationResult.transientFailure("SES_EMAIL_CHANGED_NOTICE_UNAVAILABLE"));
    }
}
