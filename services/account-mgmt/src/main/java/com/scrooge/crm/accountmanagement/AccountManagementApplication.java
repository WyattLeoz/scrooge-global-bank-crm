package com.scrooge.crm.accountmanagement;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AccountManagementApplication {
	public static void main(String[] args) {
		var context = SpringApplication.run(AccountManagementApplication.class, args);
		if (context.getEnvironment().containsProperty("crm.maintenance.command")) {
			// A one-off maintenance task exits once its command has run.
			System.exit(SpringApplication.exit(context));
		}
	}

	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}
}
