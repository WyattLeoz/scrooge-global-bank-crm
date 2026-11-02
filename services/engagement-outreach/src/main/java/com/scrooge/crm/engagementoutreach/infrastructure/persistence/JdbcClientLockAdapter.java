package com.scrooge.crm.engagementoutreach.infrastructure.persistence;

import com.scrooge.crm.engagementoutreach.domain.attempt.ClientLockPort;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A PostgreSQL transaction-level advisory lock per client, released at commit or rollback. No row
 * has to exist for the client first. Two clients whose ids hash alike only queue behind each
 * other briefly.
 */
@Repository
class JdbcClientLockAdapter implements ClientLockPort {

    /** The first lock key: "OUTR". Keeps these locks apart from any other advisory lock in the database. */
    static final int NAMESPACE = 0x4F555452;

    private final JdbcTemplate jdbc;

    JdbcClientLockAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForWrite(UUID clientId) {
        jdbc.query("SELECT pg_advisory_xact_lock(?, ?)", rs -> null, NAMESPACE, clientId.hashCode());
    }
}
