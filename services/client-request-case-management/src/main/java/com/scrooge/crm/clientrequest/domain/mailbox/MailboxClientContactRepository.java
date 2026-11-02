package com.scrooge.crm.clientrequest.domain.mailbox;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MailboxClientContactRepository extends JpaRepository<MailboxClientContact, UUID> {

    List<MailboxClientContact> findByAgentId(String agentId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from MailboxClientContact c where c.agentId = :agentId")
    int deleteByAgent(@Param("agentId") String agentId);
}
