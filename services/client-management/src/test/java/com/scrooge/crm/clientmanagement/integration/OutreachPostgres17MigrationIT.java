package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.infrastructure.cognito.OutreachPostgres17;
import java.math.BigDecimal;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Feature 6's V19 upgrade must retain pre-existing source clients/accounts on PostgreSQL 17.7. */
@Testcontainers
class OutreachPostgres17MigrationIT {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(OutreachPostgres17.IMAGE);

    @Test void v18ToV19PreservesSourceDataAndValidatesRepeatedly() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
        var configuration = Flyway.configure().dataSource(source).defaultSchema("client_management")
            .schemas("client_management").locations("classpath:db/migration/client-management");
        configuration.target("18").load().migrate();
        var jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SHOW server_version_num",String.class)).isEqualTo("170007");
        System.out.println("PG_COMPAT component=client-management-v18-to-v19 server_version_num=170007");
        UUID client = UUID.randomUUID(), account = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO client_management.client(record_id,client_id,legal_entity_id,owning_agent_id,first_name,last_name,
              date_of_birth,gender,email_normalized,phone_canonical,address,city,state,country,postal_code,lifecycle,
              verification_status,created_at,updated_at,record_version)
            VALUES (?,?,'pg17-fixture','agent','Synthetic','Legacy','1980-01-01','FEMALE','pg17@example.test',
              '+6581000099','Synthetic address','Singapore','Singapore','Singapore','018983','INACTIVE','UNVERIFIED',now(),now(),0)
            """,UUID.randomUUID(),client);
        jdbc.update("""
            INSERT INTO client_management.bank_account(account_id,client_id,legal_entity_id,account_type,account_status,
              opening_date,initial_deposit,currency,branch_id,created_at)
            VALUES (?,?,'pg17-fixture','Savings','Inactive',current_date,0,'SGD','synthetic',now())
            """,account,client);
        // This regression covers the V19 upgrade; later feature migrations have their own checks.
        var v19 = configuration.target("19").load();
        assertThat(v19.migrate().migrationsExecuted).isEqualTo(1);
        v19.validate();
        assertThat(v19.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("SELECT first_name FROM client_management.client WHERE client_id=?",String.class,client)).isEqualTo("Synthetic");
        assertThat(jdbc.queryForObject("SELECT initial_deposit FROM client_management.bank_account WHERE account_id=?",BigDecimal.class,account)).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM client_management.flyway_schema_history WHERE success AND version IS NOT NULL",Integer.class)).isEqualTo(19);
        assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema='client_management'",String.class))
            .contains("outreach_snapshot_receipt","outreach_snapshot_client");
    }
}
