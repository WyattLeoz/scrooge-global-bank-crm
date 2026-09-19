package com.scrooge.crm.clientmanagement.infrastructure.dynamodb;

import com.scrooge.crm.clientmanagement.domain.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.AuditStorePort;
import com.scrooge.crm.clientmanagement.domain.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.infrastructure.config.DynamoDbProperties;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

@Component
public class DynamoDbAuditStoreAdapter implements AuditStorePort {

    private static final Logger log = LoggerFactory.getLogger(DynamoDbAuditStoreAdapter.class);

    private final DynamoDbClient dynamoDbClient;
    private final DynamoDbProperties properties;

    public DynamoDbAuditStoreAdapter(DynamoDbClient dynamoDbClient, DynamoDbProperties properties) {
        this.dynamoDbClient = dynamoDbClient;
        this.properties = properties;
    }

    @Override
    public void store(AuditEvent event) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put("legal_entity_id", AttributeValue.fromS(event.legalEntityId()));
        item.put("event_id", AttributeValue.fromS(event.eventId().toString()));
        item.put("record_type", AttributeValue.fromS("BUSINESS_AUDIT"));
        item.put("deduplication_key", AttributeValue.fromS(event.deduplicationKey()));
        item.put("correlation_id", AttributeValue.fromS(event.correlationId()));
        item.put("actor_id", AttributeValue.fromS(event.actorId()));
        item.put("client_id", AttributeValue.fromS(event.clientId().toString()));
        item.put("action", AttributeValue.fromS(event.action().name()));
        item.put("outcome", AttributeValue.fromS(event.outcome().name()));
        item.put("occurred_at", AttributeValue.fromS(event.occurredAt().toString()));
        item.put("encryption_key_id", AttributeValue.fromS(event.changeData().keyId()));
        item.put("encrypted_change_data", AttributeValue.fromB(SdkBytes.fromByteArray(event.changeData().ciphertext())));

        putWithCondition(item, event.eventId().toString());
    }

    @Override
    public void store(AuthorizationAuditEvent event) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put("legal_entity_id", AttributeValue.fromS(event.legalEntityId()));
        item.put("event_id", AttributeValue.fromS(event.eventId().toString()));
        item.put("record_type", AttributeValue.fromS("AUTHORIZATION_AUDIT"));
        item.put("deduplication_key", AttributeValue.fromS(event.deduplicationKey()));
        item.put("correlation_id", AttributeValue.fromS(event.correlationId()));
        item.put("actor_reference", AttributeValue.fromS(event.actorReference()));
        item.put("outcome", AttributeValue.fromS(event.outcome().name()));
        item.put("reason", AttributeValue.fromS(event.reason()));
        item.put("occurred_at", AttributeValue.fromS(event.occurredAt().toString()));

        putWithCondition(item, event.eventId().toString());
    }

    private void putWithCondition(Map<String, AttributeValue> item, String eventId) {
        PutItemRequest request = PutItemRequest.builder()
            .tableName(properties.auditTableName())
            .item(item)
            .conditionExpression("attribute_not_exists(event_id)")
            .build();

        try {
            dynamoDbClient.putItem(request);
            log.debug("Successfully stored audit event {} in DynamoDB table {}", eventId, properties.auditTableName());
        } catch (ConditionalCheckFailedException e) {
            log.info("Audit event {} already exists in DynamoDB; idempotent write accepted", eventId);
        } catch (SdkException e) {
            log.error("Failed to store audit event {} in DynamoDB table {}: {}", eventId, properties.auditTableName(), e.getMessage());
            throw new AuditStoreException("Failed to write audit record to DynamoDB: " + e.getMessage(), e);
        }
    }
}
