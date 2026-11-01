package com.scrooge.crm.clientrequest.domain.handover;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Each client's agent now, as Client Management tells the caller. A client the caller cannot see is left out. */
public interface ClientOwnersPort {

    Map<String, UUID> owners(Collection<String> clientIds);

    /** Client Management could not be read, so no owner is known. */
    final class Unavailable extends RuntimeException {

        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
