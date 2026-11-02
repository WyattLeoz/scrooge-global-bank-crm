package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.stereotype.Component;

/**
 * {@link ImportRunLock} as a PostgreSQL session advisory lock, held on a connection of its own for the
 * whole run while the pages commit on others. PostgreSQL releases it when that connection ends, so a
 * runner that dies mid-run never leaves it held. Every role may take advisory locks, the importer's
 * least-privilege login included, and no table is needed.
 */
@Component
public class PostgresImportRunLock implements ImportRunLock {

    private static final Logger log = LoggerFactory.getLogger(PostgresImportRunLock.class);

    // The two-key form keeps these locks apart from any other advisory lock: "CBIM" in ASCII.
    private static final int NAMESPACE = 0x4342494D;

    private final DataSource dataSource;

    public PostgresImportRunLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public Optional<Held> tryAcquire(String sourceSystem, String legalEntityId) {
        // String.hashCode is fixed by the Java specification, so every runner computes the same key.
        int key = (sourceSystem + "/" + legalEntityId).hashCode();
        Connection connection;
        try {
            connection = dataSource.getConnection();
        } catch (SQLException failure) {
            throw new DataAccessResourceFailureException("Could not connect to take the import lock", failure);
        }
        try {
            if (call(connection, "SELECT pg_try_advisory_lock(?, ?)", key)) {
                return Optional.of(() -> release(connection, key));
            }
            connection.close();
            return Optional.empty();
        } catch (SQLException failure) {
            closeQuietly(connection);
            throw new DataAccessResourceFailureException("Could not take the import lock", failure);
        }
    }

    private static void release(Connection connection, int key) {
        try {
            call(connection, "SELECT pg_advisory_unlock(?, ?)", key);
        } catch (SQLException failure) {
            // The pool retires every connection within its maximum lifetime, and the lock goes with it.
            log.warn("Could not release the import lock ({}); it ends when its connection is retired",
                failure.getSQLState());
        } finally {
            closeQuietly(connection);
        }
    }

    private static boolean call(Connection connection, String sql, int key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, NAMESPACE);
            statement.setInt(2, key);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private static void closeQuietly(Connection connection) {
        try {
            connection.close();
        } catch (SQLException ignored) {
            // Already broken; the pool discards it.
        }
    }
}
