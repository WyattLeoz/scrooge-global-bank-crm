package com.scrooge.crm.usermanagement.infrastructure.dynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditSourceService;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditPayload;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditProperties;
import com.scrooge.crm.usermanagement.infrastructure.config.SharedAuditOwnerProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.data.domain.PageRequest;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;

class SeparateAuditTablesTest {
    private static final String USERS = "user-audit";
    private static final String CLIENTS = "client-audit";
    private static final UUID CLIENT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Instant NOW = Instant.parse("2026-10-19T00:00:00Z");
    private final DynamoDbClient db = mock(DynamoDbClient.class);
    private final DynamoDbAuditAdapter adapter = new DynamoDbAuditAdapter(db, properties(CLIENTS),
            new SharedAuditOwnerProperties("SG", 262_144));

    private static AuditProperties properties(String clientTable) {
        return new AuditProperties(USERS, "ap-southeast-1", null, 25, 3,
                Duration.ofSeconds(30), Duration.ofMinutes(2), Duration.ofSeconds(5), false, clientTable);
    }

    private static CanonicalAuditEvent event(AuditSourceService source, int seconds) {
        return CanonicalAuditEvent.create(UUID.randomUUID(), "key-" + seconds, source, "SG", "corr", "actor",
                null, source == AuditSourceService.USER_MANAGEMENT ? null : CLIENT, null,
                source == AuditSourceService.USER_MANAGEMENT ? "USER_PROFILE_UPDATED" : "CLIENT_UPDATED",
                AuditOutcome.SUCCEEDED, null, NOW.plusSeconds(seconds),
                source == AuditSourceService.USER_MANAGEMENT
                        ? new CanonicalAuditPayload.Sanitized("{}") : CanonicalAuditPayload.none());
    }

    private static Map<String, AttributeValue> item(AuditSourceService source, int seconds) {
        return DynamoDbAuditAdapter.itemOf(event(source, seconds));
    }

    @Test
    void userAndClientWritesUseTheirConfiguredTables() {
        when(db.putItem(any(PutItemRequest.class))).thenReturn(PutItemResponse.builder().build());
        assertThat(adapter.deliver(event(AuditSourceService.USER_MANAGEMENT, 1))).isEqualTo(AuditDeliveryOutcome.ACCEPTED);
        assertThat(adapter.deliver(event(AuditSourceService.CLIENT_MANAGEMENT, 2))).isEqualTo(AuditDeliveryOutcome.ACCEPTED);
        var requests = ArgumentCaptor.forClass(PutItemRequest.class);
        org.mockito.Mockito.verify(db, org.mockito.Mockito.times(2)).putItem(requests.capture());
        assertThat(requests.getAllValues()).extracting(PutItemRequest::tableName).containsExactly(USERS, CLIENTS);
    }

    @Test
    void clientRetryDigestReadUsesTheSameClientTable() {
        var event = event(AuditSourceService.CLIENT_MANAGEMENT, 1);
        when(db.putItem(any(PutItemRequest.class))).thenThrow(ConditionalCheckFailedException.builder().build());
        when(db.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder()
                .item(Map.of("content_digest", AttributeValue.fromS(event.contentDigest()))).build());
        assertThat(adapter.deliver(event)).isEqualTo(AuditDeliveryOutcome.ALREADY_PRESENT);
        var request = ArgumentCaptor.forClass(GetItemRequest.class);
        verify(db).getItem(request.capture());
        assertThat(request.getValue().tableName()).isEqualTo(CLIENTS);
    }

    @Test
    void clientActivityQueriesOnlyTheClientTableAndItsScopedIndex() {
        when(db.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().items(List.of()).build());
        adapter.listClient(CLIENT, "SG", PageRequest.of(0, 10));
        var request = ArgumentCaptor.forClass(QueryRequest.class);
        verify(db).query(request.capture());
        assertThat(request.getValue().tableName()).isEqualTo(CLIENTS);
        assertThat(request.getValue().indexName()).isEqualTo("audit-by-source-resource");
        assertThat(request.getValue().expressionAttributeValues().get(":p").s())
                .isEqualTo("SG#CLIENT_MANAGEMENT#" + CLIENT);
    }

    @Test
    void adminPagesMergeBothTablesInDescendingTimeOrder() {
        when(db.query(any(QueryRequest.class))).thenAnswer(invocation -> {
            QueryRequest request = invocation.getArgument(0);
            return QueryResponse.builder().items(request.tableName().equals(USERS)
                    ? List.of(item(AuditSourceService.USER_MANAGEMENT, 4), item(AuditSourceService.USER_MANAGEMENT, 2))
                    : List.of(item(AuditSourceService.CLIENT_MANAGEMENT, 3), item(AuditSourceService.CLIENT_MANAGEMENT, 1)))
                    .build();
        });
        var first = adapter.list(PageRequest.of(0, 2));
        assertThat(first.getContent()).extracting(record -> record.occurredAt())
                .containsExactly(NOW.plusSeconds(4), NOW.plusSeconds(3));
        assertThat(first.hasNext()).isTrue();
        var second = adapter.list(PageRequest.of(1, 2));
        assertThat(second.getContent()).extracting(record -> record.occurredAt())
                .containsExactly(NOW.plusSeconds(2), NOW.plusSeconds(1));
        assertThat(second.hasNext()).isFalse();
    }

    @Test
    void mergedAdminReadDoesNotHideAnUnavailableClientStore() {
        when(db.query(any(QueryRequest.class))).thenAnswer(invocation -> {
            QueryRequest request = invocation.getArgument(0);
            if (request.tableName().equals(CLIENTS)) {
                throw SdkClientException.create("unavailable");
            }
            return QueryResponse.builder().items(List.of()).build();
        });
        assertThatThrownBy(() -> adapter.list(PageRequest.of(0, 10)))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.AUDIT_READ_UNAVAILABLE);
    }

    @Test
    void mergedAdminReadFollowsEachTablesContinuationKey() {
        var newer = item(AuditSourceService.USER_MANAGEMENT, 4);
        var older = item(AuditSourceService.USER_MANAGEMENT, 2);
        var client = item(AuditSourceService.CLIENT_MANAGEMENT, 3);
        var cursor = Map.of("event_id", AttributeValue.fromS("cursor"));
        when(db.query(any(QueryRequest.class))).thenAnswer(invocation -> {
            QueryRequest request = invocation.getArgument(0);
            if (request.tableName().equals(CLIENTS)) {
                return QueryResponse.builder().items(List.of(client)).build();
            }
            return request.exclusiveStartKey().isEmpty()
                    ? QueryResponse.builder().items(List.of(newer)).lastEvaluatedKey(cursor).build()
                    : QueryResponse.builder().items(List.of(older)).build();
        });
        var result = adapter.list(PageRequest.of(1, 2));
        assertThat(result.getContent()).extracting(record -> record.occurredAt())
                .containsExactly(NOW.plusSeconds(2));
        assertThat(result.hasNext()).isFalse();
    }

    @Test
    void adminEventDetailCanResolveClientEvents() {
        var event = event(AuditSourceService.CLIENT_MANAGEMENT, 1);
        when(db.getItem(any(GetItemRequest.class))).thenAnswer(invocation -> {
            GetItemRequest request = invocation.getArgument(0);
            return GetItemResponse.builder().item(request.tableName().equals(CLIENTS)
                    ? DynamoDbAuditAdapter.itemOf(event) : Map.of()).build();
        });
        assertThat(adapter.findById(event.eventId())).get().extracting(record -> record.sourceService())
                .isEqualTo(AuditSourceService.CLIENT_MANAGEMENT);
    }

    @Test
    void configurationBindsTheSeparateClientTableAndRetainsSingleTableDefaults() {
        var values = new java.util.HashMap<String, Object>(Map.of(
                "crm.audit.table-name", USERS, "crm.audit.client-table-name", CLIENTS,
                "crm.audit.region", "ap-southeast-1", "crm.audit.batch-size", 25,
                "crm.audit.max-attempts", 3, "crm.audit.retry-backoff", "30s",
                "crm.audit.claim-timeout", "2m", "crm.audit.poll-interval", "5s"));
        var bound = new Binder(new MapConfigurationPropertySource(values))
                .bind("crm.audit", Bindable.of(AuditProperties.class)).get();
        assertThat(bound.clientTableName()).isEqualTo(CLIENTS);
        values.remove("crm.audit.client-table-name");
        var defaults = new Binder(new MapConfigurationPropertySource(values))
                .bind("crm.audit", Bindable.of(AuditProperties.class)).get();
        assertThat(defaults.clientTableName()).isEqualTo(USERS);
    }
}
