package com.scrooge.crm.usermanagement.infrastructure.dynamodb;

import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditProperties;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;

/**
 * Delivers audit events to the final, immutable DynamoDB audit store.
 *
 * <p>One conditional {@code PutItem} per event, keyed on the event ID. The condition is what
 * makes the store append-only from this service's side: a second write under an existing ID
 * fails instead of replacing the record, and the adapter then compares content digests to tell
 * an identical retry, which is already delivered, from a different event, which must never be
 * written. There is no update or delete path here, and no TTL attribute - final audit records
 * are retained for the project lifetime.
 *
 * <p>Never throws a provider exception. {@link AuditPort} reports failure by return value, so
 * every SDK failure becomes {@link AuditDeliveryOutcome#UNAVAILABLE} and the outbox spends one
 * attempt from its confirmed budget of three. The client is built with retries disabled, so one
 * call here is exactly one attempt.
 *
 * <p>Indexes for administrator paging and search belong to the audit-read work (UM-022) and the
 * table definition to infrastructure as code (UM-024). {@code occurred_at} is written at a fixed
 * width now so that a later sort key over it needs no data rewrite.
 */
@Component
public class DynamoDbAuditAdapter implements AuditPort, AuditReadPort {

    private static final Logger log = LoggerFactory.getLogger(DynamoDbAuditAdapter.class);

    static final String EVENT_ID = "event_id";
    static final String ACTION = "action";
    static final String OUTCOME = "outcome";
    static final String ACTOR_USER_ID = "actor_user_id";
    static final String TARGET_USER_ID = "target_user_id";
    static final String OCCURRED_AT = "occurred_at";
    static final String CORRELATION_ID = "correlation_id";
    static final String PAYLOAD = "payload";
    static final String CONTENT_DIGEST = "content_digest";
    static final String AUDIT_LIST_PARTITION = "audit_list_partition";
    static final String AUDIT_LIST_SORT = "audit_list_sort";
    static final String AUDIT_LIST_PARTITION_VALUE = "ALL";
    static final String AUDIT_LIST_INDEX = "audit-list-by-occurred-at";

    /**
     * Page-number navigation has no DynamoDB continuation-token equivalent. A request for page
     * {@code n} must walk the preceding {@code n} result windows, so retain a strict ceiling on
     * that otherwise unbounded read-and-discard work.
     */
    static final int MAX_AUDIT_LIST_PAGE = 100;

    /**
     * Refuses to write over any existing record under the same event ID. An attribute-name
     * placeholder rather than the bare name, so the expression cannot collide with a DynamoDB
     * reserved word if an attribute is ever renamed.
     */
    static final String CREATE_ONLY_CONDITION = "attribute_not_exists(#eventId)";

    /**
     * Always nine fraction digits. {@link Instant#toString()} drops trailing zero fractions, so
     * {@code ...:00Z} would sort after {@code ...:00.5Z} as a string; a fixed width keeps
     * lexical order chronological.
     */
    static final DateTimeFormatter OCCURRED_AT_FORMAT = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd'T'HH:mm:ss")
            .appendFraction(ChronoField.NANO_OF_SECOND, 9, 9, true)
            .appendLiteral('Z')
            .toFormatter()
            .withZone(ZoneOffset.UTC);

    private final DynamoDbClient dynamoDb;
    private final String tableName;

    public DynamoDbAuditAdapter(DynamoDbClient dynamoDb, AuditProperties audit) {
        this.dynamoDb = dynamoDb;
        this.tableName = audit.tableName();
    }

    @Override
    public AuditDeliveryOutcome deliver(AuditEvent event) {
        PutItemRequest request = PutItemRequest.builder()
                .tableName(tableName)
                .item(itemOf(event))
                .conditionExpression(CREATE_ONLY_CONDITION)
                .expressionAttributeNames(Map.of("#eventId", EVENT_ID))
                // Saves a second round trip to learn what already holds the ID.
                .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)
                .build();
        try {
            dynamoDb.putItem(request);
            return AuditDeliveryOutcome.ACCEPTED;
        } catch (ConditionalCheckFailedException existing) {
            return compareWithStored(event, existing);
        } catch (DynamoDbException rejected) {
            return unavailable(event, rejected);
        } catch (SdkException unreachable) {
            log.warn("Audit store unreachable for eventId={} action={}: {}",
                    event.eventId(), event.action(), unreachable.getClass().getSimpleName());
            return AuditDeliveryOutcome.UNAVAILABLE;
        }
    }

    @Override
    public Page<AuditReadRecord> list(Pageable pageable) {
        if (pageable.getPageNumber() > MAX_AUDIT_LIST_PAGE) {
            throw new IllegalArgumentException("audit page exceeds the supported depth");
        }
        try {
            Map<String, AttributeValue> lastEvaluatedKey = null;
            for (int currentPage = 0; currentPage <= pageable.getPageNumber(); currentPage++) {
                var request = QueryRequest.builder()
                        .tableName(tableName)
                        .indexName(AUDIT_LIST_INDEX)
                        .keyConditionExpression("#p = :p")
                        .expressionAttributeNames(Map.of("#p", AUDIT_LIST_PARTITION))
                        .expressionAttributeValues(Map.of(":p", string(AUDIT_LIST_PARTITION_VALUE)))
                        .scanIndexForward(false)
                        .limit(pageable.getPageSize());
                if (lastEvaluatedKey != null) {
                    request.exclusiveStartKey(lastEvaluatedKey);
                }

                var response = dynamoDb.query(request.build());
                if (currentPage == pageable.getPageNumber()) {
                    var records = response.items().stream().map(DynamoDbAuditAdapter::readRecord).toList();
                    // DynamoDB cannot give an exact index total without another unbounded walk.
                    // This is exact at the last page; otherwise the extra item preserves Spring's
                    // hasNext() semantics while exposing only the lower bound known to this read.
                    long knownTotal = pageable.getOffset() + records.size()
                            + (response.hasLastEvaluatedKey() ? 1 : 0);
                    return new PageImpl<>(records, pageable, knownTotal);
                }
                if (!response.hasLastEvaluatedKey()) {
                    return new PageImpl<>(java.util.List.of(), pageable, pageable.getOffset());
                }
                lastEvaluatedKey = response.lastEvaluatedKey();
            }
            throw new IllegalStateException("unreachable audit page traversal state");
        } catch (SdkException unavailable) {
            throw new IllegalStateException("audit store unavailable", unavailable);
        }
    }

    @Override
    public Optional<AuditReadRecord> findById(UUID eventId) {
        try {
            var response = dynamoDb.getItem(GetItemRequest.builder()
                    .tableName(tableName)
                    .key(Map.of(EVENT_ID, string(eventId.toString())))
                    .consistentRead(true)
                    .build());
            return response.hasItem() ? Optional.of(readRecord(response.item())) : Optional.empty();
        } catch (SdkException unavailable) {
            throw new IllegalStateException("audit store unavailable", unavailable);
        }
    }

    private static AuditReadRecord readRecord(Map<String, AttributeValue> item) {
        return new AuditReadRecord(
                UUID.fromString(item.get(EVENT_ID).s()),
                com.scrooge.crm.usermanagement.domain.audit.AuditAction.valueOf(item.get(ACTION).s()),
                com.scrooge.crm.usermanagement.domain.audit.AuditOutcome.valueOf(item.get(OUTCOME).s()),
                item.containsKey(ACTOR_USER_ID) ? UUID.fromString(item.get(ACTOR_USER_ID).s()) : null,
                item.containsKey(TARGET_USER_ID) ? UUID.fromString(item.get(TARGET_USER_ID).s()) : null,
                Instant.parse(item.get(OCCURRED_AT).s()),
                new com.scrooge.crm.usermanagement.domain.CorrelationId(item.get(CORRELATION_ID).s()));
    }

    private AuditDeliveryOutcome compareWithStored(AuditEvent event, ConditionalCheckFailedException existing) {
        Map<String, AttributeValue> stored = existing.hasItem() ? existing.item() : null;
        if (stored == null) {
            // An endpoint that ignores ReturnValuesOnConditionCheckFailure. The condition already
            // proved a record exists, so read it back rather than guess which case this is.
            try {
                var response = dynamoDb.getItem(GetItemRequest.builder()
                        .tableName(tableName)
                        .key(Map.of(EVENT_ID, string(event.eventId().toString())))
                        .projectionExpression("#digest")
                        .expressionAttributeNames(Map.of("#digest", CONTENT_DIGEST))
                        .consistentRead(true)
                        .build());
                if (!response.hasItem() || response.item().isEmpty()) {
                    // Cannot happen with an append-only store; retrying re-evaluates the condition.
                    log.warn("Audit store reported eventId={} present but returned no record", event.eventId());
                    return AuditDeliveryOutcome.UNAVAILABLE;
                }
                stored = response.item();
            } catch (SdkException readFailure) {
                log.warn("Audit store read-back failed for eventId={}: {}",
                        event.eventId(), readFailure.getClass().getSimpleName());
                return AuditDeliveryOutcome.UNAVAILABLE;
            }
        }

        AttributeValue storedDigest = stored.get(CONTENT_DIGEST);
        if (storedDigest != null && event.contentDigest().equals(storedDigest.s())) {
            return AuditDeliveryOutcome.ALREADY_PRESENT;
        }
        // Digests only, never content: the record under investigation stays in the store.
        log.error("Audit store holds different content under eventId={} action={}; refusing to replace it",
                event.eventId(), event.action());
        return AuditDeliveryOutcome.CONFLICTED;
    }

    private static AuditDeliveryOutcome unavailable(AuditEvent event, DynamoDbException rejected) {
        if (rejected.isThrottlingException() || rejected.statusCode() >= 500) {
            log.warn("Audit store transiently refused eventId={} action={}: status={}",
                    event.eventId(), event.action(), rejected.statusCode());
        } else {
            // A missing table, a validation error or a denied permission. Not a content conflict,
            // so not terminal: the record exhausts its attempts, reaches FAILED and raises the
            // alert, and a redrive delivers it once the configuration is repaired.
            log.error("Audit store rejected eventId={} action={}: status={} code={}",
                    event.eventId(), event.action(), rejected.statusCode(),
                    rejected.awsErrorDetails() == null ? null : rejected.awsErrorDetails().errorCode());
        }
        return AuditDeliveryOutcome.UNAVAILABLE;
    }

    static Map<String, AttributeValue> itemOf(AuditEvent event) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put(EVENT_ID, string(event.eventId().toString()));
        item.put(ACTION, string(event.action().name()));
        item.put(OUTCOME, string(event.outcome().name()));
        // Absent rather than "null": a system-originated event has no actor, and an event that
        // concerns no single user has no target.
        putIfPresent(item, ACTOR_USER_ID, event.actorUserId());
        putIfPresent(item, TARGET_USER_ID, event.targetUserId());
        item.put(OCCURRED_AT, string(OCCURRED_AT_FORMAT.format(event.occurredAt())));
        item.put(AUDIT_LIST_PARTITION, string(AUDIT_LIST_PARTITION_VALUE));
        item.put(AUDIT_LIST_SORT, string(OCCURRED_AT_FORMAT.format(event.occurredAt()) + "#" + event.eventId()));
        item.put(CORRELATION_ID, string(event.correlationId().value()));
        // Already sanitised by construction: AuditPayload can only be built from AuditField values.
        item.put(PAYLOAD, string(event.payload().json()));
        item.put(CONTENT_DIGEST, string(event.contentDigest()));
        return item;
    }

    private static void putIfPresent(Map<String, AttributeValue> item, String name, UUID value) {
        if (value != null) {
            item.put(name, string(value.toString()));
        }
    }

    private static AttributeValue string(String value) {
        return AttributeValue.fromS(value);
    }
}
