package com.scrooge.crm.usermanagement.integration;

import java.net.URI;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Amazon's DynamoDB-only emulator, for the audit store tests.
 *
 * <p>Those tests only use DynamoDB (put, get, query on an index, paging), which DynamoDB Local
 * supports. It starts in a couple of seconds and needs no account token, unlike the full AWS
 * emulator it replaces. {@code -sharedDb} makes every region and credential see the same tables.
 */
final class DynamoDbLocal extends GenericContainer<DynamoDbLocal> {

    static final String REGION = "ap-southeast-1";
    static final String ACCESS_KEY = "local";
    static final String SECRET_KEY = "local";
    private static final int PORT = 8000;

    DynamoDbLocal() {
        super(DockerImageName.parse("amazon/dynamodb-local:3.3.0"));
        withExposedPorts(PORT);
        withCommand("-jar", "DynamoDBLocal.jar", "-inMemory", "-sharedDb");
    }

    URI endpoint() {
        return URI.create("http://" + getHost() + ":" + getMappedPort(PORT));
    }
}
