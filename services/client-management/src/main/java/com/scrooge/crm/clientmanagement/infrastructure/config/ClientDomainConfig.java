package com.scrooge.crm.clientmanagement.infrastructure.config;

import com.scrooge.crm.clientmanagement.domain.client.ClientProfilePolicy;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClientDomainConfig {

    @Bean
    ClientProfilePolicy clientProfilePolicy() {
        return new ClientProfilePolicy();
    }

    @Bean
    ZoneId clientCalendarZone(RegionProperties properties) {
        return properties.calendarZone();
    }
}
