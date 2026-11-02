package com.scrooge.crm.clientmanagement.infrastructure.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.scrooge.crm.clientmanagement.infrastructure.config.OnboardingProperties;
import com.scrooge.crm.clientmanagement.infrastructure.config.SesProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

class SesOnboardingNotificationAdapterTest {

    private static final String CLOUDFRONT = "https://d1234abcd.cloudfront.net/onboard/verify";

    @Test
    void theEmailedLinkStartsWithTheConfiguredPortalAddress() {
        SesV2Client ses = mock(SesV2Client.class);
        var adapter = new SesOnboardingNotificationAdapter(ses,
            new SesProperties("ap-southeast-1", null, "crm@example.com", 3, 50, 50),
            new OnboardingProperties("aws", null, null, null, null, null, CLOUDFRONT));

        adapter.sendDirectMagicLinkEmail("jane@example.com", "Jane", "Tan", "raw-token-123");

        ArgumentCaptor<SendEmailRequest> sent = ArgumentCaptor.forClass(SendEmailRequest.class);
        verify(ses).sendEmail(sent.capture());
        String body = sent.getValue().content().simple().body().text().data();
        assertThat(body).contains(CLOUDFRONT + "?token=raw-token-123");
        assertThat(body).doesNotContain("localhost");
        assertThat(sent.getValue().destination().toAddresses()).containsExactly("jane@example.com");
    }
}
