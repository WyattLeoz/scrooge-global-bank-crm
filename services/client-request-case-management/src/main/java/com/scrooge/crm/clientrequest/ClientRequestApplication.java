package com.scrooge.crm.clientrequest;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ClientRequestApplication {

    public static void main(String[] args) {
        org.springframework.boot.SpringApplication.run(ClientRequestApplication.class, args);
    }
}
