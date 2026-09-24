package com.scrooge.crm.usermanagement.infrastructure.dynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditSourceService;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditProperties;
import com.scrooge.crm.usermanagement.infrastructure.config.SharedAuditOwnerProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;
import software.amazon.awssdk.services.dynamodb.model.ResourceNotFoundException;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;

/**
 * Request mapping and failure classification for the final audit-store adapter, against a
 * mocked client.
 *
 * <p>Covers what an emulator cannot stage on demand - throttling, a 500, a client timeout, an
 * endpoint that returns no item on a failed condition. Nothing here is evidence that DynamoDB
 * enforces the conditional write; {@code DynamoDbAuditAdapterIT} is.
 */
class DynamoDbAuditAdapterTest {

    private static final String TABLE = "crm_audit_event";
    private static final String LEGAL_ENTITY = "test-legal-entity";
    private static final Instant NOW = Instant.parse("2026-09-13T02:00:00Z");

    private final DynamoDbClient dynamoDb = mock(DynamoDbClient.class);
    private final DynamoDbAuditAdapter adapter = new DynamoDbAuditAdapter(dynamoDb, properties(), owner());

    private static AuditProperties properties() {
        return new AuditProperties(TABLE, "ap-southeast-1", null, 25, 3,
                Duration.ofSeconds(30), Duration.ofMinutes(2), Duration.ofSeconds(5), false);
    }

    private static SharedAuditOwnerProperties owner() {
        return new SharedAuditOwnerProperties(LEGAL_ENTITY, 262_144);
    }

    private static CanonicalAuditEvent canonical(AuditEvent event) {
        return CanonicalAuditEvent.fromUser(event, LEGAL_ENTITY);
    }

    private static AuditEvent event(UUID eventId, AuditOutcome outcome, UUID actor, UUID target) {
        return AuditEvent.of(eventId, AuditAction.USER_PROFILE_UPDATED, outcome, actor, target, NOW,
                new CorrelationId("corr-1"),
                AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.FIRST_NAME, "Ada", "Grace"))));
    }

    private static AuditEvent anEvent() {
        return event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, UUID.randomUUID(), UUID.randomUUID());
    }

    private PutItemRequest sentRequest() {
        ArgumentCaptor<PutItemRequest> captor = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(dynamoDb).putItem(captor.capture());
        return captor.getValue();
    }

    private void putFailsWith(RuntimeException failure) {
        when(dynamoDb.putItem(any(PutItemRequest.class))).thenThrow(failure);
    }

    private static ConditionalCheckFailedException conditionFailedHolding(String digest) {
        return ConditionalCheckFailedException.builder()
                .statusCode(400)
                .item(Map.of(DynamoDbAuditAdapter.CONTENT_DIGEST, AttributeValue.fromS(digest)))
                .build();
    }

    @Nested
    class Request {

        @Test
        void aFirstDeliveryIsAConditionalCreateOnTheEventId() {
            when(dynamoDb.putItem(any(PutItemRequest.class))).thenReturn(PutItemResponse.builder().build());
            AuditEvent event = anEvent();

            assertThat(adapter.deliver(event)).isEqualTo(AuditDeliveryOutcome.ACCEPTED);

            PutItemRequest request = sentRequest();
            assertThat(request.tableName()).isEqualTo(TABLE);
            assertThat(request.conditionExpression()).isEqualTo("attribute_not_exists(#eventId)");
            assertThat(request.expressionAttributeNames()).containsEntry("#eventId", "event_id");
            assertThat(request.returnValuesOnConditionCheckFailure())
                    .isEqualTo(ReturnValuesOnConditionCheckFailure.ALL_OLD);
        }

        @Test
        void theItemCarriesEveryRequiredAuditFieldAndTheCarriedDigest() {
            when(dynamoDb.putItem(any(PutItemRequest.class))).thenReturn(PutItemResponse.builder().build());
            AuditEvent event = anEvent();

            adapter.deliver(event);

            Map<String, AttributeValue> item = sentRequest().item();
            assertThat(item.get("event_id").s()).isEqualTo(event.eventId().toString());
            assertThat(item.get("schema_version").n()).isEqualTo("1");
            assertThat(item.get("source_service").s()).isEqualTo("USER_MANAGEMENT");
            assertThat(item.get("legal_entity_id").s()).isEqualTo(LEGAL_ENTITY);
            assertThat(item.get("action").s()).isEqualTo("USER_PROFILE_UPDATED");
            assertThat(item.get("outcome").s()).isEqualTo("SUCCEEDED");
            assertThat(item.get("actor_id").s()).isEqualTo(event.actorUserId().toString());
            assertThat(item.get("user_id").s()).isEqualTo(event.targetUserId().toString());
            assertThat(item.get("occurred_at").s()).isEqualTo("2026-09-13T02:00:00.000000000Z");
            assertThat(item.get("correlation_id").s()).isEqualTo("corr-1");
            assertThat(item.get("payload").s()).isEqualTo(event.payload().json());
            assertThat(item.get("payload_kind").s()).isEqualTo("SANITIZED");
            assertThat(item.get("content_digest").s()).isEqualTo(canonical(event).contentDigest());
            assertThat(item.get("audit_list_partition").s()).isEqualTo("ALL");
            assertThat(item.get("audit_list_sort").s())
                    .isEqualTo("2026-09-13T02:00:00.000000000Z#" + event.eventId());
            // Retention is project-lifetime: nothing a TTL could key on.
            assertThat(item).containsOnlyKeys("schema_version", "event_id", "idempotency_key",
                    "source_service", "legal_entity_id", "action", "outcome", "actor_id", "user_id",
                    "occurred_at", "correlation_id", "payload_kind", "payload", "content_digest",
                    "audit_list_partition", "audit_list_sort");
        }

        @Test
        void aSystemActorIsExplicitAndAnAbsentTargetIsOmitted() {
            Map<String, AttributeValue> item = DynamoDbAuditAdapter.itemOf(canonical(
                    event(UUID.randomUUID(), AuditOutcome.SUCCEEDED, null, null)));

            assertThat(item.get("actor_id").s()).isEqualTo("SYSTEM");
            assertThat(item).doesNotContainKey("user_id");
        }

        @Test
        void occurrenceTimeHasAFixedWidthSoItSortsChronologically() {
            String onTheSecond = DynamoDbAuditAdapter.OCCURRED_AT_FORMAT.format(NOW);
            String halfASecondLater = DynamoDbAuditAdapter.OCCURRED_AT_FORMAT.format(NOW.plusMillis(500));

            // Instant.toString() would render "...00Z" and "...00.500Z", which sort the wrong way.
            assertThat(onTheSecond).hasSameSizeAs(halfASecondLater);
            assertThat(onTheSecond).isLessThan(halfASecondLater);
        }

        @Test
        void encryptedClientPayloadIsStoredAsExactBinaryAndNeverAsPlaintext() {
            when(dynamoDb.putItem(any(PutItemRequest.class))).thenReturn(PutItemResponse.builder().build());
            byte[] ciphertext = {1, 2, 3, 4};
            UUID clientId = UUID.randomUUID();
            CanonicalAuditEvent event = CanonicalAuditEvent.create(UUID.randomUUID(), "client-key",
                    AuditSourceService.CLIENT_MANAGEMENT, LEGAL_ENTITY, "corr-client", "actor", null,
                    clientId, null, "CLIENT_UPDATED", AuditOutcome.SUCCEEDED, null, NOW,
                    new CanonicalAuditPayload.Encrypted("kms-key", ciphertext));

            adapter.deliver(event);

            Map<String, AttributeValue> item = sentRequest().item();
            assertThat(item.get("payload_kind").s()).isEqualTo("ENCRYPTED");
            assertThat(item.get("payload_key_id").s()).isEqualTo("kms-key");
            assertThat(item.get("payload_ciphertext").b().asByteArray()).containsExactly(ciphertext);
            assertThat(item).doesNotContainKey("payload");
            assertThat(item.get("source_resource_partition").s())
                    .isEqualTo(LEGAL_ENTITY + "#CLIENT_MANAGEMENT#" + clientId);
        }
    }

    @Nested
    class ExistingRecord {

        @Test
        void anIdenticalEventAlreadyStoredIsReportedAsAlreadyPresent() {
            AuditEvent event = anEvent();
            putFailsWith(conditionFailedHolding(canonical(event).contentDigest()));

            assertThat(adapter.deliver(event)).isEqualTo(AuditDeliveryOutcome.ALREADY_PRESENT);
        }

        @Test
        void differentContentUnderTheSameEventIdIsConflictedAndNeverOverwritten() {
            UUID eventId = UUID.randomUUID();
            AuditEvent original = event(eventId, AuditOutcome.SUCCEEDED, null, null);
            AuditEvent impostor = event(eventId, AuditOutcome.DENIED, null, null);
            putFailsWith(conditionFailedHolding(canonical(original).contentDigest()));

            assertThat(adapter.deliver(impostor)).isEqualTo(AuditDeliveryOutcome.CONFLICTED);
            // The single conditional put is the only write attempted.
            verify(dynamoDb).putItem(any(PutItemRequest.class));
        }

        @Test
        void aStoredRecordWithoutADigestIsConflicted() {
            putFailsWith(ConditionalCheckFailedException.builder()
                    .statusCode(400)
                    .item(Map.of(DynamoDbAuditAdapter.EVENT_ID, AttributeValue.fromS("x")))
                    .build());

            assertThat(adapter.deliver(anEvent())).isEqualTo(AuditDeliveryOutcome.CONFLICTED);
        }

        @Test
        void theStoredDigestIsReadBackConsistentlyWhenTheFailureCarriesNoItem() {
            AuditEvent event = anEvent();
            putFailsWith(ConditionalCheckFailedException.builder().statusCode(400).build());
            when(dynamoDb.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder()
                    .item(Map.of(DynamoDbAuditAdapter.CONTENT_DIGEST,
                            AttributeValue.fromS(canonical(event).contentDigest())))
                    .build());

            assertThat(adapter.deliver(event)).isEqualTo(AuditDeliveryOutcome.ALREADY_PRESENT);

            ArgumentCaptor<GetItemRequest> captor = ArgumentCaptor.forClass(GetItemRequest.class);
            verify(dynamoDb).getItem(captor.capture());
            assertThat(captor.getValue().consistentRead()).isTrue();
        }

        @Test
        void aFailedReadBackIsUnavailableRatherThanAGuess() {
            putFailsWith(ConditionalCheckFailedException.builder().statusCode(400).build());
            when(dynamoDb.getItem(any(GetItemRequest.class))).thenThrow(SdkClientException.create("reset"));

            assertThat(adapter.deliver(anEvent())).isEqualTo(AuditDeliveryOutcome.UNAVAILABLE);
        }
    }

    @Nested
    class Failure {

        @Test
        void throttlingIsUnavailable() {
            putFailsWith(DynamoDbException.builder()
                    .statusCode(400)
                    .awsErrorDetails(AwsErrorDetails.builder().errorCode("ThrottlingException").build())
                    .build());

            assertThat(adapter.deliver(anEvent())).isEqualTo(AuditDeliveryOutcome.UNAVAILABLE);
        }

        @Test
        void aServerErrorIsUnavailable() {
            putFailsWith(DynamoDbException.builder().statusCode(500).build());

            assertThat(adapter.deliver(anEvent())).isEqualTo(AuditDeliveryOutcome.UNAVAILABLE);
        }

        @Test
        void aClientTimeoutIsUnavailable() {
            putFailsWith(ApiCallTimeoutException.create(3_000L));

            assertThat(adapter.deliver(anEvent())).isEqualTo(AuditDeliveryOutcome.UNAVAILABLE);
        }

        @Test
        void anUnreachableEndpointIsUnavailable() {
            putFailsWith(SdkClientException.create("connection refused"));

            assertThat(adapter.deliver(anEvent())).isEqualTo(AuditDeliveryOutcome.UNAVAILABLE);
        }

        @Test
        void aMissingTableIsUnavailableNotConflicted() {
            // A misconfiguration must stay redrivable. CONFLICTED is terminal and would strand
            // an event that was never in conflict with anything.
            putFailsWith(ResourceNotFoundException.builder().statusCode(400).build());

            assertThat(adapter.deliver(anEvent())).isEqualTo(AuditDeliveryOutcome.UNAVAILABLE);
            verify(dynamoDb, never()).getItem(any(GetItemRequest.class));
        }
    }

    @Test
    void refusesAPagePastTheBoundedDynamoTraversalDepthBeforeCallingTheStore() {
        assertThat(org.assertj.core.api.Assertions.catchThrowable(
                        () -> adapter.list(PageRequest.of(DynamoDbAuditAdapter.MAX_AUDIT_LIST_PAGE + 1, 20))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("audit page exceeds the supported depth");
        verify(dynamoDb, never()).query(any(QueryRequest.class));
    }

    @Test
    void filteredClientReadUsesTheSourceLegalEntityAndClientIndex() {
        when(dynamoDb.query(any(QueryRequest.class)))
                .thenReturn(QueryResponse.builder().items(List.of()).build());
        UUID clientId = UUID.randomUUID();

        adapter.listClient(clientId, LEGAL_ENTITY, PageRequest.of(0, 20));

        ArgumentCaptor<QueryRequest> request = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamoDb).query(request.capture());
        assertThat(request.getValue().indexName()).isEqualTo("audit-by-source-resource");
        assertThat(request.getValue().expressionAttributeValues().get(":p").s())
                .isEqualTo(LEGAL_ENTITY + "#CLIENT_MANAGEMENT#" + clientId);
        assertThat(request.getValue().scanIndexForward()).isFalse();
    }
}
