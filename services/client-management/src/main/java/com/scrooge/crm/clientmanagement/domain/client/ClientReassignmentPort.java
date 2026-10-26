package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.security.Actor;

public interface ClientReassignmentPort {
    int transfer(Actor actor, ClientReassignment command, String requestKey, String correlationId);
    java.util.List<String> owners(Actor actor, String correlationId);
}
