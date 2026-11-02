package com.scrooge.crm.clientrequest.domain.mailbox;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MailboxConnectionRepository extends JpaRepository<MailboxConnection, UUID> {

    Optional<MailboxConnection> findByAgentIdAndDisconnectedAtIsNull(String agentId);

    /** Live connections whose client contacts Fetch copied after {@code since}: the agents the 5-minute sync reads. */
    List<MailboxConnection> findByDisconnectedAtIsNullAndStatusAndUserIdIsNotNullAndClientsRefreshedAtAfter(String status, Instant since);
}
