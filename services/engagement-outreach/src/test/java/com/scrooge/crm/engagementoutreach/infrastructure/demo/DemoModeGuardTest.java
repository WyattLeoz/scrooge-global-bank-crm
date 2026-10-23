package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class DemoModeGuardTest {

    @Test
    void allowsALaptop() {
        assertThatCode(() -> DemoModeGuard.refuseOnAws(Map.of("HOME", "/Users/maya"))).doesNotThrowAnyException();
    }

    @Test
    void refusesLambdaOrEcsExecutionEnvironment() {
        assertThatThrownBy(() -> DemoModeGuard.refuseOnAws(Map.of("AWS_EXECUTION_ENV", "AWS_ECS_FARGATE")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AWS_EXECUTION_ENV");
    }

    @Test
    void refusesEcsTaskMetadataEndpoint() {
        assertThatThrownBy(() -> DemoModeGuard.refuseOnAws(
                Map.of("ECS_CONTAINER_METADATA_URI_V4", "http://169.254.170.2/v4/abc")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ECS_CONTAINER_METADATA_URI_V4");
    }

    @Test
    void ignoresBlankMarkers() {
        assertThatCode(() -> DemoModeGuard.refuseOnAws(Map.of("AWS_EXECUTION_ENV", " ")))
                .doesNotThrowAnyException();
    }
}
