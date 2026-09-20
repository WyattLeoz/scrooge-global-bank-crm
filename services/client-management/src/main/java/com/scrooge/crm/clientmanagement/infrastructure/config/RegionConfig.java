package com.scrooge.crm.clientmanagement.infrastructure.config;

import com.scrooge.crm.clientmanagement.domain.RegionPolicy;
import com.scrooge.crm.clientmanagement.domain.SingaporeRegionPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RegionConfig {

    @Bean
    RegionPolicy regionPolicy(RegionProperties properties) {
        return new SingaporeRegionPolicy(properties.country(), properties.state());
    }
}

