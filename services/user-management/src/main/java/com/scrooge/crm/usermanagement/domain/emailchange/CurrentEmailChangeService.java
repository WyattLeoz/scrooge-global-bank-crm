package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads the current request for the live Actor established by the current-state filter. */
@Service
public class CurrentEmailChangeService {
    private final EmailChangeRequestRepository requests;

    public CurrentEmailChangeService(EmailChangeRequestRepository requests) {
        this.requests = requests;
    }

    @Transactional(readOnly = true)
    public Optional<EmailChangeRequest> current(Actor actor) {
        return requests.findCurrentByUserId(actor.userId());
    }
}
