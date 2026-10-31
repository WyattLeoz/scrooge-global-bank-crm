package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.api.dto.ReadClientMemoryRequest;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryService;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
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

    public ClientMemoryController(ClientMemoryService memory) {
        this.memory = memory;
    }

    @PostMapping("/readings")
    ClientMemoryService.Reading read(@Valid @RequestBody ReadClientMemoryRequest request, Authentication caller) {
        return memory.read(caller.getName(), request.clientId().strip(), request.source(), request.text(), request.agentSpeaker(),
            request.meetingDate());
    }
}
