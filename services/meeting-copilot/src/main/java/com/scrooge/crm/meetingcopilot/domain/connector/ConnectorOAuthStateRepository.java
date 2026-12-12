package com.scrooge.crm.meetingcopilot.domain.connector;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ConnectorOAuthStateRepository extends JpaRepository<ConnectorOAuthState, UUID> {

    Optional<ConnectorOAuthState> findByStateHash(String stateHash);

    /**
     * Uses a state up: succeeds (returns 1) for exactly one caller, and only while the state is unused and
     * unexpired. The single conditional UPDATE is what makes replay, a double-submitted callback and two
     * racing callbacks all lose - there is no read-then-write gap to slip through.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update ConnectorOAuthState s set s.consumedAt = :now"
            + " where s.stateHash = :stateHash and s.consumedAt is null and s.expiresAt > :now")
    int consume(@Param("stateHash") String stateHash, @Param("now") Instant now);

    /** Housekeeping: handshakes that expired long ago are of no use to anyone. */
    @Transactional
    @Modifying
    @Query("delete from ConnectorOAuthState s where s.expiresAt < :cutoff")
    int deleteExpiredBefore(@Param("cutoff") Instant cutoff);
}
