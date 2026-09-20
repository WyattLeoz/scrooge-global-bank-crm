package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DynamoDbPropertiesTest {

    @Test
    void defaultValuesAreApplied() {
        DynamoDbProperties properties = new DynamoDbProperties(
            null, null, null, 0, 0, 0
        );

        assertThat(properties.region()).isEqualTo("ap-southeast-1");
        assertThat(properties.auditTableName()).isEqualTo("crm-audit-events");
        assertThat(properties.maxDeliveryAttempts()).isEqualTo(3);
        assertThat(properties.backoffBaseMs()).isEqualTo(1000);
        assertThat(properties.batchSize()).isEqualTo(50);
        assertThat(properties.endpointUrl()).isNull();
    }

    @Test
    void customValidValuesArePreserved() {
        DynamoDbProperties properties = new DynamoDbProperties(
            "us-east-1",
            "http://localhost:8000",
            "custom-audit-table",
            5,
            500,
            100
        );

        assertThat(properties.region()).isEqualTo("us-east-1");
        assertThat(properties.endpointUrl()).isEqualTo("http://localhost:8000");
        assertThat(properties.auditTableName()).isEqualTo("custom-audit-table");
        assertThat(properties.maxDeliveryAttempts()).isEqualTo(5);
        assertThat(properties.backoffBaseMs()).isEqualTo(500);
        assertThat(properties.batchSize()).isEqualTo(100);
    }

    @Test
    void invalidEndpointUrlThrowsException() {
        assertThatThrownBy(() -> new DynamoDbProperties(
            "ap-southeast-1",
            "ftp://localhost:8000",
            "crm-audit-events",
            3,
            1000,
            50
        )).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("http or https");
    }
}
