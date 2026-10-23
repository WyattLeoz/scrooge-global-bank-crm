package com.scrooge.crm.clientmanagement.infrastructure.cognito;

import org.testcontainers.utility.DockerImageName;

/** Feature 6 source verification only; other shared-service test defaults are owner-managed. */
public final class OutreachPostgres17 {
    // Digest resolved from postgres:17.7-alpine; digest-only syntax is supported by Boot/Testcontainers.
    public static final DockerImageName IMAGE = DockerImageName.parse(
        "postgres@sha256:bb377b7239d2774ac8cc76f481596ce96c5a6b5e9d141f6d0a0ee371a6e7c0f2");
    private OutreachPostgres17() { }
}
