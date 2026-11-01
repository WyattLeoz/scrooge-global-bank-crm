package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.api.dto.MeetingDebriefRequest;
import com.scrooge.crm.clientrequest.api.dto.ReadClientMemoryRequest;
import com.scrooge.crm.clientrequest.api.dto.StartSpeechRequest;
import com.scrooge.crm.clientrequest.domain.memory.ClientAgendaService;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryService;
import com.scrooge.crm.clientrequest.domain.memory.SpeechToTextPort;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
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

    public ClientMemoryController(ClientMemoryService memory, ClientAgendaService agenda) {
        this.memory = memory;
        this.agenda = agenda;
    }

    /** Whether reading and speaking are switched on here, so the app offers only what works. */
    @GetMapping
    ClientMemoryService.Options options() {
        return memory.options();
    }

    /**
     * The agent's meetings with their own clients from their own calendar: the next 7 days, for a brief before each, and
     * the last 48 hours, for a prompt to debrief each.
     */
    @GetMapping("/meetings")
    ClientAgendaService.Agenda meetings(Authentication caller) {
        return agenda.agenda(caller.getName());
    }

    /** The agent debriefed a meeting with a client or had nothing to add, so it is not asked about again. */
    @PostMapping("/meetings/debriefs")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void debriefed(@Valid @RequestBody MeetingDebriefRequest request, Authentication caller) {
        agenda.record(caller.getName(), request.eventId(), request.clientId().strip(), request.outcome());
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
