package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scrooge.crm.clientmanagement.domain.importing.CoreBankingException;
import com.scrooge.crm.clientmanagement.domain.importing.CoreBankingFailureCategory;
import com.scrooge.crm.clientmanagement.domain.account.IsoCurrency;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePage;
import com.scrooge.crm.clientmanagement.domain.importing.SourceChangePort;
import com.scrooge.crm.clientmanagement.domain.importing.SourceRecordRejection;
import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionMoney;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import com.scrooge.crm.clientmanagement.infrastructure.config.CoreBankingProperties;
import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * Reads one bounded page of the core-banking change stream over HTTPS with an OAuth 2.0
 * client-credentials machine identity. The request is exactly
 * {@code GET /transactions/changes?limit={pageSize}[&cursor={opaqueCursor}]}: the first request omits
 * the cursor and every cursor is passed through verbatim as an opaque value.
 *
 * <p>
 * The response content type and envelope shape are validated before any record is surfaced. Record
 * fields are validated individually: a valid record is returned as a {@link SourceTransaction} and
 * an invalid record becomes sanitized {@link SourceRecordRejection} evidence, so one bad record never
 * blocks the rest of the page. Envelope corruption, unsupported media types, authentication
 * failures, timeouts, and source unavailability raise {@link CoreBankingException} so the caller
 * fails the page without advancing the committed cursor.
 *
 * <p>
 * OAuth tokens, client secrets, transaction amounts, descriptions, and raw payloads are never logged
 * or attached to an exception.
 */
@Component
public class SimulatorChangesAdapter implements SourceChangePort {

    static final String CLIENT_REGISTRATION_ID = "core-banking-changes";
    static final String MACHINE_PRINCIPAL = "client-management-import";
    static final String CHANGES_PATH = "/transactions/changes";

    // A dedicated reader for the change-stream envelope. Kept local so the adapter does not depend on
    // whichever Jackson generation the application exposes as a bean.
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestClient restClient;
    private final CoreBankingProperties properties;

    public SimulatorChangesAdapter(RestClient coreBankingRestClient, CoreBankingProperties properties) {
        this.restClient = coreBankingRestClient;
        this.properties = properties;
    }

    @Override
    public SourceChangePage fetchPage(String cursor) {
        ResponseEntity<String> response;
        try {
            response = restClient.get()
                .uri(uri -> {
                    var builder = uri.path(CHANGES_PATH).queryParam("limit", properties.pageSize());
                    if (cursor != null && !cursor.isBlank()) {
                        builder.queryParam("cursor", cursor);
                    }
                    return builder.build();
                })
                .attributes(clientRegistrationId(CLIENT_REGISTRATION_ID))
                .attributes(principal(MACHINE_PRINCIPAL))
                .retrieve()
                // Classify error statuses ourselves so no default Spring exception leaks a body.
                .onStatus(HttpStatusCode::isError,
                    (request, errorResponse) -> {
                        throw classifyStatus(errorResponse.getStatusCode().value());
                    })
                .toEntity(String.class);
        } catch (ResourceAccessException transport) {
            throw classifyTransport(transport);
        } catch (OAuth2AuthorizationException oauth) {
            throw new CoreBankingException(CoreBankingFailureCategory.OAUTH_FAILURE,
                "Could not obtain the core banking machine token", oauth);
        }

        return parse(response);
    }

    private SourceChangePage parse(ResponseEntity<String> response) {
        classifyMediaType(response.getHeaders().getContentType());

        String body = response.getBody();
        if (body == null || body.isBlank()) {
            throw malformed("Core banking response body is empty");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception invalidJson) {
            throw new CoreBankingException(CoreBankingFailureCategory.MALFORMED_ENVELOPE,
                "Core banking response is not valid JSON", invalidJson);
        }
        if (root == null || !root.isObject()) {
            throw malformed("Core banking response envelope is not an object");
        }

        JsonNode items = root.get("items");
        if (items == null || !items.isArray()) {
            throw malformed("Core banking response is missing an ordered items array");
        }
        JsonNode hasMore = root.get("hasMore");
        if (hasMore == null || !hasMore.isBoolean()) {
            throw malformed("Core banking response is missing the hasMore indicator");
        }
        if (items.size() > properties.pageSize()) {
            throw malformed("Core banking response exceeded the requested page size");
        }

        String nextCursor = null;
        JsonNode nextCursorNode = root.get("nextCursor");
        if (nextCursorNode != null && !nextCursorNode.isNull()) {
            if (!nextCursorNode.isTextual()) {
                throw malformed("Core banking response nextCursor must be an opaque string");
            }
            nextCursor = nextCursorNode.asText();
        }

        List<SourceTransaction> transactions = new ArrayList<>();
        List<SourceRecordRejection> rejections = new ArrayList<>();
        for (JsonNode item : items) {
            if (item == null || !item.isObject()) {
                rejections.add(new SourceRecordRejection(null, TransactionRejectionReason.MISSING_REQUIRED_FIELD,
                    "source record is not a JSON object"));
                continue;
            }
            SourceTransaction transaction = toTransaction(item);
            if (transaction == null) {
                rejections.add(toRejection(item));
            } else {
                transactions.add(transaction);
            }
        }
        return new SourceChangePage(transactions, rejections, nextCursor, hasMore.asBoolean());
    }

    /**
     * Validates one record. Returns the mapped transaction when accepted, or {@code null} when the
     * record must be rejected; the caller derives the sanitized rejection from {@link #rejectReason}.
     */
    private SourceTransaction toTransaction(JsonNode item) {
        return rejectReason(item) == null ? map(item) : null;
    }

    private SourceRecordRejection toRejection(JsonNode item) {
        TransactionRejectionReason reason = rejectReason(item);
        return new SourceRecordRejection(recordKey(item), reason, sanitizedDetail(reason));
    }

    private TransactionRejectionReason rejectReason(JsonNode item) {
        if (text(item, "bankTransactionId") == null) {
            return TransactionRejectionReason.MISSING_REQUIRED_FIELD;
        }
        if (uuid(item, "clientId") == null) {
            return TransactionRejectionReason.MISSING_REQUIRED_FIELD;
        }
        if (uuid(item, "accountId") == null) {
            return TransactionRejectionReason.MISSING_REQUIRED_FIELD;
        }
        String legalEntityId = text(item, "legalEntityId");
        if (legalEntityId == null) {
            return TransactionRejectionReason.MISSING_REQUIRED_FIELD;
        }
        if (!properties.legalEntityId().equals(legalEntityId)) {
            return TransactionRejectionReason.LEGAL_ENTITY_MISMATCH;
        }
        if (enumValue(item, "type", TransactionType.class) == null) {
            return TransactionRejectionReason.INVALID_ENUM_VALUE;
        }
        if (!validMoney(item.get("amount"))) {
            return TransactionRejectionReason.INVALID_MONEY;
        }
        if (!validCurrency(item.get("currency"))) {
            return TransactionRejectionReason.INVALID_CURRENCY;
        }
        if (instant(item.get("occurredAt")) == null) {
            return TransactionRejectionReason.MISSING_REQUIRED_FIELD;
        }
        if (instant(item.get("sourceUpdatedAt")) == null) {
            return TransactionRejectionReason.MISSING_REQUIRED_FIELD;
        }
        if (enumValue(item, "status", TransactionStatus.class) == null) {
            return TransactionRejectionReason.INVALID_ENUM_VALUE;
        }
        return null;
    }

    private SourceTransaction map(JsonNode item) {
        return new SourceTransaction(
            properties.sourceSystem(),
            text(item, "bankTransactionId"),
            uuid(item, "clientId"),
            uuid(item, "accountId"),
            text(item, "legalEntityId"),
            enumValue(item, "type", TransactionType.class),
            amount(item.get("amount")),
            text(item, "currency"),
            instant(item.get("occurredAt")),
            enumValue(item, "status", TransactionStatus.class),
            instant(item.get("sourceUpdatedAt"))
        );
    }

    /**
     * A fixed, neutral detail for a rejection category. It never echoes a field name, value, amount,
     * or any part of the source payload.
     */
    private static String sanitizedDetail(TransactionRejectionReason reason) {
        return switch (reason) {
            case LEGAL_ENTITY_MISMATCH -> "record belongs to a different legal entity";
            case INVALID_ENUM_VALUE -> "record carries an unsupported coded value";
            case INVALID_MONEY -> "record value is not a positive fixed-precision number";
            case INVALID_CURRENCY -> "record currency code is not ISO 4217";
            default -> "record is missing a required field";
        };
    }

    private static String recordKey(JsonNode item) {
        return text(item, "bankTransactionId");
    }

    private static String text(JsonNode item, String field) {
        JsonNode node = item.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            return null;
        }
        return node.asText();
    }

    private static UUID uuid(JsonNode item, String field) {
        String value = text(item, field);
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static <E extends Enum<E>> E enumValue(JsonNode item, String field, Class<E> type) {
        String value = text(item, field);
        if (value == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    private static Instant instant(JsonNode node) {
        if (node == null || node.isNull() || !node.isTextual()) {
            return null;
        }
        try {
            return Instant.parse(node.asText());
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    private static boolean validMoney(JsonNode node) {
        BigDecimal value = amount(node);
        if (value == null) {
            return false;
        }
        try {
            TransactionMoney.of(value);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static BigDecimal amount(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isTextual()) {
            try {
                return new BigDecimal(node.asText());
            } catch (NumberFormatException invalid) {
                return null;
            }
        }
        return null;
    }

    private static boolean validCurrency(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return false;
        }
        try {
            IsoCurrency.of(node.asText());
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static CoreBankingException classifyStatus(int status) {
        if (status == 401 || status == 403) {
            return new CoreBankingException(CoreBankingFailureCategory.OAUTH_FAILURE,
                "Core banking rejected the machine identity");
        }
        if (status == 429 || status >= 500) {
            return new CoreBankingException(CoreBankingFailureCategory.UNAVAILABLE,
                "Core banking source is temporarily unavailable");
        }
        return new CoreBankingException(CoreBankingFailureCategory.REQUEST_REJECTED,
            "Core banking rejected the change-stream request");
    }

    private void classifyMediaType(MediaType contentType) {
        if (contentType == null || contentType.getSubtype() == null
            || !"json".equalsIgnoreCase(contentType.getSubtype())) {
            throw new CoreBankingException(CoreBankingFailureCategory.UNSUPPORTED_MEDIA_TYPE,
                "Core banking response is not a JSON media type");
        }
    }

    private static CoreBankingException classifyTransport(ResourceAccessException transport) {
        if (isTimeout(transport)) {
            return new CoreBankingException(CoreBankingFailureCategory.TIMEOUT,
                "Core banking request timed out", transport);
        }
        return new CoreBankingException(CoreBankingFailureCategory.UNAVAILABLE,
            "Core banking source is unreachable", transport);
    }

    private static boolean isTimeout(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof SocketTimeoutException
                || current instanceof java.net.http.HttpTimeoutException
                || current instanceof java.util.concurrent.TimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static CoreBankingException malformed(String message) {
        return new CoreBankingException(CoreBankingFailureCategory.MALFORMED_ENVELOPE, message);
    }
}
