package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import java.util.List;
import java.util.Map;

/**
 * Demo mode trusts a hard-coded roster instead of User Management. That is acceptable on a
 * laptop and never on AWS, so startup in demo mode stops if an AWS runtime is detected.
 */
public final class DemoModeGuard {

    /** Set by Lambda and ECS respectively. */
    private static final List<String> AWS_MARKERS = List.of("AWS_EXECUTION_ENV", "ECS_CONTAINER_METADATA_URI_V4");

    private DemoModeGuard() {
    }

    public static void refuseOnAws(Map<String, String> environment) {
        for (String marker : AWS_MARKERS) {
            String value = environment.get(marker);
            if (value != null && !value.isBlank()) {
                throw new IllegalStateException(
                        "crm.outreach.mode=demo is not allowed on AWS (" + marker + " is set)");
            }
        }
    }
}
