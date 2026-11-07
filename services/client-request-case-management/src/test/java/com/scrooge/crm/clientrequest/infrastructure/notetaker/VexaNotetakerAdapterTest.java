package com.scrooge.crm.clientrequest.infrastructure.notetaker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerException;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort.BotStatus;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort.Line;
import com.scrooge.crm.clientrequest.infrastructure.config.NotetakerProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class VexaNotetakerAdapterTest {

    static final NotetakerProperties VEXA = new NotetakerProperties("vexa", "http://vexa.internal:8056/", "vexa-key", null, null,
        Duration.ofMinutes(10), null, null);

    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final VexaNotetakerAdapter adapter = new VexaNotetakerAdapter(builder.build(), VEXA);

    @Test
    void sendsABotWithRecordingOffAndItsOwnKey() {
        server.expect(requestTo("http://vexa.internal:8056/bots"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("X-API-Key", "vexa-key"))
            .andExpect(content().json("""
                {"meeting_url":"https://meet.google.com/abc-defg-hij","bot_name":"Scrooge notetaker","language":"en",
                 "recording_enabled":false,"transcribe_enabled":true,
                 "automatic_leave":{"max_wait_for_admission":600000,"max_time_left_alone":120000}}""", true))
            .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                .body("{\"id\":42,\"platform\":\"google_meet\",\"native_meeting_id\":\"abc-defg-hij\",\"status\":\"requested\"}"));

        assertThat(adapter.send("https://meet.google.com/abc-defg-hij")).isEqualTo("42");
        server.verify();
    }

    @Test
    void aBotAlreadyInTheCallOrNoBotFreeIsBusyAndAnythingElseUnavailable() {
        server.expect(requestTo("http://vexa.internal:8056/bots")).andRespond(withStatus(HttpStatus.CONFLICT));
        server.expect(requestTo("http://vexa.internal:8056/bots")).andRespond(withStatus(HttpStatus.FORBIDDEN));
        server.expect(requestTo("http://vexa.internal:8056/bots")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> adapter.send("https://meet.google.com/abc-defg-hij"))
            .isInstanceOf(NotetakerException.Busy.class).hasMessageContaining("already in this call");
        assertThatThrownBy(() -> adapter.send("https://meet.google.com/abc-defg-hij"))
            .isInstanceOf(NotetakerException.Busy.class).hasMessageContaining("Every notetaker");
        assertThatThrownBy(() -> adapter.send("https://meet.google.com/abc-defg-hij"))
            .isInstanceOf(NotetakerException.Unavailable.class);
    }

    @Test
    void vexasMeetingStatusesAreTheBotsStatus() {
        assertThat(VexaNotetakerAdapter.statusOf("requested")).isEqualTo(BotStatus.JOINING);
        assertThat(VexaNotetakerAdapter.statusOf("joining")).isEqualTo(BotStatus.JOINING);
        assertThat(VexaNotetakerAdapter.statusOf("awaiting_admission")).isEqualTo(BotStatus.WAITING);
        assertThat(VexaNotetakerAdapter.statusOf("needs_human_help")).isEqualTo(BotStatus.WAITING);
        assertThat(VexaNotetakerAdapter.statusOf("active")).isEqualTo(BotStatus.IN_CALL);
        assertThat(VexaNotetakerAdapter.statusOf("stopping")).isEqualTo(BotStatus.ENDED);
        assertThat(VexaNotetakerAdapter.statusOf("completed")).isEqualTo(BotStatus.ENDED);
        assertThat(VexaNotetakerAdapter.statusOf("failed")).isEqualTo(BotStatus.FAILED);
        assertThat(VexaNotetakerAdapter.statusOf(null)).isEqualTo(BotStatus.FAILED);

        server.expect(requestTo("http://vexa.internal:8056/meetings/42"))
            .andRespond(withSuccess("{\"id\":42,\"status\":\"active\",\"data\":{}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://vexa.internal:8056/meetings/43")).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThat(adapter.status("42")).isEqualTo(BotStatus.IN_CALL);
        assertThat(adapter.status("43")).isEqualTo(BotStatus.FAILED);
    }

    @Test
    void theTranscriptIsTheSettledSegmentsEarliestFirst() {
        server.expect(requestTo("http://vexa.internal:8056/transcripts/by-id/42")).andRespond(withSuccess("""
            {"id":42,"segments":[
              {"start":5.0,"end":7.0,"text":"My son starts NS in January.","speaker":"Amelia Tan","completed":true},
              {"start":1.0,"end":2.0,"text":"Thanks for making time.","speaker":"Wei Ming","language":"en"},
              {"start":8.0,"end":9.0,"text":"And the","speaker":"Amelia Tan","completed":false},
              {"start":3.0,"end":4.0,"text":"  ","speaker":"Wei Ming","completed":true}
            ]}""", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://vexa.internal:8056/transcripts/by-id/43")).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(adapter.transcript("42")).containsExactly(
            new Line("Wei Ming", 1.0, 2.0, "Thanks for making time."),
            new Line("Amelia Tan", 5.0, 7.0, "My son starts NS in January."));
        assertThat(adapter.transcript("43")).isEmpty();
    }

    @Test
    void stoppingFindsTheCallByTheBotsMeetingNotItsCode() {
        server.expect(requestTo("http://vexa.internal:8056/meetings/42")).andRespond(withSuccess(
            "{\"id\":42,\"platform\":\"google_meet\",\"native_meeting_id\":\"abc-defg-hij\",\"status\":\"active\"}",
            MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://vexa.internal:8056/bots/google_meet/abc-defg-hij"))
            .andExpect(method(HttpMethod.DELETE)).andRespond(withStatus(HttpStatus.ACCEPTED));
        server.expect(requestTo("http://vexa.internal:8056/meetings/43")).andRespond(withStatus(HttpStatus.NOT_FOUND));

        adapter.stop("42");
        adapter.stop("43");
        server.verify();
    }

    @Test
    void deletingATranscriptWaitsForTheBotToLeave() {
        server.expect(requestTo("http://vexa.internal:8056/meetings/42")).andExpect(method(HttpMethod.DELETE))
            .andRespond(withStatus(HttpStatus.NO_CONTENT));
        server.expect(requestTo("http://vexa.internal:8056/transcripts/by-id/42")).andExpect(method(HttpMethod.GET))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo("http://vexa.internal:8056/meetings/43")).andExpect(method(HttpMethod.DELETE))
            .andRespond(withStatus(HttpStatus.CONFLICT));
        server.expect(requestTo("http://vexa.internal:8056/meetings/44")).andExpect(method(HttpMethod.DELETE))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo("http://vexa.internal:8056/transcripts/by-id/44"))
            .andRespond(withSuccess("{\"segments\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://vexa.internal:8056/meetings/45")).andExpect(method(HttpMethod.DELETE))
            .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(adapter.purge("42")).isTrue();
        assertThat(adapter.purge("43")).isFalse();
        assertThat(adapter.purge("44")).isTrue();
        assertThatThrownBy(() -> adapter.purge("45")).isInstanceOf(NotetakerException.Unavailable.class);
        server.verify();
    }

    @Test
    void aTranscriptStillReadableAfterDeleteIsNotDeleted() {
        server.expect(requestTo("http://vexa.internal:8056/meetings/42")).andExpect(method(HttpMethod.DELETE))
            .andRespond(withStatus(HttpStatus.NO_CONTENT));
        server.expect(requestTo("http://vexa.internal:8056/transcripts/by-id/42"))
            .andRespond(withSuccess("""
                {"segments":[{"start":0.0,"end":1.5,"text":"draft","speaker":"A","completed":false}]}""",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://vexa.internal:8056/meetings/43")).andExpect(method(HttpMethod.DELETE))
            .andRespond(withStatus(HttpStatus.NO_CONTENT));
        server.expect(requestTo("http://vexa.internal:8056/transcripts/by-id/43"))
            .andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThat(adapter.purge("42")).isFalse();
        assertThatThrownBy(() -> adapter.purge("43")).isInstanceOf(NotetakerException.Unavailable.class);
        server.verify();
    }

    @Test
    void switchedOffItIsDisabledAndCallsNothing() {
        VexaNotetakerAdapter off = new VexaNotetakerAdapter(builder.build(), new NotetakerProperties(null, null, null, null, null, null,
            null, null));

        assertThat(off.isEnabled()).isFalse();
        assertThatThrownBy(() -> off.send("https://meet.google.com/abc-defg-hij")).isInstanceOf(NotetakerException.Off.class);
        server.verify();
    }
}
