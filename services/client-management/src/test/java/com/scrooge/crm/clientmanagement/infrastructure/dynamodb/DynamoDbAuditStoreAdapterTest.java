package com.scrooge.crm.clientmanagement.infrastructure.dynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.AuditAction;
import com.scrooge.crm.clientmanagement.domain.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.domain.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.EncryptedPayload;
import com.scrooge.crm.clientmanagement.infrastructure.config.DynamoDbProperties;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.ProvisionedThroughputExceededException;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;

class DynamoDbAuditStoreAdapterTest {

    private final DynamoDbClient dynamoDbClient = mock(DynamoDbClient.class);
    private final DynamoDbProperties properties = new DynamoDbProperties(
        "ap-southeast-1",
        null,
        "crm-audit-events-test",
        3,
        1000,
        50
    );

    private DynamoDbAuditStoreAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new DynamoDbAuditStoreAdapter(dynamoDbClient, properties);
    }

    @Test
    void storeAuditEvent_buildsExpectedPutItemRequestWithTamperResistance() {
        UUID eventId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Instant now = Instant.parse("2026-09-18T10:00:00Z");
        byte[] ciphertext = "cipher-bytes".getBytes(StandardCharsets.UTF_8);

        AuditEvent event = new AuditEvent(
            eventId,
            "dedup-1",
            "corr-1",
            "SG-TEST-ENTITY",
            "agent-1",
            clientId,
            AuditAction.CREATE,
            AuditOutcome.SUCCESS,
            now,
            new EncryptedPayload("key-v1", ciphertext)
        );

        adapter.store(event);

        ArgumentCaptor<PutItemRequest> captor = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(dynamoDbClient).putItem(captor.capture());
        PutItemRequest request = captor.getValue();

        assertThat(request.tableName()).isEqualTo("crm-audit-events-test");
        assertThat(request.conditionExpression()).isEqualTo("attribute_not_exists(event_id)");

        Map<String, AttributeValue> item = request.item();
        assertThat(item.get("legal_entity_id").s()).isEqualTo("SG-TEST-ENTITY");
        assertThat(item.get("event_id").s()).isEqualTo(eventId.toString());
        assertThat(item.get("record_type").s()).isEqualTo("BUSINESS_AUDIT");
        assertThat(item.get("deduplication_key").s()).isEqualTo("dedup-1");
        assertThat(item.get("correlation_id").s()).isEqualTo("corr-1");
        assertThat(item.get("actor_id").s()).isEqualTo("agent-1");
        assertThat(item.get("client_id").s()).isEqualTo(clientId.toString());
        assertThat(item.get("action").s()).isEqualTo("CREATE");
        assertThat(item.get("outcome").s()).isEqualTo("SUCCESS");
        assertThat(item.get("occurred_at").s()).isEqualTo("2026-09-18T10:00:00Z");
        assertThat(item.get("encryption_key_id").s()).isEqualTo("key-v1");
        assertThat(item.get("encrypted_change_data").b().asByteArray()).isEqualTo(ciphertext);

        // Zero raw PII in unencrypted audit item
        assertThat(item.keySet()).doesNotContain("firstName", "lastName", "email", "phoneNumber", "address");
    }

    @Test
    void storeAuthorizationAuditEvent_buildsExpectedPutItemRequest() {
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.parse("2026-09-18T10:00:00Z");

        AuthorizationAuditEvent event = new AuthorizationAuditEvent(
            eventId,
            "dedup-auth-1",
            "corr-auth-1",
            "SG-TEST-ENTITY",
            "agent-ref-1",
            AuthorizationAuditOutcome.DENIED,
            "USER_INACTIVE",
            now
        );

        adapter.store(event);

        ArgumentCaptor<PutItemRequest> captor = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(dynamoDbClient).putItem(captor.capture());
        PutItemRequest request = captor.getValue();

        assertThat(request.tableName()).isEqualTo("crm-audit-events-test");
        assertThat(request.conditionExpression()).isEqualTo("attribute_not_exists(event_id)");

        Map<String, AttributeValue> item = request.item();
        assertThat(item.get("legal_entity_id").s()).isEqualTo("SG-TEST-ENTITY");
        assertThat(item.get("event_id").s()).isEqualTo(eventId.toString());
        assertThat(item.get("record_type").s()).isEqualTo("AUTHORIZATION_AUDIT");
        assertThat(item.get("deduplication_key").s()).isEqualTo("dedup-auth-1");
        assertThat(item.get("correlation_id").s()).isEqualTo("corr-auth-1");
        assertThat(item.get("actor_reference").s()).isEqualTo("agent-ref-1");
        assertThat(item.get("outcome").s()).isEqualTo("DENIED");
        assertThat(item.get("reason").s()).isEqualTo("USER_INACTIVE");
        assertThat(item.get("occurred_at").s()).isEqualTo("2026-09-18T10:00:00Z");
    }

    @Test
    void store_duplicateDelivery_conditionalCheckFailedIsHandledGracefullyAsIdempotentSuccess() {
        when(dynamoDbClient.putItem(any(PutItemRequest.class)))
            .thenThrow(ConditionalCheckFailedException.builder().message("Item already exists").build());

        AuditEvent event = new AuditEvent(
            UUID.randomUUID(),
            "dedup-dup",
            "corr-dup",
            "SG-TEST-ENTITY",
            "agent-1",
            UUID.randomUUID(),
            AuditAction.DELETE,
            AuditOutcome.SUCCESS,
            Instant.now(),
            new EncryptedPayload("key-v1", "bytes".getBytes(StandardCharsets.UTF_8))
        );

        assertThatCode(() -> adapter.store(event)).doesNotThrowAnyException();
    }

    @Test
    void store_dynamoError_wrappedInAuditStoreException() {
        when(dynamoDbClient.putItem(any(PutItemRequest.class)))
            .thenThrow(ProvisionedThroughputExceededException.builder().message("Throttled").build());

        AuditEvent event = new AuditEvent(
            UUID.randomUUID(),
            "dedup-err",
            "corr-err",
            "SG-TEST-ENTITY",
            "agent-1",
            UUID.randomUUID(),
            AuditAction.UPDATE,
            AuditOutcome.SUCCESS,
            Instant.now(),
            new EncryptedPayload("key-v1", "bytes".getBytes(StandardCharsets.UTF_8))
        );

        assertThatThrownBy(() -> adapter.store(event))
            .isInstanceOf(AuditStoreException.class)
            .hasMessageContaining("Throttled");
    }

    @Test
    void findClientActivity_returnsSafeSummariesSortedDescendingWithPagination() {
        UUID clientId = UUID.randomUUID();
        UUID event1Id = UUID.randomUUID();
        UUID event2Id = UUID.randomUUID();
        Instant time1 = Instant.parse("2026-09-18T10:00:00Z");
        Instant time2 = Instant.parse("2026-09-18T11:00:00Z");

        Map<String, AttributeValue> item1 = Map.of(
            "legal_entity_id", AttributeValue.fromS("SG-TEST-ENTITY"),
            "event_id", AttributeValue.fromS(event1Id.toString()),
            "client_id", AttributeValue.fromS(clientId.toString()),
            "record_type", AttributeValue.fromS("BUSINESS_AUDIT"),
            "actor_id", AttributeValue.fromS("agent-1"),
            "action", AttributeValue.fromS("CREATE"),
            "outcome", AttributeValue.fromS("SUCCESS"),
            "occurred_at", AttributeValue.fromS(time1.toString()),
            "correlation_id", AttributeValue.fromS("corr-1")
        );

        Map<String, AttributeValue> item2 = Map.of(
            "legal_entity_id", AttributeValue.fromS("SG-TEST-ENTITY"),
            "event_id", AttributeValue.fromS(event2Id.toString()),
            "client_id", AttributeValue.fromS(clientId.toString()),
            "record_type", AttributeValue.fromS("BUSINESS_AUDIT"),
            "actor_id", AttributeValue.fromS("agent-1"),
            "action", AttributeValue.fromS("UPDATE"),
            "outcome", AttributeValue.fromS("SUCCESS"),
            "occurred_at", AttributeValue.fromS(time2.toString()),
            "correlation_id", AttributeValue.fromS("corr-2")
        );

        QueryResponse queryResponse = QueryResponse.builder()
            .items(List.of(item1, item2))
            .build();

        when(dynamoDbClient.query(any(QueryRequest.class))).thenReturn(queryResponse);

        // Request page 0, size 1
        Page<com.scrooge.crm.clientmanagement.domain.ClientActivitySummary> page =
            adapter.findClientActivity("SG-TEST-ENTITY", clientId, org.springframework.data.domain.PageRequest.of(0, 1));

        ArgumentCaptor<QueryRequest> captor = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamoDbClient).query(captor.capture());
        QueryRequest capturedRequest = captor.getValue();

        assertThat(capturedRequest.tableName()).isEqualTo("crm-audit-events-test");
        assertThat(capturedRequest.keyConditionExpression()).isEqualTo("#entity = :entityId");
        assertThat(capturedRequest.filterExpression()).isEqualTo("#client = :clientId AND #recType = :recType");
        assertThat(capturedRequest.expressionAttributeValues().get(":entityId").s()).isEqualTo("SG-TEST-ENTITY");
        assertThat(capturedRequest.expressionAttributeValues().get(":clientId").s()).isEqualTo(clientId.toString());
        assertThat(capturedRequest.expressionAttributeValues().get(":recType").s()).isEqualTo("BUSINESS_AUDIT");

        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getTotalPages()).isEqualTo(2);
        assertThat(page.getContent()).hasSize(1);

        // Sorted descending: item2 (time2 = 11:00) should be first
        var firstItem = page.getContent().get(0);
        assertThat(firstItem.eventId()).isEqualTo(event2Id);
        assertThat(firstItem.action()).isEqualTo(AuditAction.UPDATE);
        assertThat(firstItem.occurredAt()).isEqualTo(time2);
    }

    @Test
    void findClientActivity_outOfBoundsPage_returnsEmptyContentWithCorrectTotal() {
        UUID clientId = UUID.randomUUID();
        Map<String, AttributeValue> item = Map.of(
            "legal_entity_id", AttributeValue.fromS("SG-TEST-ENTITY"),
            "event_id", AttributeValue.fromS(UUID.randomUUID().toString()),
            "client_id", AttributeValue.fromS(clientId.toString()),
            "record_type", AttributeValue.fromS("BUSINESS_AUDIT"),
            "actor_id", AttributeValue.fromS("agent-1"),
            "action", AttributeValue.fromS("CREATE"),
            "outcome", AttributeValue.fromS("SUCCESS"),
            "occurred_at", AttributeValue.fromS(Instant.now().toString())
        );

        when(dynamoDbClient.query(any(QueryRequest.class)))
            .thenReturn(QueryResponse.builder().items(List.of(item)).build());

        Page<com.scrooge.crm.clientmanagement.domain.ClientActivitySummary> page =
            adapter.findClientActivity("SG-TEST-ENTITY", clientId, org.springframework.data.domain.PageRequest.of(5, 10));

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent()).isEmpty();
    }

    @Test
    void findClientActivity_dynamoError_wrappedInAuditStoreException() {
        when(dynamoDbClient.query(any(QueryRequest.class)))
            .thenThrow(ProvisionedThroughputExceededException.builder().message("Throttled query").build());

        assertThatThrownBy(() -> adapter.findClientActivity("SG-TEST-ENTITY", UUID.randomUUID(), org.springframework.data.domain.PageRequest.of(0, 10)))
            .isInstanceOf(AuditStoreException.class)
            .hasMessageContaining("Throttled query");
    }
}
