package com.scrooge.crm.clientrequest.infrastructure.meetings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.Account;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.Transcript;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.TranscriptSummary;
import com.scrooge.crm.clientrequest.infrastructure.config.MeetingsProperties;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class FirefliesTranscriptAdapterTest {

    static final Instant FROM = Instant.parse("2026-09-01T00:00:00Z");
    static final Instant TO = Instant.parse("2026-10-15T00:00:00Z");

    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final FirefliesTranscriptAdapter adapter = new FirefliesTranscriptAdapter(builder.build(), new MeetingsProperties(null, "https://ff.test", null));

    private void answer(String json) {
        server.expect(requestTo("https://ff.test/graphql")).andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer key-1"))
            .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    @Test
    void theAccountIsReadWithTheAgentOwnKey() {
        answer("{\"data\":{\"user\":{\"email\":\"agent@example.com\",\"name\":\"Ryan Lim\"}}}");

        assertThat(adapter.account("key-1")).isEqualTo(new Account("agent@example.com", "Ryan Lim"));
    }

    @Test
    void theListQueryDeclaresTheEmailAsANonNullString() {
        // Fireflies' participants argument is [String!], so a nullable variable fails validation with a 400.
        assertThat(FirefliesTranscriptAdapter.LIST).contains("$email: String!");
    }

    @Test
    void theDateRangeIsSentToTheMillisecond() {
        server.expect(requestTo("https://ff.test/graphql"))
            .andExpect(jsonPath("$.variables.from").value("2026-09-01T00:00:00.000Z"))
            .andExpect(jsonPath("$.variables.to").value("2026-10-15T08:30:15.123Z"))
            .andRespond(withSuccess("{\"data\":{\"transcripts\":[]}}", MediaType.APPLICATION_JSON));

        adapter.transcripts("key-1", "jane.tan@example.com", FROM, Instant.parse("2026-10-15T08:30:15.123456Z"));

        server.verify();
    }

    @Test
    void meetingsAreListedNewestFirstWithMinutesTurnedIntoSeconds() {
        server.expect(requestTo("https://ff.test/graphql")).andExpect(jsonPath("$.variables.email").value("jane.tan@example.com"))
            .andRespond(withSuccess("""
                {"data":{"transcripts":[
                  {"id":"old","title":"Card call","date":1759456800000,"duration":10.5,"transcript_url":"https://app.fireflies.ai/view/old","cal_id":"evt-1","participants":["jane.tan@example.com"]},
                  {"id":"new","title":"Follow-up","date":1759802400000,"duration":5,"calendar_id":"evt-2"}
                ]}}""", MediaType.APPLICATION_JSON));

        List<TranscriptSummary> found = adapter.transcripts("key-1", "jane.tan@example.com", FROM, TO);

        assertThat(found).extracting(TranscriptSummary::id).containsExactly("new", "old");
        assertThat(found.get(1).durationSeconds()).isEqualTo(630);
        assertThat(found.get(1).calendarEventId()).isEqualTo("evt-1");
        assertThat(found.get(0).calendarEventId()).isEqualTo("evt-2");
        assertThat(found.get(1).startedAt()).isEqualTo(Instant.ofEpochMilli(1759456800000L));
    }

    @Test
    void aTranscriptCarriesItsSentencesWithTheirStartTimes() {
        answer("""
            {"data":{"transcript":{"id":"t1","title":"Call","date":1759456800000,"duration":2,"organizer_email":"agent@example.com",
              "participants":["agent@example.com","jane.tan@example.com"],
              "sentences":[{"index":0,"speaker_name":"Ryan Lim","text":"How can I help?","start_time":1.2},
                           {"index":1,"speaker_name":"Jane Tan","text":"I was charged twice.","start_time":12.9}]}}}""");

        Transcript transcript = adapter.transcript("key-1", "t1");

        assertThat(transcript.organizerEmail()).isEqualTo("agent@example.com");
        assertThat(transcript.participants()).contains("jane.tan@example.com");
        assertThat(transcript.sentences()).extracting(s -> s.speaker() + "@" + s.startSeconds())
            .containsExactly("Ryan Lim@1", "Jane Tan@12");
    }

    @Test
    void aGraphqlAuthErrorMeansTheKeyIsRejected() {
        answer("{\"errors\":[{\"message\":\"Invalid token\",\"code\":\"auth_failed\"}]}");

        assertThatThrownBy(() -> adapter.account("key-1")).isInstanceOf(MeetingSourceException.Rejected.class)
            .hasMessageNotContaining("key-1");
    }

    @Test
    void aGraphqlRateLimitIsUnavailableWithAPlainMessage() {
        answer("{\"errors\":[{\"message\":\"Too many requests\",\"code\":\"too_many_requests\"}]}");

        assertThatThrownBy(() -> adapter.account("key-1")).isInstanceOf(MeetingSourceException.Unavailable.class)
            .hasMessageContaining("limiting requests");
    }

    @Test
    void anHttp429IsUnavailable() {
        server.expect(requestTo("https://ff.test/graphql")).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        assertThatThrownBy(() -> adapter.account("key-1")).isInstanceOf(MeetingSourceException.Unavailable.class);
    }

    @Test
    void anHttp401WithAnErrorBodyIsRejected() {
        server.expect(requestTo("https://ff.test/graphql")).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
            .contentType(MediaType.APPLICATION_JSON).body("{\"errors\":[{\"message\":\"unauthorized\"}]}"));

        assertThatThrownBy(() -> adapter.account("key-1")).isInstanceOf(MeetingSourceException.Rejected.class);
    }

    @Test
    void anUnreachableFirefliesIsUnavailable() {
        server.expect(requestTo("https://ff.test/graphql")).andRespond(request -> {
            throw new java.io.IOException("connection reset");
        });

        assertThatThrownBy(() -> adapter.account("key-1")).isInstanceOf(MeetingSourceException.Unavailable.class);
    }
}