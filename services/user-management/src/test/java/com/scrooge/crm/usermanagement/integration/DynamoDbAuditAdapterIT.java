package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.AuditAction;
import com.scrooge.crm.usermanagement.domain.AuditChange;
import com.scrooge.crm.usermanagement.domain.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.AuditEvent;
import com.scrooge.crm.usermanagement.domain.AuditField;
import com.scrooge.crm.usermanagement.domain.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.AuditPayload;
import com.scrooge.crm.usermanagement.domain.AuditPort;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditProperties;
import com.scrooge.crm.usermanagement.infrastructure.dynamodb.DynamoDbAuditAdapter;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestConstructor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * The final audit-store adapter against a DynamoDB emulator, wired through the application
 * context.
 *
 * <p><b>Emulator evidence, not AWS evidence.</b> This shows that the conditional create refuses
 * to replace an existing event ID and that the adapter classifies the result correctly against a
 * DynamoDB-compatible endpoint. Conditional-write behaviour and least-privilege permissions on
 * the deployed table are verified separately against AWS (UM-024/UM-026).
 *
 * <p>The table is created here with only the event-ID key, because that is all the adapter
 * relies on. Its deployed definition, and any index for administrator paging, belongs to
 * infrastructure as code.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(DynamoDbAuditAdapterIT.TestAuditStoreConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class DynamoDbAuditAdapterIT {

    /** The application context needs its datasource and migrations even though no row is written. */
    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    /** Pinned: later LocalStack images require an account token this build does not have. */
    @Container
    static final LocalStackContainer LOCALSTACK =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:4.9.2")).withServices("dynamodb");

    private static final String TABLE = "crm-audit-event-it";
    private static final Instant NOW = Instant.parse("2026-09-13T02:00:00.123456Z");

    private final AuditPort auditPort;
    private final DynamoDbClient dynamoDb;
    private final AuditProperties audit;

    DynamoDbAuditAdapterIT(AuditPort auditPort, DynamoDbClient dynamoDb, AuditProperties audit) {
        this.auditPort = auditPort;
        this.dynamoDb = dynamoDb;
        this.audit = audit;
    }

    @DynamicPropertySource
    static void auditStore(DynamicPropertyRegistry registry) {
        registry.add("crm.audit.table-name", () -> TABLE);
        registry.add("crm.audit.region", LOCALSTACK::getRegion);
        registry.add("crm.audit.endpoint-override", () -> LOCALSTACK.getEndpoint().toString());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestAuditStoreConfiguration {

        @Bean
        JwtDecoder jwtDecoder() {
            return token -> {
                throw new UnsupportedOperationException("JWT decoding is outside this audit-store test");
            };
        }

        /**
         * A client with the emulator's fixture credentials, replacing the production client that
         * resolves the ECS task role. Creates the table before any test can deliver to it.
         *
         * <p>{@link Primary} rather than relying on {@code DynamoDbConfig}'s
         * {@code @ConditionalOnMissingBean}: that condition is evaluated while the application's
         * own configuration is parsed, before this imported class registers anything, so both
         * clients exist. The production one stays inert - it is never called, so the task-role
         * credential chain is never resolved. Named differently on purpose: a shared bean name
         * is a definition override, which fails outright.
         */
        @Bean(destroyMethod = "close")
        @Primary
        DynamoDbClient emulatorDynamoDbClient() {
            DynamoDbClient client = DynamoDbClient.builder()
                    .endpointOverride(LOCALSTACK.getEndpoint())
                    .region(Region.of(LOCALSTACK.getRegion()))
                    .credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey())))
                    .build();
            client.createTable(table -> table
                    .tableName(TABLE)
                    .keySchema(KeySchemaElement.builder().attributeName("event_id").keyType(KeyType.HASH).build())
                    .attributeDefinitions(AttributeDefinition.builder()
                            .attributeName("event_id").attributeType(ScalarAttributeType.S).build())
                    .billingMode(BillingMode.PAY_PER_REQUEST));
            client.waiter().waitUntilTableExists(table -> table.tableName(TABLE));
            return client;
        }
    }

    private static AuditEvent event(UUID eventId, AuditOutcome outcome, UUID actor, UUID target) {
        return AuditEvent.of(eventId, AuditAction.USER_PROFILE_UPDATED, outcome, actor, target, NOW,
                CorrelationId.fresh(),
                AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.FIRST_NAME, "Ada", "Grace"))));
    }

    private Map<String, AttributeValue> storedItem(UUID eventId) {
        return dynamoDb.getItem(get -> get
                .tableName(TABLE)
                .key(Map.of("event_id", AttributeValue.fromS(eventId.toString())))
                .consistentRead(true)).item();
    }

    @Test
    void theContextDeliversAuditEventsThroughThisAdapter() {
        assertThat(auditPort).isInstanceOf(DynamoDbAuditAdapter.class);
    }

    @Test
    void aFirstDeliveryIsAcceptedAndStoredAsSent() {
        AuditEvent event = event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, UUID.randomUUID(), UUID.randomUUID());

        assertThat(auditPort.deliver(event)).isEqualTo(AuditDeliveryOutcome.ACCEPTED);

        Map<String, AttributeValue> item = storedItem(event.eventId());
        assertThat(item.get("action").s()).isEqualTo("USER_PROFILE_UPDATED");
        assertThat(item.get("outcome").s()).isEqualTo("SUCCEEDED");
        assertThat(item.get("actor_user_id").s()).isEqualTo(event.actorUserId().toString());
        assertThat(item.get("target_user_id").s()).isEqualTo(event.targetUserId().toString());
        assertThat(item.get("occurred_at").s()).isEqualTo("2026-09-13T02:00:00.123456000Z");
        assertThat(item.get("correlation_id").s()).isEqualTo(event.correlationId().value());
        assertThat(item.get("payload").s()).isEqualTo(event.payload().json());
        assertThat(item.get("content_digest").s()).isEqualTo(event.contentDigest());
    }

    @Test
    void anIdenticalRetryIsAlreadyPresent() {
        AuditEvent event = event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null);
        auditPort.deliver(event);

        // The crash window: delivered, but the outbox never recorded it.
        assertThat(auditPort.deliver(event)).isEqualTo(AuditDeliveryOutcome.ALREADY_PRESENT);
    }

    @Test
    void differentContentUnderAnExistingEventIdIsConflictedAndTheStoredRecordIsUnchanged() {
        UUID eventId = UUID.randomUUID();
        AuditEvent original = event(eventId, AuditOutcome.SUCCEEDED, null, null);
        AuditEvent impostor = event(eventId, AuditOutcome.DENIED, null, null);
        auditPort.deliver(original);

        assertThat(auditPort.deliver(impostor)).isEqualTo(AuditDeliveryOutcome.CONFLICTED);

        Map<String, AttributeValue> item = storedItem(eventId);
        assertThat(item.get("outcome").s()).isEqualTo("SUCCEEDED");
        assertThat(item.get("content_digest").s()).isEqualTo(original.contentDigest());
    }

    @Test
    void aSystemEventWithNoActorOrTargetIsStoredWithoutThoseAttributes() {
        AuditEvent event = event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null);

        assertThat(auditPort.deliver(event)).isEqualTo(AuditDeliveryOutcome.ACCEPTED);

        assertThat(storedItem(event.eventId())).doesNotContainKeys("actor_user_id", "target_user_id");
    }

    @Test
    void aMissingTableIsUnavailableSoTheEventStaysRedrivable() {
        AuditProperties absentTable = new AuditProperties("crm-audit-event-absent", audit.region(),
                audit.endpointOverride(), audit.batchSize(), audit.maxAttempts(), audit.retryBackoff(),
                audit.claimTimeout(), audit.pollInterval(), audit.dispatcherEnabled());
        AuditPort misconfigured = new DynamoDbAuditAdapter(dynamoDb, absentTable);

        assertThat(misconfigured.deliver(event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null)))
                .isEqualTo(AuditDeliveryOutcome.UNAVAILABLE);
    }
}
