package com.scrooge.crm.clientrequest.domain.mailbox;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface MailboxOAuthStateRepository extends JpaRepository<MailboxOAuthState, UUID> {

    Optional<MailboxOAuthState> findByStateHash(String stateHash);

    /** Spends a handshake. Returns 1 only for the first use of a live state, however often a callback is replayed. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MailboxOAuthState s set s.consumedAt = :now where s.stateHash = :stateHash and s.purpose = :purpose"
        + " and s.consumedAt is null and s.expiresAt > :now")
    int consume(String stateHash, MailboxAuthorizationPort.Purpose purpose, Instant now);

    @Modifying
    @Query("delete from MailboxOAuthState s where s.expiresAt < :cutoff")
    int deleteExpiredBefore(Instant cutoff);
}
