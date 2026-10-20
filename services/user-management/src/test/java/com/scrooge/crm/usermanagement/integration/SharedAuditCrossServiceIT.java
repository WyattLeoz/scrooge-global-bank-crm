package com.scrooge.crm.usermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.usermanagement.api.AuditIngestionController;
import com.scrooge.crm.usermanagement.api.dto.IngestAuditEventRequest;
import com.scrooge.crm.usermanagement.domain.audit.AuditIngestionConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditSourceService;
import com.scrooge.crm.usermanagement.domain.audit.ClientAuditReadService;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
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
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.GlobalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.Projection;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import tools.jackson.databind.ObjectMapper;

/**
 * Cross-service gate: the byte-identical producer fixtures shared with Account Management and
 * Client Management go through the real ingestion controller, service and DynamoDB adapter into
 * a DynamoDB emulator, and are read back through the combined and filtered views. HTTP security
 * for the same routes is covered by SecurityConfigTest; AWS behaviour remains AWS-only evidence.
 */
@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "crm.audit-owner.legal-entity-id=SG"})
@Import(SharedAuditCrossServiceIT.EmulatorConfiguration.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class SharedAuditCrossServiceIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static final LocalStackContainer LOCALSTACK =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:4.9.2")).withServices("dynamodb");

    private static final String TABLE = "crm-shared-audit-it";
    private static final Path CONTRACTS = Path.of("src/test/resources/contracts/audit");
    private static final UUID CLIENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private final AuditIngestionController ingestion;
    private final AuditReadPort reads;
    private final ClientAuditReadService clientReads;
    private final ObjectMapper json;

    SharedAuditCrossServiceIT(AuditIngestionController ingestion, AuditReadPort reads,
            ClientAuditReadService clientReads, ObjectMapper json) {
        this.ingestion = ingestion;
        this.reads = reads;
        this.clientReads = clientReads;
        this.json = json;
    }

    @DynamicPropertySource
    static void auditStore(DynamicPropertyRegistry registry) {
        registry.add("crm.audit.table-name", () -> TABLE);
        registry.add("crm.audit.region", LOCALSTACK::getRegion);
        registry.add("crm.audit.endpoint-override", () -> LOCALSTACK.getEndpoint().toString());
    }

    @Test
    void producerEventsAppearOnceReplaysConvergeAndConflictsPreserveTheOriginal() throws IOException {
        IngestAuditEventRequest account = fixture("account-created.json");
        IngestAuditEventRequest client = fixture("client-updated.json");
        IngestAuditEventRequest consolidatedAccount = fixture("consolidated-account-created.json");

        assertThat(ingestion.ingest(CallingService.ACCOUNT_SERVICE, account).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        assertThat(ingestion.ingest(CallingService.CLIENT_SERVICE, client).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        assertThat(ingestion.ingest(CallingService.CLIENT_SERVICE, consolidatedAccount).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        assertThat(ingestion.ingest(CallingService.ACCOUNT_SERVICE, account).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(ingestion.ingest(CallingService.CLIENT_SERVICE, client).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(ingestion.ingest(CallingService.CLIENT_SERVICE, consolidatedAccount).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        IngestAuditEventRequest tampered = new IngestAuditEventRequest(account.schemaVersion(), account.eventId(),
                account.idempotencyKey(), account.legalEntityId(), "different-correlation", account.actorId(),
                account.userId(), account.clientId(), account.accountId(), account.transactionId(),
                account.action(), account.outcome(), account.reasonCode(), account.occurredAt(),
                account.encryptedPayload());
        assertThatThrownBy(() -> ingestion.ingest(CallingService.ACCOUNT_SERVICE, tampered))
                .isInstanceOf(AuditIngestionConflictException.class);

        List<AuditReadRecord> combined = reads.list(PageRequest.of(0, 20)).getContent();
        assertThat(combined).extracting(AuditReadRecord::eventId)
                .containsExactlyInAnyOrder(account.eventId(), client.eventId(), consolidatedAccount.eventId());
        assertThat(reads.findById(account.eventId())).get()
                .satisfies(stored -> {
                    assertThat(stored.sourceService()).isEqualTo(AuditSourceService.ACCOUNT_MANAGEMENT);
                    assertThat(stored.correlationId()).isEqualTo(account.correlationId());
                    assertThat(stored.accountId()).isEqualTo(account.accountId());
                });
        assertThat(reads.findById(client.eventId())).get()
                .extracting(AuditReadRecord::sourceService).isEqualTo(AuditSourceService.CLIENT_MANAGEMENT);
        assertThat(reads.findById(consolidatedAccount.eventId())).get()
                .satisfies(stored -> {
                    assertThat(stored.sourceService()).isEqualTo(AuditSourceService.CLIENT_MANAGEMENT);
                    assertThat(stored.accountId()).isEqualTo(consolidatedAccount.accountId());
                    assertThat(stored.action()).isEqualTo("ACCOUNT_CREATED");
                });

        var activity = clientReads.list(CallingService.CLIENT_SERVICE, CLIENT_ID, 0, 20).getContent();
        assertThat(activity).extracting(AuditReadRecord::eventId, AuditReadRecord::action)
                .containsExactlyInAnyOrder(
                    org.assertj.core.groups.Tuple.tuple(client.eventId(), "CLIENT_UPDATED"),
                    org.assertj.core.groups.Tuple.tuple(consolidatedAccount.eventId(), "ACCOUNT_CREATED"));
    }

    private IngestAuditEventRequest fixture(String name) throws IOException {
        return json.readValue(Files.readString(CONTRACTS.resolve(name)), IngestAuditEventRequest.class);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class EmulatorConfiguration {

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
}
