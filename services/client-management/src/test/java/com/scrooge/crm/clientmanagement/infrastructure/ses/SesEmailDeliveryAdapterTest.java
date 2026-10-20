package com.scrooge.crm.clientmanagement.infrastructure.ses;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.notification.EmailDeliveryException;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.infrastructure.config.SesProperties;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;
import software.amazon.awssdk.services.sesv2.model.SesV2Exception;

class SesEmailDeliveryAdapterTest {

    private final SesV2Client sesClient = mock(SesV2Client.class);
    private final SesProperties properties = new SesProperties(
        "ap-southeast-1",
        null,
        "no-reply@scrooge.example",
        3,
        1000,
        50
    );

    private SesEmailDeliveryAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new SesEmailDeliveryAdapter(sesClient, properties);
    }

    @ParameterizedTest
    @EnumSource(EmailEventType.class)
    void sendNotification_buildsValidRequestWithZeroPiiAndInstructsOfflineContact(EmailEventType eventType) {
        UUID eventId = UUID.randomUUID();
        String recipient = "client@example.com";

        adapter.sendNotification(recipient, eventType, eventId, "corr-test-1");

        ArgumentCaptor<SendEmailRequest> captor = ArgumentCaptor.forClass(SendEmailRequest.class);
        verify(sesClient).sendEmail(captor.capture());
        SendEmailRequest request = captor.getValue();

        assertThat(request.fromEmailAddress()).isEqualTo("no-reply@scrooge.example");
        assertThat(request.destination().toAddresses()).containsExactly("client@example.com");

        String subject = request.content().simple().subject().data();
        String body = request.content().simple().body().text().data();

        assertThat(subject).isNotBlank().startsWith("Scrooge CRM —");
        assertThat(body).isNotBlank();

        // Must instruct client to contact their agent offline
        assertThat(body).contains("contact your designated agent");

        // Zero sensitive PII in template body
        assertThat(body).doesNotContain("NRIC", "FIN", "passport", "password", "account number", "1234", "$");
    }

    @Test
    void sendNotification_sdkError_wrappedInEmailDeliveryException() {
        when(sesClient.sendEmail(any(SendEmailRequest.class)))
            .thenThrow(SesV2Exception.builder().message("Mailbox unavailable").build());

        assertThatThrownBy(() -> adapter.sendNotification(
            "client@example.com",
            EmailEventType.PROFILE_UPDATED,
            UUID.randomUUID(),
            "corr-err"
        )).isInstanceOf(EmailDeliveryException.class)
            .hasMessageContaining("Mailbox unavailable");
    }
}
