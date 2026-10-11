package com.scrooge.crm.documentverification;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class DocumentVerificationApplication {
    public static void main(String[] args) {
        SpringApplication.run(DocumentVerificationApplication.class, args);
    }
}
