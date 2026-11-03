package com.scrooge.crm.clientmanagement.infrastructure.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

/**
 * The writer pool, plus a read-only pool on the Aurora reader endpoint that a connection goes to only
 * while {@link #onReader} runs. Everything else, including every transaction already open, keeps the
 * writer.
 */
final class ReaderRoutingDataSource extends AbstractRoutingDataSource implements AutoCloseable {

    private static final String WRITER = "writer";
    private static final String READER = "reader";
    private static final ThreadLocal<Boolean> ROUTE_TO_READER = new ThreadLocal<>();

    private final HikariDataSource writer;
    private final HikariDataSource reader;

    private ReaderRoutingDataSource(HikariDataSource writer, HikariDataSource reader) {
        this.writer = writer;
        this.reader = reader;
        setTargetDataSources(Map.of(WRITER, writer, READER, reader));
        setDefaultTargetDataSource(writer);
        setLenientFallback(false);
        afterPropertiesSet();
    }

    /** A reader pool sized and configured like the writer's, with connections marked read-only. */
    static ReaderRoutingDataSource of(HikariDataSource writer, String readerUrl) {
        HikariConfig config = new HikariConfig();
        config.setPoolName(writer.getPoolName() == null ? "reader" : writer.getPoolName() + "-reader");
        config.setJdbcUrl(readerUrl);
        config.setUsername(writer.getUsername());
        config.setPassword(writer.getPassword());
        if (writer.getDriverClassName() != null) {
            config.setDriverClassName(writer.getDriverClassName());
        }
        config.setSchema(writer.getSchema());
        config.setMaximumPoolSize(writer.getMaximumPoolSize());
        config.setMinimumIdle(Math.min(writer.getMinimumIdle(), writer.getMaximumPoolSize()));
        config.setConnectionTimeout(writer.getConnectionTimeout());
        config.setMaxLifetime(writer.getMaxLifetime());
        config.setIdleTimeout(writer.getIdleTimeout());
        config.setReadOnly(true);
        // Start without the reader: it is only needed by the first list or search.
        config.setInitializationFailTimeout(-1);
        return new ReaderRoutingDataSource(writer, new HikariDataSource(config));
    }

    /** Connections opened while {@code work} runs come from the reader. */
    static <T> T onReader(Supplier<T> work) {
        Boolean previous = ROUTE_TO_READER.get();
        ROUTE_TO_READER.set(Boolean.TRUE);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                ROUTE_TO_READER.remove();
            } else {
                ROUTE_TO_READER.set(previous);
            }
        }
    }

    @Override
    protected Object determineCurrentLookupKey() {
        return Boolean.TRUE.equals(ROUTE_TO_READER.get()) ? READER : WRITER;
    }

    @Override
    public void close() {
        reader.close();
        writer.close();
    }
}
