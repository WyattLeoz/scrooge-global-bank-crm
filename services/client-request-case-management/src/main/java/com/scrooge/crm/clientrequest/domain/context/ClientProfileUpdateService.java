package com.scrooge.crm.clientrequest.domain.context;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.IllegalCaseTransitionException;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Completes an approved personal-details case by first writing the confirmed changes to the client's profile in Client
 * Management, so the agent does not have to edit the client by hand. Not transactional: the profile is written without
 * holding a database connection, and the case is completed only once that write has succeeded. If completing then fails,
 * the agent presses Complete again and the same values are written again, which changes nothing.
 */
@Service
public class ClientProfileUpdateService {

    private final CaseService cases;
    private final ClientProfilePort profiles;

    public ClientProfileUpdateService(CaseService cases, ClientProfilePort profiles) {
        this.cases = cases;
        this.profiles = profiles;
    }

    public CaseDetail complete(String caseNumber, String agentId, ProfileChanges changes) {
        RequestCase requestCase = cases.get(caseNumber, agentId).view().requestCase();
        if (requestCase.category() != RequestCategory.PERSONAL_DETAILS_CHANGE) {
            throw new CaseValidationException("profileChanges", "Only a personal details change updates the client's profile");
        }
        if (requestCase.status() != CaseStatus.APPROVED) {
            throw new IllegalCaseTransitionException(requestCase.status(), CaseStatus.COMPLETED);
        }
        UUID clientId = clientId(requestCase.clientRef());
        if (clientId == null) {
            throw new CaseValidationException("clientRef", "This case's client reference is not a Client Management client, so its profile cannot be updated");
        }
        profiles.apply(clientId, changes);
        return cases.changeStatus(caseNumber, agentId, CaseStatus.COMPLETED,
            "Client profile updated in Client Management: " + String.join(", ", changes.fields()));
    }

    private static UUID clientId(String clientRef) {
        try {
            return clientRef == null ? null : UUID.fromString(clientRef.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
