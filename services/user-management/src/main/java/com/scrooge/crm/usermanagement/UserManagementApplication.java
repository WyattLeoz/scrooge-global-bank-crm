package com.scrooge.crm.usermanagement;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Entry point for the User Management microservice.
 *
 * <p>Sits in the root package so component and entity scanning cover the whole
 * service and nothing outside it. This is the only class in this package.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class UserManagementApplication {

    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(UserManagementApplication.class, args);
        // A maintenance task must end after its one command. Normal API and dispatcher tasks never
        // set this property and therefore keep their existing lifecycle.
        if (context.getEnvironment().containsProperty("crm.maintenance.command")) {
            System.exit(SpringApplication.exit(context));
        }
    }
}
