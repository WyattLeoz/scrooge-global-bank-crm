package com.scrooge.crm.clientmanagement.domain.audit;

import com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface AuditAccessPort {

    Page<ClientActivitySummary> findClientActivity(
        String legalEntityId,
        UUID clientId,
        Pageable pageable
    );
}
