package com.scrooge.crm.usermanagement.integration;

import com.scrooge.crm.usermanagement.domain.InMemoryAuditPort;
import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;
import org.springframework.test.context.TestExecutionListeners;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * One PostgreSQL for every integration test class, emptied before each class.
 *
 * <p>Starting a container and a Spring application per class cost about three seconds each, most
 * of the integration suite. Every class using this annotation connects to the same container
 * through the same initializer, so Spring reuses an already started application whenever two
 * classes have the same configuration. Before each class every table is truncated and the shared
 * fakes are reset, so a class still starts from the same state as a fresh database and context.
 * Within a class nothing changes: its tests share data exactly as before.
 *
 * <p>Classes that test migrations themselves, or need a database in a particular state, keep a
 * container of their own instead.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@ContextConfiguration(initializers = SharedDatabase.Initializer.class)
@TestExecutionListeners(listeners = SharedDatabase.CleanBeforeEachClass.class,
        mergeMode = TestExecutionListeners.MergeMode.MERGE_WITH_DEFAULTS)
@interface SharedDatabase {

    /** Started on first use and stopped by Testcontainers when the test JVM exits. */
    final class Container {

        private static PostgreSQLContainer postgres;

        private Container() {
        }

        static synchronized PostgreSQLContainer postgres() {
            if (postgres == null) {
                // Cached applications each keep a connection pool open on this one server.
                PostgreSQLContainer started = new PostgreSQLContainer("postgres:17-alpine")
                        .withCommand("postgres", "-c", "max_connections=500");
                started.start();
                postgres = started;
            }
            return postgres;
        }
    }

    final class Initializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

        @Override
        public void initialize(ConfigurableApplicationContext context) {
            PostgreSQLContainer postgres = Container.postgres();
            TestPropertyValues.of(
                    "spring.datasource.url=" + postgres.getJdbcUrl(),
                    "spring.datasource.username=" + postgres.getUsername(),
                    "spring.datasource.password=" + postgres.getPassword())
                    .applyTo(context.getEnvironment());
        }
    }

    final class CleanBeforeEachClass implements TestExecutionListener {

        private static final String SCHEMA = "user_management";

        @Override
        public void beforeTestClass(TestContext testContext) throws SQLException {
            PostgreSQLContainer postgres = Container.postgres();
            try (Connection connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
                List<String> tables = new ArrayList<>();
                try (var query = connection.prepareStatement(
                        "SELECT tablename FROM pg_tables WHERE schemaname = ? AND tablename <> 'flyway_schema_history'"
                                + " ORDER BY tablename")) {
                    query.setString(1, SCHEMA);
                    try (var result = query.executeQuery()) {
                        while (result.next()) {
                            tables.add(SCHEMA + ".\"" + result.getString(1) + "\"");
                        }
                    }
                }
                if (!tables.isEmpty()) {
                    try (var truncate = connection.createStatement()) {
                        truncate.execute("TRUNCATE TABLE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE");
                    }
                }
            }
            if (testContext.hasApplicationContext()) {
                resetSharedFakes(testContext.getApplicationContext());
            }
        }

        private static void resetSharedFakes(ApplicationContext context) {
            context.getBeansOfType(InMemoryAuditPort.class).values().forEach(InMemoryAuditPort::clear);
            context.getBeansOfType(InMemoryIdentityProvider.class).values().forEach(InMemoryIdentityProvider::clear);
            context.getBeansOfType(AuditDispatchTestConfiguration.AdvancingClock.class).values()
                    .forEach(clock -> clock.reset(AuditDispatchTestConfiguration.START));
        }
    }
}
