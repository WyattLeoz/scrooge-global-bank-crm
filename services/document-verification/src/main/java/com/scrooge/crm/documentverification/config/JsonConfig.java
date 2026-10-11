package com.scrooge.crm.documentverification.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration
public class JsonConfig {
    @Bean JsonMapper documentJson() { return JsonMapper.builder().findAndAddModules().build(); }
}
