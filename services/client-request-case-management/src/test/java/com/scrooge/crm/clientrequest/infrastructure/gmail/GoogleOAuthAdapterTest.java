package com.scrooge.crm.clientrequest.infrastructure.gmail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientrequest.domain.mailbox.MailboxAuthorizationPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.infrastructure.config.GmailProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Calendar is asked for beside Gmail but is optional: only the two Gmail permissions are required to connect. */
class GoogleOAuthAdapterTest {

    static final String READ = "https://www.googleapis.com/auth/gmail.readonly";
    static final String SEND = "https://www.googleapis.com/auth/gmail.send";
    static final String CALENDAR = "https://www.googleapis.com/auth/calendar.events.readonly";

    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final GoogleOAuthAdapter adapter = new GoogleOAuthAdapter(builder.build(),
        new GmailProperties("https://app.test", "https://app.test", "", "k1", "client-id", "client-secret",
            null, "https://oauth.test/token", null, "https://gmail.test"),
        Clock.fixed(Instant.parse("2026-10-01T00:00:00Z"), ZoneOffset.UTC));

    private void googleGrants(String scope) {
        server.expect(requestTo("https://oauth.test/token")).andRespond(withSuccess(
            "{\"access_token\":\"at\",\"refresh_token\":\"rt\",\"expires_in\":3600,\"scope\":\"" + scope + "\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://gmail.test/gmail/v1/users/me/profile"))
            .andRespond(withSuccess("{\"emailAddress\":\"agent@example.com\"}", MediaType.APPLICATION_JSON));
    }

    @Test
    void theConsentScreenAsksForCalendarBesideGmail() {
        String url = adapter.authorizationUrl("state", "challenge").toString();

        assertThat(url).contains("gmail.readonly").contains("gmail.send").contains("calendar.events.readonly");
    }

    @Test
    void aGmailOnlyGrantStillConnects() {
        googleGrants(READ + " " + SEND);

        MailboxAuthorizationPort.Grant grant = adapter.exchangeCode("code", "verifier");

        assertThat(grant.grantedScopes()).containsExactlyInAnyOrder(READ, SEND);
        assertThat(grant.emailAddress()).isEqualTo("agent@example.com");
    }

    @Test
    void aGrantWithCalendarRecordsIt() {
        googleGrants(READ + " " + SEND + " " + CALENDAR);

        assertThat(adapter.exchangeCode("code", "verifier").grantedScopes()).contains(CALENDAR);
    }

    @Test
    void aMissingGmailPermissionIsStillRefused() {
        googleGrants(READ + " " + CALENDAR);

        assertThatThrownBy(() -> adapter.exchangeCode("code", "verifier")).isInstanceOf(MailboxException.PermissionMissing.class);
    }
}