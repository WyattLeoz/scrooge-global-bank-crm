package com.scrooge.crm.clientrequest.domain;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A client the agent may act for, as Client Management describes them. {@code email} is lower-cased. */
public record ClientContact(String clientId, String name, String email) {

    /**
     * Index by email. An address shared by two clients is left out: a case or a meeting cannot say which of them it is.
     */
    public static Map<String, ClientContact> byEmail(List<ClientContact> clients) {
        Map<String, ClientContact> byEmail = new HashMap<>();
        Map<String, Boolean> ambiguous = new HashMap<>();
        for (ClientContact client : clients) {
            if (client.email() == null || client.email().isBlank()) {
                continue;
            }
            String email = client.email().strip().toLowerCase(Locale.ROOT);
            if (byEmail.putIfAbsent(email, client) != null) {
                ambiguous.put(email, true);
            }
        }
        ambiguous.keySet().forEach(byEmail::remove);
        return byEmail;
    }
}
