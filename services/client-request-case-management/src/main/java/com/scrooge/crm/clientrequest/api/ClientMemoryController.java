package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.api.dto.MeetingDebriefRequest;
import com.scrooge.crm.clientrequest.api.dto.ReadClientMemoryRequest;
import com.scrooge.crm.clientrequest.api.dto.SendNotetakerRequest;
import com.scrooge.crm.clientrequest.api.dto.StartSpeechRequest;
import com.scrooge.crm.clientrequest.domain.memory.ClientAgendaService;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryService;
import com.scrooge.crm.clientrequest.domain.memory.SpeechToTextPort;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerService;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerView;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Client memory: an agent's transcript or typed notes about one of their clients, read for moments and promises to come
 * back to. Nothing is stored; the agent keeps what they choose as client notes in Client Management. Under the mailbox
 * path, with meeting sources, because the edge sends only {@code /cases} and {@code /mailbox} to this service.
 */
@RestController
@RequestMapping("/api/v1/mailbox/client-memory")
public class ClientMemoryController {

    private final ClientMemoryService memory;
    private final ClientAgendaService agenda;
    private final NotetakerService notetakers;

    public ClientMemoryController(ClientMemoryService memory, ClientAgendaService agenda, NotetakerService notetakers) {
        this.memory = memory;
        this.agenda = agenda;
        this.notetakers = notetakers;
    }

    /** Whether reading and speaking are switched on here, so the app offers only what works. */
    @GetMapping
    ClientMemoryService.Options options() {
        return memory.options();
    }

    /**
     * The agent's meetings with their own clients from their own calendar: the next 7 days, for a brief before each, and
     * the last 48 hours, for a prompt to debrief each. Each shows the notetaker sent to it, as the notetaker says now.
     */
    @GetMapping("/meetings")
    ClientAgendaService.Agenda meetings(Authentication caller) {
        notetakers.refresh(caller.getName());
        return agenda.agenda(caller.getName());
    }

    /**
     * The agent debriefed a meeting with a client or had nothing to add, so it is not asked about again, and any
     * notetaker transcript of it is deleted.
     */
    @PostMapping("/meetings/debriefs")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void debriefed(@Valid @RequestBody MeetingDebriefRequest request, Authentication caller) {
        agenda.record(caller.getName(), request.eventId(), request.clientId().strip(), request.outcome());
        notetakers.release(caller.getName(), request.eventId());
    }

    /** Sends the AI notetaker into an upcoming Google Meet call with one of the agent's clients, who agreed to it. */
    @PostMapping("/notetakers")
    @ResponseStatus(HttpStatus.CREATED)
    NotetakerView sendNotetaker(@Valid @RequestBody SendNotetakerRequest request, Authentication caller) {
        return notetakers.send(caller.getName(), request.eventId(), request.clientId().strip(), request.clientAgreed());
    }

    /** Takes the notetaker out of the call, as when the client changed their mind; its transcript is not offered. */
    @DeleteMapping("/notetakers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void stopNotetaker(@PathVariable UUID id, Authentication caller) {
        notetakers.stop(caller.getName(), id);
    }

    /** What the notetaker heard, once its meeting has ended, to read into client memory with {@code /readings}. */
    @GetMapping("/notetakers/{id}/transcript")
    NotetakerService.Transcript notetakerTranscript(@PathVariable UUID id, Authentication caller) {
        return notetakers.transcript(caller.getName(), id);
    }

    /** A short-lived address the browser opens to stream the agent's spoken notes to speech to text; no audio comes here. */
    @PostMapping("/speech-sessions")
    @ResponseStatus(HttpStatus.CREATED)
    SpeechToTextPort.LiveSession listen(@Valid @RequestBody StartSpeechRequest request, Authentication caller) {
        return memory.listen(caller.getName(), request.clientId().strip());
    }

    @PostMapping("/readings")
    ClientMemoryService.Reading read(@Valid @RequestBody ReadClientMemoryRequest request, Authentication caller) {
        return memory.read(caller.getName(), request.clientId().strip(), request.source(), request.text(), request.agentSpeaker(),
            request.meetingDate());
    }
}
