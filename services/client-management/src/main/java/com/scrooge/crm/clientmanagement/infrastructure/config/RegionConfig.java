package com.scrooge.crm.clientmanagement.infrastructure.config;

import com.scrooge.crm.clientmanagement.domain.client.RegionPolicy;
import com.scrooge.crm.clientmanagement.domain.client.SingaporeRegionPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RegionConfig {

    @Bean
    RegionPolicy regionPolicy(RegionProperties properties) {
        return new SingaporeRegionPolicy(properties.country(), properties.state());
    }
}

