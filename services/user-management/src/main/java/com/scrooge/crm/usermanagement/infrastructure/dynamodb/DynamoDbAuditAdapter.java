package com.scrooge.crm.usermanagement.infrastructure.dynamodb;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditSourceService;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditStorePort;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditProperties;
import com.scrooge.crm.usermanagement.infrastructure.config.SharedAuditOwnerProperties;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.SdkBytes;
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
public class DynamoDbAuditAdapter implements AuditPort, AuditReadPort, CanonicalAuditStorePort {

    private static final Logger log = LoggerFactory.getLogger(DynamoDbAuditAdapter.class);

    static final String EVENT_ID = "event_id";
    static final String SCHEMA_VERSION = "schema_version";
    static final String IDEMPOTENCY_KEY = "idempotency_key";
    static final String SOURCE_SERVICE = "source_service";
    static final String LEGAL_ENTITY_ID = "legal_entity_id";
    static final String ACTION = "action";
    static final String OUTCOME = "outcome";
    static final String ACTOR_ID = "actor_id";
    static final String USER_ID = "user_id";
    static final String CLIENT_ID = "client_id";
    static final String ACCOUNT_ID = "account_id";
    // Transaction read events identify the affected transaction in addition to the account.
    static final String TRANSACTION_ID = "transaction_id";
    static final String CASE_ID = "case_id";
    // Written by the audit-ingestion Lambda for Case Desk events that say where they came from, such as AI_PROPOSED.
    static final String ORIGIN = "origin";
    // Written by the audit-ingestion Lambda for sources that record non-personal facts, such as the lake.
    static final String DETAILS = "details";
    static final String REASON_CODE = "reason_code";
    static final String OCCURRED_AT = "occurred_at";
    static final String CORRELATION_ID = "correlation_id";
    static final String PAYLOAD = "payload";
    static final String PAYLOAD_KIND = "payload_kind";
    static final String PAYLOAD_KEY_ID = "payload_key_id";
    static final String PAYLOAD_CIPHERTEXT = "payload_ciphertext";
    static final String CONTENT_DIGEST = "content_digest";
    static final String AUDIT_LIST_PARTITION = "audit_list_partition";
    static final String AUDIT_LIST_SORT = "audit_list_sort";
    static final String AUDIT_LIST_PARTITION_VALUE = "ALL";
    static final String AUDIT_LIST_INDEX = "audit-list-by-occurred-at";
    static final String SOURCE_RESOURCE_PARTITION = "source_resource_partition";
    static final String SOURCE_RESOURCE_SORT = "source_resource_sort";
    static final String SOURCE_RESOURCE_INDEX = "audit-by-source-resource";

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
    private final String clientTableName;
    private final String legalEntityId;

    public DynamoDbAuditAdapter(DynamoDbClient dynamoDb, AuditProperties audit, SharedAuditOwnerProperties owner) {
        this.dynamoDb = dynamoDb;
        this.tableName = audit.tableName();
        this.clientTableName = audit.clientTableName();
        this.legalEntityId = owner.legalEntityId();
    }

    @Override
    public AuditDeliveryOutcome deliver(AuditEvent event) {
        return deliver(CanonicalAuditEvent.fromUser(event, legalEntityId));
    }

    @Override
    public AuditDeliveryOutcome deliver(CanonicalAuditEvent event) {
        String destination = event.sourceService() == AuditSourceService.USER_MANAGEMENT
                ? tableName : clientTableName;
        PutItemRequest request = PutItemRequest.builder()
                .tableName(destination)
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
            return compareWithStored(destination, event.eventId(), event.action(), event.contentDigest(), existing);
        } catch (DynamoDbException rejected) {
            return unavailable(event.eventId(), event.action(), rejected);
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
            if (!tableName.equals(clientTableName)) {
                return listCombined(pageable);
            }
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
            throw new ProblemException(Problem.AUDIT_READ_UNAVAILABLE, unavailable);
        }
    }

    @Override
    public Optional<AuditReadRecord> findById(UUID eventId) {
        try {
            for (String destination : tableName.equals(clientTableName)
                    ? List.of(tableName) : List.of(tableName, clientTableName)) {
                var response = dynamoDb.getItem(GetItemRequest.builder()
                        .tableName(destination)
                        .key(Map.of(EVENT_ID, string(eventId.toString())))
                        .consistentRead(true)
                        .build());
                if (response.hasItem() && !response.item().isEmpty()) {
                    return Optional.of(readRecord(response.item()));
                }
            }
            return Optional.empty();
        } catch (SdkException unavailable) {
            throw new ProblemException(Problem.AUDIT_READ_UNAVAILABLE, unavailable);
        }
    }

    @Override
    public Page<AuditReadRecord> listClient(UUID clientId, String legalEntityId, Pageable pageable) {
        if (pageable.getPageNumber() > MAX_AUDIT_LIST_PAGE) {
            throw new IllegalArgumentException("audit page exceeds the supported depth");
        }
        String partition = resourcePartition(legalEntityId, "CLIENT_MANAGEMENT", clientId);
        try {
            Map<String, AttributeValue> lastEvaluatedKey = null;
            for (int currentPage = 0; currentPage <= pageable.getPageNumber(); currentPage++) {
                var request = QueryRequest.builder()
                        .tableName(clientTableName)
                        .indexName(SOURCE_RESOURCE_INDEX)
                        .keyConditionExpression("#p = :p")
                        .expressionAttributeNames(Map.of("#p", SOURCE_RESOURCE_PARTITION))
                        .expressionAttributeValues(Map.of(":p", string(partition)))
                        .scanIndexForward(false)
                        .limit(pageable.getPageSize());
                if (lastEvaluatedKey != null) {
                    request.exclusiveStartKey(lastEvaluatedKey);
                }
                var response = dynamoDb.query(request.build());
                if (currentPage == pageable.getPageNumber()) {
                    var records = response.items().stream().map(DynamoDbAuditAdapter::readRecord).toList();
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
            throw new ProblemException(Problem.AUDIT_READ_UNAVAILABLE, unavailable);
        }
    }

    /** Merge bounded prefixes so admin paging keeps a global chronological order across stores. */
    private Page<AuditReadRecord> listCombined(Pageable pageable) {
        int end = Math.toIntExact(pageable.getOffset() + pageable.getPageSize());
        int window = Math.addExact(end, 1);
        List<AuditReadRecord> records = new ArrayList<>();
        records.addAll(listPrefix(tableName, window));
        records.addAll(listPrefix(clientTableName, window));
        var ordered = records.stream()
                .distinct()
                .sorted(Comparator.comparing(AuditReadRecord::occurredAt)
                        .thenComparing(record -> record.eventId().toString()).reversed())
                .toList();
        int start = Math.min(Math.toIntExact(pageable.getOffset()), ordered.size());
        int stop = Math.min(end, ordered.size());
        // As with the single-table API, totals are a lower bound until the last page.
        long total = ordered.size() > end ? (long) end + 1 : ordered.size();
        return new PageImpl<>(ordered.subList(start, stop), pageable, total);
    }

    private List<AuditReadRecord> listPrefix(String destination, int limit) {
        List<AuditReadRecord> records = new ArrayList<>();
        Map<String, AttributeValue> cursor = null;
        do {
            var request = QueryRequest.builder()
                    .tableName(destination)
                    .indexName(AUDIT_LIST_INDEX)
                    .keyConditionExpression("#p = :p")
                    .expressionAttributeNames(Map.of("#p", AUDIT_LIST_PARTITION))
                    .expressionAttributeValues(Map.of(":p", string(AUDIT_LIST_PARTITION_VALUE)))
                    .scanIndexForward(false)
                    .limit(Math.min(limit - records.size(), 100));
            if (cursor != null) {
                request.exclusiveStartKey(cursor);
            }
            var response = dynamoDb.query(request.build());
            records.addAll(response.items().stream().map(DynamoDbAuditAdapter::readRecord).toList());
            cursor = response.hasLastEvaluatedKey() ? response.lastEvaluatedKey() : null;
        } while (cursor != null && records.size() < limit);
        return records;
    }

    private static AuditReadRecord readRecord(Map<String, AttributeValue> item) {
        return new AuditReadRecord(
                UUID.fromString(item.get(EVENT_ID).s()),
                com.scrooge.crm.usermanagement.domain.audit.AuditSourceService.valueOf(item.get(SOURCE_SERVICE).s()),
                item.get(LEGAL_ENTITY_ID).s(),
                item.get(ACTOR_ID).s(),
                optionalUuid(item, USER_ID),
                optionalUuid(item, CLIENT_ID),
                optionalUuid(item, ACCOUNT_ID),
                optionalUuid(item, TRANSACTION_ID),
                optionalUuid(item, CASE_ID),
                item.get(ACTION).s(),
                com.scrooge.crm.usermanagement.domain.audit.AuditOutcome.valueOf(item.get(OUTCOME).s()),
                item.containsKey(REASON_CODE) ? item.get(REASON_CODE).s() : null,
                Instant.parse(item.get(OCCURRED_AT).s()),
                item.get(CORRELATION_ID).s(),
                item.containsKey(ORIGIN) ? item.get(ORIGIN).s() : null,
                details(item));
    }

    /** Numbers, true/false and short codes, as the Lambda accepts them; anything else is left out. */
    private static Map<String, Object> details(Map<String, AttributeValue> item) {
        AttributeValue stored = item.get(DETAILS);
        if (stored == null || !stored.hasM()) {
            return Map.of();
        }
        Map<String, Object> details = new TreeMap<>();
        stored.m().forEach((key, value) -> {
            if (value.n() != null) {
                details.put(key, new BigDecimal(value.n()).longValueExact());
            } else if (value.bool() != null) {
                details.put(key, value.bool());
            } else if (value.s() != null) {
                details.put(key, value.s());
            }
        });
        return details;
    }

    private static UUID optionalUuid(Map<String, AttributeValue> item, String name) {
        return item.containsKey(name) ? UUID.fromString(item.get(name).s()) : null;
    }

    private AuditDeliveryOutcome compareWithStored(String destination, UUID eventId, String action, String contentDigest,
            ConditionalCheckFailedException existing) {
        Map<String, AttributeValue> stored = existing.hasItem() ? existing.item() : null;
        if (stored == null) {
            // An endpoint that ignores ReturnValuesOnConditionCheckFailure. The condition already
            // proved a record exists, so read it back rather than guess which case this is.
            try {
                var response = dynamoDb.getItem(GetItemRequest.builder()
                        .tableName(destination)
                        .key(Map.of(EVENT_ID, string(eventId.toString())))
                        .projectionExpression("#digest")
                        .expressionAttributeNames(Map.of("#digest", CONTENT_DIGEST))
                        .consistentRead(true)
                        .build());
                if (!response.hasItem() || response.item().isEmpty()) {
                    // Cannot happen with an append-only store; retrying re-evaluates the condition.
                    log.warn("Audit store reported eventId={} present but returned no record", eventId);
                    return AuditDeliveryOutcome.UNAVAILABLE;
                }
                stored = response.item();
            } catch (SdkException readFailure) {
                log.warn("Audit store read-back failed for eventId={}: {}",
                        eventId, readFailure.getClass().getSimpleName());
                return AuditDeliveryOutcome.UNAVAILABLE;
            }
        }

        AttributeValue storedDigest = stored.get(CONTENT_DIGEST);
        if (storedDigest != null && contentDigest.equals(storedDigest.s())) {
            return AuditDeliveryOutcome.ALREADY_PRESENT;
        }
        // Digests only, never content: the record under investigation stays in the store.
        log.error("Audit store holds different content under eventId={} action={}; refusing to replace it",
                eventId, action);
        return AuditDeliveryOutcome.CONFLICTED;
    }

    private static AuditDeliveryOutcome unavailable(UUID eventId, String action, DynamoDbException rejected) {
        if (rejected.isThrottlingException() || rejected.statusCode() >= 500) {
            log.warn("Audit store transiently refused eventId={} action={}: status={}",
                    eventId, action, rejected.statusCode());
        } else {
            // A missing table, a validation error or a denied permission. Not a content conflict,
            // so not terminal: the record exhausts its attempts, reaches FAILED and raises the
            // alert, and a redrive delivers it once the configuration is repaired.
            log.error("Audit store rejected eventId={} action={}: status={} code={}",
                    eventId, action, rejected.statusCode(),
                    rejected.awsErrorDetails() == null ? null : rejected.awsErrorDetails().errorCode());
        }
        return AuditDeliveryOutcome.UNAVAILABLE;
    }

    static Map<String, AttributeValue> itemOf(CanonicalAuditEvent event) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put(SCHEMA_VERSION, AttributeValue.fromN(String.valueOf(event.schemaVersion())));
        item.put(EVENT_ID, string(event.eventId().toString()));
        item.put(IDEMPOTENCY_KEY, string(event.idempotencyKey()));
        item.put(SOURCE_SERVICE, string(event.sourceService().name()));
        item.put(LEGAL_ENTITY_ID, string(event.legalEntityId()));
        item.put(ACTION, string(event.action()));
        item.put(OUTCOME, string(event.outcome().name()));
        item.put(ACTOR_ID, string(event.actorId()));
        putIfPresent(item, USER_ID, event.userId());
        putIfPresent(item, CLIENT_ID, event.clientId());
        putIfPresent(item, ACCOUNT_ID, event.accountId());
        putIfPresent(item, TRANSACTION_ID, event.transactionId());
        putIfPresent(item, REASON_CODE, event.reasonCode());
        item.put(OCCURRED_AT, string(OCCURRED_AT_FORMAT.format(event.occurredAt())));
        item.put(AUDIT_LIST_PARTITION, string(AUDIT_LIST_PARTITION_VALUE));
        item.put(AUDIT_LIST_SORT, string(OCCURRED_AT_FORMAT.format(event.occurredAt()) + "#" + event.eventId()));
        if (event.clientId() != null) {
            item.put(SOURCE_RESOURCE_PARTITION, string(resourcePartition(
                    event.legalEntityId(), event.sourceService().name(), event.clientId())));
            item.put(SOURCE_RESOURCE_SORT,
                    string(OCCURRED_AT_FORMAT.format(event.occurredAt()) + "#" + event.eventId()));
        }
        item.put(CORRELATION_ID, string(event.correlationId()));
        writePayload(item, event.payload());
        item.put(CONTENT_DIGEST, string(event.contentDigest()));
        return item;
    }

    private static void writePayload(Map<String, AttributeValue> item, CanonicalAuditPayload payload) {
        switch (payload) {
            case CanonicalAuditPayload.None ignored -> item.put(PAYLOAD_KIND, string("NONE"));
            case CanonicalAuditPayload.Sanitized sanitized -> {
                item.put(PAYLOAD_KIND, string("SANITIZED"));
                item.put(PAYLOAD, string(sanitized.json()));
            }
            case CanonicalAuditPayload.Encrypted encrypted -> {
                item.put(PAYLOAD_KIND, string("ENCRYPTED"));
                item.put(PAYLOAD_KEY_ID, string(encrypted.keyId()));
                item.put(PAYLOAD_CIPHERTEXT,
                        AttributeValue.fromB(SdkBytes.fromByteArray(encrypted.ciphertext())));
            }
        }
    }

    private static void putIfPresent(Map<String, AttributeValue> item, String name, UUID value) {
        if (value != null) {
            item.put(name, string(value.toString()));
        }
    }

    private static void putIfPresent(Map<String, AttributeValue> item, String name, String value) {
        if (value != null) {
            item.put(name, string(value));
        }
    }

    private static AttributeValue string(String value) {
        return AttributeValue.fromS(value);
    }

    private static String resourcePartition(String legalEntityId, String source, UUID resourceId) {
        return legalEntityId + '#' + source + '#' + resourceId;
    }
}
