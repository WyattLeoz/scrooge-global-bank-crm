package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class ApplicationRouteCoverageTest {

    @Test
    void documentedApplicationMappingsPassCoverage() {
        assertThat(ApplicationRouteCoverage.undocumented(
            Set.of("GET /api/v1/clients", "GET /internal/v1/clients/{clientId}/eligibility"),
            Set.of("GET /api/v1/clients", "GET /internal/v1/clients/{clientId}/eligibility")
        )).isEmpty();
    }

    @Test
    void intentionallyUndocumentedApplicationMappingFailsCoverage() {
        assertThat(ApplicationRouteCoverage.undocumented(
            Set.of("GET /api/v1/clients", "POST /api/v1/clients"),
            Set.of("GET /api/v1/clients")
        )).containsExactly("POST /api/v1/clients");
    }
}
