package com.scrooge.crm.clientmanagement.infrastructure.localtest;

import com.scrooge.crm.clientmanagement.domain.EmailDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.EmailEventType;
import java.util.UUID;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
@Profile("local-test")
public class LocalEmailAdapter {
    @Bean
    ApplicationRunner localMailboxTable(JdbcTemplate jdbc) {
        return args -> jdbc.execute("""
            create table if not exists crm_local_mailbox (
              id bigserial primary key, recipient text not null, kind text not null,
              event_id uuid not null unique, created_at timestamptz not null default now()
            )
            """);
    }

    @Bean
    EmailDeliveryPort localEmailDelivery(JdbcTemplate jdbc) {
        return (String recipient, EmailEventType kind, UUID eventId, String correlationId) ->
                jdbc.update("""
                    insert into crm_local_mailbox(recipient,kind,event_id) values(?,?,?)
                    on conflict (event_id) do nothing
                    """, recipient, kind.name(), eventId);
    }
}
