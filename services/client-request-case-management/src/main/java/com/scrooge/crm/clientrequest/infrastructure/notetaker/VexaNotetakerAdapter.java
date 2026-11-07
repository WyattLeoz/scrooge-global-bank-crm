package com.scrooge.crm.clientrequest.infrastructure.notetaker;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerException;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort;
import com.scrooge.crm.clientrequest.infrastructure.config.HttpClientConfig;
import com.scrooge.crm.clientrequest.infrastructure.config.NotetakerProperties;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * A self-hosted <a href="https://github.com/Vexa-ai/vexa">Vexa</a> (Apache-2.0) inside the VPC, with the CRM's own Vexa
 * key. Bots are addressed by Vexa's meeting id: a recurring Meet event keeps one meeting code, and Vexa resolves a code to
 * its newest meeting. Recording is always off, so no audio is kept; Vexa sends the audio to speech to text in AWS
 * Singapore. Nothing said is logged. With {@code provider: off} it is present but disabled.
 */
@Component
class VexaNotetakerAdapter implements NotetakerPort {

    private static final Logger log = LoggerFactory.getLogger(VexaNotetakerAdapter.class);

    private final NotetakerProperties properties;
    private final RestClient http;

    VexaNotetakerAdapter(@Qualifier(HttpClientConfig.OUTBOUND) RestClient http, NotetakerProperties properties) {
        this.properties = properties;
        this.http = properties.usesVexa()
            ? http.mutate().baseUrl(properties.baseUrl()).defaultHeader("X-API-Key", properties.apiKey()).build()
            : null;
    }

    @Override
    public boolean isEnabled() {
        return http != null;
    }

    @Override
    public String send(String meetUrl) {
        Map<String, Object> body = Map.of(
            "meeting_url", meetUrl,
            "bot_name", properties.botName(),
            "language", properties.language(),
            "recording_enabled", false,
            "transcribe_enabled", true,
            "automatic_leave", Map.of(
                "max_wait_for_admission", properties.lobbyWait().toMillis(),
                "max_time_left_alone", properties.aloneWait().toMillis()));
        try {
            Meeting meeting = enabled().post().uri("/bots").body(body).retrieve().body(Meeting.class);
            if (meeting == null || meeting.id() == null) {
                throw new NotetakerException.Unavailable(null);
            }
            return meeting.id().toString();
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 409) {
                throw new NotetakerException.Busy("A notetaker is already in this call.");
            }
            if (status == 429 || status == 403) {
                throw new NotetakerException.Busy("Every notetaker is in a call right now. Try again later.");
            }
            throw new NotetakerException.Unavailable(e);
        } catch (RestClientException e) {
            throw new NotetakerException.Unavailable(e);
        }
    }

    @Override
    public BotStatus status(String botId) {
        Meeting meeting = meeting(botId);
        return meeting == null ? BotStatus.FAILED : statusOf(meeting.status());
    }

    static BotStatus statusOf(String vexa) {
        return switch (vexa == null ? "" : vexa) {
            case "requested", "joining" -> BotStatus.JOINING;
            // Stuck, as on a page it can't get past: someone in the call has to look, as for the lobby.
            case "awaiting_admission", "needs_human_help" -> BotStatus.WAITING;
            case "active" -> BotStatus.IN_CALL;
            case "stopping", "completed" -> BotStatus.ENDED;
            default -> BotStatus.FAILED;
        };
    }

    @Override
    public List<Line> transcript(String botId) {
        Transcript transcript;
        try {
            transcript = enabled().get().uri("/transcripts/by-id/{id}", botId).retrieve().body(Transcript.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                return List.of();
            }
            throw new NotetakerException.Unavailable(e);
        } catch (RestClientException e) {
            throw new NotetakerException.Unavailable(e);
        }
        if (transcript == null || transcript.segments() == null) {
            return List.of();
        }
        // Drafts still being settled are left out; once the bot has left every segment is settled.
        return transcript.segments().stream()
            .filter(s -> s.text() != null && !s.text().isBlank() && !Boolean.FALSE.equals(s.completed()))
            .map(s -> new Line(s.speaker(), s.start(), s.end(), s.text()))
            .sorted(Comparator.comparingDouble(Line::start))
            .toList();
    }

    @Override
    public void stop(String botId) {
        Meeting meeting = meeting(botId);
        if (meeting == null || meeting.platform() == null || meeting.nativeMeetingId() == null) {
            return;
        }
        try {
            enabled().delete().uri("/bots/{platform}/{code}", meeting.platform(), meeting.nativeMeetingId()).retrieve().toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() != 404 && e.getStatusCode().value() != 409) {
                throw new NotetakerException.Unavailable(e);
            }
        } catch (RestClientException e) {
            throw new NotetakerException.Unavailable(e);
        }
    }

    /**
     * Deletes the meeting, then reads its transcript back: the 48-hour promise rests on Vexa really removing it, so a
     * transcript still readable counts as not deleted, is logged for the alarm and is tried again by the sweep.
     */
    @Override
    public boolean purge(String botId) {
        try {
            enabled().delete().uri("/meetings/{id}", botId).retrieve().toBodilessEntity();
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 409) {
                return false;
            }
            if (status != 404) {
                throw new NotetakerException.Unavailable(e);
            }
        } catch (RestClientException e) {
            throw new NotetakerException.Unavailable(e);
        }
        if (stillReadable(botId)) {
            log.warn("Notetaker transcript still readable after delete; the sweep tries again");
            return false;
        }
        return true;
    }

    /** Whether Vexa still returns any segment for the bot, drafts included. */
    private boolean stillReadable(String botId) {
        Transcript transcript;
        try {
            transcript = enabled().get().uri("/transcripts/by-id/{id}", botId).retrieve().body(Transcript.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                return false;
            }
            throw new NotetakerException.Unavailable(e);
        } catch (RestClientException e) {
            throw new NotetakerException.Unavailable(e);
        }
        return transcript != null && transcript.segments() != null && !transcript.segments().isEmpty();
    }

    /** Vexa's meeting, or null when it has none by that id. */
    private Meeting meeting(String botId) {
        try {
            return enabled().get().uri("/meetings/{id}", botId).retrieve().body(Meeting.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                return null;
            }
            throw new NotetakerException.Unavailable(e);
        } catch (RestClientException e) {
            throw new NotetakerException.Unavailable(e);
        }
    }

    private RestClient enabled() {
        if (http == null) {
            throw new NotetakerException.Off();
        }
        return http;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Meeting(Long id, String platform, @JsonProperty("native_meeting_id") String nativeMeetingId, String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Transcript(List<Segment> segments) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Segment(double start, double end, String text, String speaker, Boolean completed) {
    }
}
