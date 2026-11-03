package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditSourceService;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditEvent;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditProperties;
import com.scrooge.crm.usermanagement.infrastructure.config.SharedAuditOwnerProperties;
import com.scrooge.crm.usermanagement.infrastructure.dynamodb.DynamoDbAuditAdapter;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestConstructor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.GlobalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.model.Projection;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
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
 * <p>The table contains the event-ID primary key and the audit-list GSI used by the production
 * reader. This verifies DynamoDB-compatible behaviour only; deployed AWS index and IAM evidence
 * remains UM-026 work.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(DynamoDbAuditAdapterIT.TestAuditStoreConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class DynamoDbAuditAdapterIT {

    @Container
    static final DynamoDbLocal DYNAMODB = new DynamoDbLocal();

    private static final String TABLE = "crm-audit-event-it";
    private static final SharedAuditOwnerProperties OWNER =
            new SharedAuditOwnerProperties("test-legal-entity", 262_144);
    private static final Instant NOW = Instant.parse("2026-09-13T02:00:00.123456Z");

    private final AuditPort auditPort;
    private final AuditReadPort auditReadPort;
    private final DynamoDbClient dynamoDb;
    private final AuditProperties audit;

    DynamoDbAuditAdapterIT(
            AuditPort auditPort, AuditReadPort auditReadPort, DynamoDbClient dynamoDb, AuditProperties audit) {
        this.auditPort = auditPort;
        this.auditReadPort = auditReadPort;
        this.dynamoDb = dynamoDb;
        this.audit = audit;
    }

    @DynamicPropertySource
    static void auditStore(DynamicPropertyRegistry registry) {
        registry.add("crm.audit.table-name", () -> TABLE);
        registry.add("crm.audit.region", () -> DynamoDbLocal.REGION);
        registry.add("crm.audit.endpoint-override", () -> DYNAMODB.endpoint().toString());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestAuditStoreConfiguration {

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
                    .endpointOverride(DYNAMODB.endpoint())
                    .region(Region.of(DynamoDbLocal.REGION))
                    .credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create(DynamoDbLocal.ACCESS_KEY, DynamoDbLocal.SECRET_KEY)))
                    .build();
            client.createTable(table -> table
                    .tableName(TABLE)
                    .keySchema(KeySchemaElement.builder().attributeName("event_id").keyType(KeyType.HASH).build())
                    .attributeDefinitions(
                            AttributeDefinition.builder()
                                    .attributeName("event_id").attributeType(ScalarAttributeType.S).build(),
                            AttributeDefinition.builder()
                                    .attributeName("audit_list_partition").attributeType(ScalarAttributeType.S).build(),
                            AttributeDefinition.builder()
                                    .attributeName("audit_list_sort").attributeType(ScalarAttributeType.S).build(),
                            AttributeDefinition.builder()
                                    .attributeName("source_resource_partition").attributeType(ScalarAttributeType.S).build(),
                            AttributeDefinition.builder()
                                    .attributeName("source_resource_sort").attributeType(ScalarAttributeType.S).build())
                    .globalSecondaryIndexes(GlobalSecondaryIndex.builder()
                            .indexName("audit-list-by-occurred-at")
                            .keySchema(
                                    KeySchemaElement.builder().attributeName("audit_list_partition")
                                            .keyType(KeyType.HASH).build(),
                                    KeySchemaElement.builder().attributeName("audit_list_sort")
                                            .keyType(KeyType.RANGE).build())
                            .projection(Projection.builder()
                                    .projectionType(ProjectionType.INCLUDE)
                                    .nonKeyAttributes(
                                            "source_service", "legal_entity_id", "actor_id", "user_id",
                                            "client_id", "account_id", "action", "outcome", "reason_code",
                                            "occurred_at", "correlation_id")
                                    .build())
                            .build(),
                            GlobalSecondaryIndex.builder()
                                    .indexName("audit-by-source-resource")
                                    .keySchema(
                                            KeySchemaElement.builder().attributeName("source_resource_partition")
                                                    .keyType(KeyType.HASH).build(),
                                            KeySchemaElement.builder().attributeName("source_resource_sort")
                                                    .keyType(KeyType.RANGE).build())
                                    .projection(Projection.builder().projectionType(ProjectionType.ALL).build())
                                    .build())
                    .billingMode(BillingMode.PAY_PER_REQUEST));
            client.waiter().waitUntilTableExists(table -> table.tableName(TABLE));
            return client;
        }
    }

    private static AuditEvent event(UUID eventId, AuditOutcome outcome, UUID actor, UUID target) {
        return event(eventId, outcome, actor, target, NOW);
    }

    private static AuditEvent event(UUID eventId, AuditOutcome outcome, UUID actor, UUID target, Instant occurredAt) {
        return AuditEvent.of(eventId, AuditAction.USER_PROFILE_UPDATED, outcome, actor, target, occurredAt,
                CorrelationId.fresh(),
                AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.FIRST_NAME, "Ada", "Grace"))));
    }

    private Map<String, AttributeValue> storedItem(UUID eventId) {
        return dynamoDb.getItem(get -> get
                .tableName(TABLE)
                .key(Map.of("event_id", AttributeValue.fromS(eventId.toString())))
                .consistentRead(true)).item();
    }

    private void clearTable() {
        dynamoDb.scanPaginator(scan -> scan.tableName(TABLE)).items().forEach(item -> dynamoDb.deleteItem(delete -> delete
                .tableName(TABLE)
                .key(Map.of("event_id", item.get("event_id")))));
    }

    @Test
    void theContextDeliversAuditEventsThroughThisAdapter() {
        assertThat(auditPort).isInstanceOf(DynamoDbAuditAdapter.class);
        assertThat(auditReadPort).isSameAs(auditPort);
    }

    @Test
    void aFirstDeliveryIsAcceptedAndStoredAsSent() {
        AuditEvent event = event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, UUID.randomUUID(), UUID.randomUUID());

        assertThat(auditPort.deliver(event)).isEqualTo(AuditDeliveryOutcome.ACCEPTED);

        Map<String, AttributeValue> item = storedItem(event.eventId());
        assertThat(item.get("action").s()).isEqualTo("USER_PROFILE_UPDATED");
        assertThat(item.get("outcome").s()).isEqualTo("SUCCEEDED");
        assertThat(item.get("actor_id").s()).isEqualTo(event.actorUserId().toString());
        assertThat(item.get("user_id").s()).isEqualTo(event.targetUserId().toString());
        assertThat(item.get("occurred_at").s()).isEqualTo("2026-09-13T02:00:00.123456000Z");
        assertThat(item.get("correlation_id").s()).isEqualTo(event.correlationId().value());
        assertThat(item.get("payload").s()).isEqualTo(event.payload().json());
        assertThat(item.get("content_digest").s())
                .isEqualTo(CanonicalAuditEvent.fromUser(event, "test-legal-entity").contentDigest());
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
        assertThat(item.get("content_digest").s())
                .isEqualTo(CanonicalAuditEvent.fromUser(original, "test-legal-entity").contentDigest());
    }

    @Test
    void aSystemEventWithNoActorOrTargetIsStoredWithoutThoseAttributes() {
        AuditEvent event = event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null);

        assertThat(auditPort.deliver(event)).isEqualTo(AuditDeliveryOutcome.ACCEPTED);

        assertThat(storedItem(event.eventId()).get("actor_id").s()).isEqualTo("SYSTEM");
        assertThat(storedItem(event.eventId())).doesNotContainKey("user_id");
    }

    @Test
    void aMissingTableIsUnavailableSoTheEventStaysRedrivable() {
        AuditProperties absentTable = new AuditProperties("crm-audit-event-absent", audit.region(),
                audit.endpointOverride(), audit.batchSize(), audit.maxAttempts(), audit.retryBackoff(),
                audit.claimTimeout(), audit.pollInterval(), audit.dispatcherEnabled());
        AuditPort misconfigured = new DynamoDbAuditAdapter(dynamoDb, absentTable, OWNER);

        assertThat(misconfigured.deliver(event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null)))
                .isEqualTo(AuditDeliveryOutcome.UNAVAILABLE);
    }

    @Test
    void findsOneAuditEventByItsPrimaryKeyWithoutExposingPayload() {
        AuditEvent event = event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, UUID.randomUUID(), UUID.randomUUID());
        auditPort.deliver(event);

        AuditReadRecord record = auditReadPort.findById(event.eventId()).orElseThrow();

        assertThat(record.eventId()).isEqualTo(event.eventId());
        assertThat(record.action()).isEqualTo(event.action().name());
        assertThat(record.outcome()).isEqualTo(event.outcome());
        assertThat(record.actorId()).isEqualTo(event.actorUserId().toString());
        assertThat(record.userId()).isEqualTo(event.targetUserId());
        assertThat(Arrays.stream(AuditReadRecord.class.getRecordComponents()).map(component -> component.getName()))
                .doesNotContain("payload", "contentDigest", "deliveryStatus", "retryCount");
        assertThat(storedItem(event.eventId())).containsKeys("payload", "content_digest");
    }

    @Test
    void readsALakeEventWithItsDetailsAsTheIngestionLambdaWritesIt() {
        UUID eventId = UUID.randomUUID();
        dynamoDb.putItem(put -> put.tableName(TABLE).item(Map.ofEntries(
                Map.entry("event_id", AttributeValue.fromS(eventId.toString())),
                Map.entry("schema_version", AttributeValue.fromN("1")),
                Map.entry("idempotency_key", AttributeValue.fromS("lake-question:abc123")),
                Map.entry("source_service", AttributeValue.fromS("LAKE_EXPORTER")),
                Map.entry("legal_entity_id", AttributeValue.fromS("sg")),
                Map.entry("action", AttributeValue.fromS("LAKE_QUESTION_ASKED")),
                Map.entry("outcome", AttributeValue.fromS("SUCCEEDED")),
                Map.entry("actor_id", AttributeValue.fromS(UUID.randomUUID().toString())),
                Map.entry("occurred_at", AttributeValue.fromS("2026-11-03T02:00:00.000000000Z")),
                Map.entry("audit_list_partition", AttributeValue.fromS("ALL")),
                Map.entry("audit_list_sort", AttributeValue.fromS("2026-11-03T02:00:00.000000000Z#" + eventId)),
                Map.entry("correlation_id", AttributeValue.fromS("abc123")),
                Map.entry("payload_kind", AttributeValue.fromS("NONE")),
                Map.entry("content_digest", AttributeValue.fromS("0".repeat(64))),
                Map.entry("details", AttributeValue.fromM(Map.of(
                        "answerId", AttributeValue.fromS("abc123"),
                        "tables", AttributeValue.fromS("cases,clients"),
                        "rows", AttributeValue.fromN("14"),
                        "cached", AttributeValue.fromBool(false)))))));

        AuditReadRecord record = auditReadPort.findById(eventId).orElseThrow();

        assertThat(record.sourceService()).isEqualTo(AuditSourceService.LAKE_EXPORTER);
        assertThat(record.action()).isEqualTo("LAKE_QUESTION_ASKED");
        assertThat(record.details()).containsExactly(
                Map.entry("answerId", "abc123"), Map.entry("cached", false), Map.entry("rows", 14L),
                Map.entry("tables", "cases,clients"));
    }

    @Test
    void listsNewestFirstAndUsesLastEvaluatedKeyToReachLaterPageBoundaries() {
        clearTable();
        List<AuditEvent> events = List.of(
                event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null, NOW.minusSeconds(4)),
                event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null, NOW.minusSeconds(3)),
                event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null, NOW.minusSeconds(2)),
                event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null, NOW.minusSeconds(1)),
                event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null, NOW));
        events.forEach(event -> assertThat(auditPort.deliver(event)).isEqualTo(AuditDeliveryOutcome.ACCEPTED));

        var first = auditReadPort.list(PageRequest.of(0, 2));
        var second = auditReadPort.list(PageRequest.of(1, 2));
        var finalPage = auditReadPort.list(PageRequest.of(2, 2));
        var beyondEnd = auditReadPort.list(PageRequest.of(3, 2));

        assertThat(first.map(AuditReadRecord::eventId).getContent())
                .containsExactly(events.get(4).eventId(), events.get(3).eventId());
        assertThat(second.map(AuditReadRecord::eventId).getContent())
                .containsExactly(events.get(2).eventId(), events.get(1).eventId());
        assertThat(finalPage.map(AuditReadRecord::eventId).getContent()).containsExactly(events.get(0).eventId());
        assertThat(beyondEnd.getContent()).isEmpty();
    }

    /** The shape the audit-ingestion Lambda stores for a Case Desk event, with and without an origin. */
    private void putCaseDeskItem(UUID eventId, String action, String origin) {
        Map<String, AttributeValue> item = new java.util.HashMap<>(Map.of(
                "event_id", AttributeValue.fromS(eventId.toString()),
                "source_service", AttributeValue.fromS("CLIENT_REQUEST_CASE_MANAGEMENT"),
                "legal_entity_id", AttributeValue.fromS("sg"),
                "actor_id", AttributeValue.fromS("agent-1"),
                "action", AttributeValue.fromS(action),
                "outcome", AttributeValue.fromS("SUCCEEDED"),
                "occurred_at", AttributeValue.fromS("2026-11-03T02:00:00.000000000Z"),
                "correlation_id", AttributeValue.fromS("case-event:" + eventId),
                "audit_list_partition", AttributeValue.fromS("ALL"),
                "audit_list_sort", AttributeValue.fromS("2026-11-03T02:00:00.000000000Z#" + eventId)));
        item.put("case_id", AttributeValue.fromS(UUID.randomUUID().toString()));
        if (origin != null) {
            item.put("origin", AttributeValue.fromS(origin));
        }
        dynamoDb.putItem(put -> put.tableName(TABLE).item(item));
    }

    @Test
    void readsACaseDeskEventsOriginAndEveryNewActionAsStored() {
        UUID proposed = UUID.randomUUID();
        putCaseDeskItem(proposed, "CASE_CREATED", "AI_PROPOSED");
        UUID edited = UUID.randomUUID();
        putCaseDeskItem(edited, "CASE_EDITED", null);
        UUID downloaded = UUID.randomUUID();
        putCaseDeskItem(downloaded, "CASE_ATTACHMENT_DOWNLOADED", null);

        AuditReadRecord created = auditReadPort.findById(proposed).orElseThrow();
        AuditReadRecord older = auditReadPort.findById(edited).orElseThrow();

        assertThat(created.origin()).isEqualTo("AI_PROPOSED");
        assertThat(created.action()).isEqualTo("CASE_CREATED");
        assertThat(older.action()).isEqualTo("CASE_EDITED");
        assertThat(older.origin()).isNull();
        assertThat(auditReadPort.findById(downloaded).orElseThrow().action()).isEqualTo("CASE_ATTACHMENT_DOWNLOADED");
    }

    @Test
    void aMissingAuditTableFailsClosedForReadOperations() {
        AuditProperties absentTable = new AuditProperties("crm-audit-event-absent", audit.region(),
                audit.endpointOverride(), audit.batchSize(), audit.maxAttempts(), audit.retryBackoff(),
                audit.claimTimeout(), audit.pollInterval(), audit.dispatcherEnabled());
        AuditReadPort misconfigured = new DynamoDbAuditAdapter(dynamoDb, absentTable, OWNER);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> misconfigured.list(PageRequest.of(0, 20)))
                .isInstanceOf(ProblemException.class)
                .hasFieldOrPropertyWithValue("problem", Problem.AUDIT_READ_UNAVAILABLE);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> misconfigured.findById(UUID.randomUUID()))
                .isInstanceOf(ProblemException.class)
                .hasFieldOrPropertyWithValue("problem", Problem.AUDIT_READ_UNAVAILABLE);
    }
}
