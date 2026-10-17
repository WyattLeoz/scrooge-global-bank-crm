package com.scrooge.crm.clientrequest.domain.mailbox;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MailboxConnectionRepository extends JpaRepository<MailboxConnection, UUID> {

    Optional<MailboxConnection> findByAgentIdAndDisconnectedAtIsNull(String agentId);
}
