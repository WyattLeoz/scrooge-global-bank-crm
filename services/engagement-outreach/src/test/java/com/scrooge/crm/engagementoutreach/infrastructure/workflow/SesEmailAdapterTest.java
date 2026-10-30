package com.scrooge.crm.engagementoutreach.infrastructure.workflow;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.scrooge.crm.engagementoutreach.domain.workflow.EmailDeliveryPort.*;

import org.junit.jupiter.api.Test;

import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;
import software.amazon.awssdk.services.sesv2.model.SendEmailResponse;

import java.util.UUID;
import java.util.function.Consumer;

class SesEmailAdapterTest {
    @Test
    void acceptedIsNotDeliveredAndAmbiguousOutcomeIsNeverRetried() {
        var ses = mock(SesV2Client.class);
        var adapter = new SesEmailAdapter(ses);
        var message =
                new Message(
                        UUID.randomUUID(),
                        "client@example.test",
                        "bank@example.test",
                        "agent@example.test",
                        "Hello",
                        "Synthetic only");
        when(ses.sendEmail(org.mockito.ArgumentMatchers.<Consumer<SendEmailRequest.Builder>>any()))
                .thenReturn(SendEmailResponse.builder().messageId("ses-id").build());
        assertThat(adapter.send(message)).isEqualTo(new Receipt(Status.ACCEPTED, "ses-id"));
        when(ses.sendEmail(org.mockito.ArgumentMatchers.<Consumer<SendEmailRequest.Builder>>any()))
                .thenThrow(new IllegalStateException("connection lost"));
        assertThat(adapter.send(message).status()).isEqualTo(Status.UNKNOWN);
        verify(ses, times(2))
                .sendEmail(org.mockito.ArgumentMatchers.<Consumer<SendEmailRequest.Builder>>any());
        clearInvocations(ses);
        assertThat(
                        adapter.send(
                                        new Message(
                                                UUID.randomUUID(),
                                                null,
                                                null,
                                                null,
                                                "Hello",
                                                "body"))
                                .status())
                .isEqualTo(Status.FAILED);
        verifyNoInteractions(ses);
    }
}
