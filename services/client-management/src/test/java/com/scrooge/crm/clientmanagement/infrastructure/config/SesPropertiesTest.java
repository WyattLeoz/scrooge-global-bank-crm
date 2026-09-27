package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SesPropertiesTest {

    @Test
    void defaultValuesAreApplied() {
        SesProperties properties = new SesProperties(
            null, null, null, 0, 0, 0
        );

        assertThat(properties.region()).isEqualTo("ap-southeast-1");
        assertThat(properties.fromAddress()).isEqualTo("no-reply@scrooge.example");
        assertThat(properties.maxDeliveryAttempts()).isEqualTo(3);
        assertThat(properties.backoffBaseMs()).isEqualTo(1000);
        assertThat(properties.batchSize()).isEqualTo(50);
        assertThat(properties.endpointUrl()).isNull();
    }

    @Test
    void customValidValuesArePreserved() {
        SesProperties properties = new SesProperties(
            "us-east-1",
            "http://localhost:4566",
            "support@scrooge.example",
            5,
            500,
            25
        );

        assertThat(properties.region()).isEqualTo("us-east-1");
        assertThat(properties.endpointUrl()).isEqualTo("http://localhost:4566");
        assertThat(properties.fromAddress()).isEqualTo("support@scrooge.example");
        assertThat(properties.maxDeliveryAttempts()).isEqualTo(5);
        assertThat(properties.backoffBaseMs()).isEqualTo(500);
        assertThat(properties.batchSize()).isEqualTo(25);
    }

    @Test
    void invalidEndpointUrlThrowsException() {
        assertThatThrownBy(() -> new SesProperties(
            "ap-southeast-1",
            "ftp://localhost:4566",
            "no-reply@scrooge.example",
            3,
            1000,
            50
        )).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("http or https");
    }
}
