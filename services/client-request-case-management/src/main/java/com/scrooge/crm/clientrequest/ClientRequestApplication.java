package com.scrooge.crm.clientrequest;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ClientRequestApplication {

    public static void main(String[] args) {
        org.springframework.boot.SpringApplication.run(ClientRequestApplication.class, args);
    }
}