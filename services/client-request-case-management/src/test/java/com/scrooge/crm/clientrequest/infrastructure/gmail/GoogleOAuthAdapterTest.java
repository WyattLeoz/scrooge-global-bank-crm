package com.scrooge.crm.clientrequest.infrastructure.gmail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientrequest.domain.mailbox.MailboxAuthorizationPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxAuthorizationPort.Purpose;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.infrastructure.config.GmailProperties;
import com.scrooge.crm.clientrequest.infrastructure.config.MeetingsProperties;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Gmail and Google Calendar are separate consents: each asks only for its own permissions. */
class GoogleOAuthAdapterTest {

    static final String READ = "https://www.googleapis.com/auth/gmail.readonly";
    static final String SEND = "https://www.googleapis.com/auth/gmail.send";
    static final String CALENDAR = "https://www.googleapis.com/auth/calendar.events.readonly";

    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final GoogleOAuthAdapter adapter = new GoogleOAuthAdapter(builder.build(),
        new GmailProperties("https://app.test", "https://app.test", "", "k1", "client-id", "client-secret",
            null, "https://oauth.test/token", null, "https://gmail.test"),
        new MeetingsProperties("fireflies", null, "https://calendar.test"),
        Clock.fixed(Instant.parse("2026-10-01T00:00:00Z"), ZoneOffset.UTC));

    private void googleGrants(String scope) {
        server.expect(requestTo("https://oauth.test/token")).andRespond(withSuccess(
            "{\"access_token\":\"at\",\"refresh_token\":\"rt\",\"expires_in\":3600,\"scope\":\"" + scope + "\"}", MediaType.APPLICATION_JSON));
    }

    private void gmailProfileIs(String address) {
        server.expect(requestTo("https://gmail.test/gmail/v1/users/me/profile"))
            .andRespond(withSuccess("{\"emailAddress\":\"" + address + "\"}", MediaType.APPLICATION_JSON));
    }

    private static String decoded(String url) {
        return URLDecoder.decode(url, StandardCharsets.UTF_8);
    }

    @Test
    void theGmailConsentAsksOnlyForGmail() {
        String url = decoded(adapter.authorizationUrl("state", "challenge", Purpose.GMAIL).toString());

        assertThat(url).contains("gmail.readonly").contains("gmail.send").doesNotContain("calendar");
        assertThat(url).contains("redirect_uri=https://app.test/api/v1/mailbox/callback");
    }

    @Test
    void theCalendarConsentAsksOnlyForCalendarAndReturnsToItsOwnCallback() {
        String url = decoded(adapter.authorizationUrl("state", "challenge", Purpose.CALENDAR).toString());

        assertThat(url).contains("scope=" + CALENDAR + "&").doesNotContain("gmail");
        assertThat(url).contains("redirect_uri=https://app.test/api/v1/mailbox/meeting-sources/calendar/callback");
        assertThat(url).contains("code_challenge=challenge").contains("code_challenge_method=S256").contains("state=state");
    }

    @Test
    void aGmailOnlyGrantConnects() {
        googleGrants(READ + " " + SEND);
        gmailProfileIs("agent@example.com");

        MailboxAuthorizationPort.Grant grant = adapter.exchangeCode("code", "verifier", Purpose.GMAIL);

        assertThat(grant.grantedScopes()).containsExactlyInAnyOrder(READ, SEND);
        assertThat(grant.emailAddress()).isEqualTo("agent@example.com");
    }

    @Test
    void aMissingGmailPermissionIsRefused() {
        googleGrants(READ + " " + CALENDAR);

        assertThatThrownBy(() -> adapter.exchangeCode("code", "verifier", Purpose.GMAIL)).isInstanceOf(MailboxException.PermissionMissing.class);
    }

    @Test
    void aCalendarGrantNamesTheAccountFromItsPrimaryCalendar() {
        googleGrants(CALENDAR);
        server.expect(requestTo("https://calendar.test/calendar/v3/calendars/primary/events?maxResults=1"))
            .andRespond(withSuccess("{\"summary\":\"cal@example.com\",\"items\":[]}", MediaType.APPLICATION_JSON));

        MailboxAuthorizationPort.Grant grant = adapter.exchangeCode("code", "verifier", Purpose.CALENDAR);

        assertThat(grant.grantedScopes()).containsExactly(CALENDAR);
        assertThat(grant.emailAddress()).isEqualTo("cal@example.com");
    }

    @Test
    void aCalendarGrantStillConnectsWhenTheAccountCannotBeNamed() {
        googleGrants(CALENDAR);
        server.expect(requestTo("https://calendar.test/calendar/v3/calendars/primary/events?maxResults=1")).andRespond(withServerError());

        assertThat(adapter.exchangeCode("code", "verifier", Purpose.CALENDAR).emailAddress()).isNull();
    }

    @Test
    void aGmailGrantDoesNotCountAsACalendarGrant() {
        googleGrants(READ + " " + SEND);

        assertThatThrownBy(() -> adapter.exchangeCode("code", "verifier", Purpose.CALENDAR)).isInstanceOf(MailboxException.PermissionMissing.class);
    }

    @Test
    void eachHandshakeLandsOnItsOwnPage() {
        assertThat(adapter.landingUrl(true, Purpose.GMAIL)).hasToString("https://app.test/app/cases/inbox?gmail=connected");
        assertThat(adapter.landingUrl(false, Purpose.CALENDAR)).hasToString("https://app.test/app/cases/inbox?calendar=failed");
    }
}
