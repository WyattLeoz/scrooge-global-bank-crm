package com.scrooge.crm.clientrequest.domain.context;

import java.util.List;
import java.util.UUID;

/** A fact found by rules, not a model, so it is always exactly what the records show. */
public record Observation(Kind kind, String summary, List<UUID> transactionIds) {

    public enum Kind { AMOUNT_MENTIONED, POSSIBLE_DUPLICATE, FAILED_THEN_CHARGED, LONG_PENDING }

    public Observation {
        transactionIds = List.copyOf(transactionIds);
    }
}
