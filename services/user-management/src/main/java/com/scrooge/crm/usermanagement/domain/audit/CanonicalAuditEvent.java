package com.scrooge.crm.usermanagement.domain.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** One immutable event in the shared audit store. */
public record CanonicalAuditEvent(
        int schemaVersion,
        UUID eventId,
        String idempotencyKey,
        AuditSourceService sourceService,
        String legalEntityId,
        String correlationId,
        String actorId,
        UUID userId,
        UUID clientId,
        UUID accountId,
        String action,
        AuditOutcome outcome,
        String reasonCode,
        Instant occurredAt,
        CanonicalAuditPayload payload,
        String contentDigest) {

    public static final int CURRENT_SCHEMA_VERSION = 1;
    public static final int DIGEST_LENGTH = 64;
    private static final String SEPARATOR = String.valueOf((char) 0x1f);
    private static final Pattern ACTION = Pattern.compile("[A-Z][A-Z0-9_]{2,79}");
    private static final Pattern REASON = Pattern.compile("[A-Z][A-Z0-9_]{1,79}");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private static final Set<String> ACCOUNT_ACTIONS = Set.of(
            "ACCOUNT_CREATED", "ACCOUNT_READ", "ACCOUNTS_LISTED", "ACCOUNT_DELETED");
    private static final Set<String> CLIENT_ACTIONS = Set.of(
            "CLIENT_CREATED", "CLIENT_READ", "CLIENT_UPDATED", "CLIENT_DELETED", "CLIENT_VERIFIED",
            "CLIENT_AUTHORIZATION_CHECKED");

    public CanonicalAuditEvent {
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported audit schema version");
        }
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(sourceService, "sourceService must not be null");
        requireText(idempotencyKey, "idempotencyKey", 128);
        requireText(legalEntityId, "legalEntityId", 64);
        requireText(correlationId, "correlationId", 128);
        requireText(actorId, "actorId", 128);
        requireText(action, "action", 80);
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        Objects.requireNonNull(payload, "payload must not be null");
        if (!ACTION.matcher(action).matches()) {
            throw new IllegalArgumentException("action must be an uppercase enum-style code");
        }
        if (reasonCode != null && !REASON.matcher(reasonCode).matches()) {
            throw new IllegalArgumentException("reasonCode must be an uppercase enum-style code");
        }
        validateSource(sourceService, action, clientId, accountId, payload);
        if (contentDigest == null || !DIGEST.matcher(contentDigest).matches()) {
            throw new IllegalArgumentException("contentDigest must be a 64-character hex digest");
        }
    }

    public static CanonicalAuditEvent create(
            UUID eventId,
            String idempotencyKey,
            AuditSourceService sourceService,
            String legalEntityId,
            String correlationId,
            String actorId,
            UUID userId,
            UUID clientId,
            UUID accountId,
            String action,
            AuditOutcome outcome,
            String reasonCode,
            Instant occurredAt,
            CanonicalAuditPayload payload) {
        String digest = digest(eventId, idempotencyKey, sourceService, legalEntityId, correlationId, actorId,
                userId, clientId, accountId, action, outcome, reasonCode, occurredAt, payload);
        return new CanonicalAuditEvent(CURRENT_SCHEMA_VERSION, eventId, idempotencyKey, sourceService,
                legalEntityId, correlationId, actorId, userId, clientId, accountId, action, outcome,
                reasonCode, occurredAt, payload, digest);
    }

    public static CanonicalAuditEvent fromUser(AuditEvent event, String legalEntityId) {
        String actor = event.actorUserId() == null ? "SYSTEM" : event.actorUserId().toString();
        return create(event.eventId(), event.eventId().toString(), AuditSourceService.USER_MANAGEMENT,
                legalEntityId, event.correlationId().value(), actor, event.targetUserId(), null, null,
                event.action().name(), event.outcome(), null, event.occurredAt(),
                new CanonicalAuditPayload.Sanitized(event.payload().json()));
    }

    private static void validateSource(AuditSourceService source, String action, UUID clientId, UUID accountId,
            CanonicalAuditPayload payload) {
        switch (source) {
            case USER_MANAGEMENT -> {
                try {
                    AuditAction.valueOf(action);
                } catch (IllegalArgumentException unknown) {
                    throw new IllegalArgumentException("unknown User Management audit action", unknown);
                }
                if (!(payload instanceof CanonicalAuditPayload.Sanitized)) {
                    throw new IllegalArgumentException("User Management events require a sanitized payload");
                }
                if (clientId != null || accountId != null) {
                    throw new IllegalArgumentException("User Management events cannot identify Client resources");
                }
            }
            case ACCOUNT_MANAGEMENT -> {
                if (!ACCOUNT_ACTIONS.contains(action)) {
                    throw new IllegalArgumentException("unknown Account Management audit action");
                }
                if (clientId == null || (!"ACCOUNTS_LISTED".equals(action) && accountId == null)) {
                    throw new IllegalArgumentException("Account Management action lacks its resource identifiers");
                }
                if (!(payload instanceof CanonicalAuditPayload.None)) {
                    throw new IllegalArgumentException("Account Management events do not accept a payload");
                }
            }
            case CLIENT_MANAGEMENT -> {
                if (!CLIENT_ACTIONS.contains(action)) {
                    throw new IllegalArgumentException("unknown Client Management audit action");
                }
                if (!"CLIENT_AUTHORIZATION_CHECKED".equals(action) && clientId == null) {
                    throw new IllegalArgumentException("Client Management action lacks a client identifier");
                }
                if (!(payload instanceof CanonicalAuditPayload.None)
                        && !(payload instanceof CanonicalAuditPayload.Encrypted)) {
                    throw new IllegalArgumentException("Client Management accepts only encrypted payloads");
                }
                if (accountId != null) {
                    throw new IllegalArgumentException("Client Management events cannot identify Account resources");
                }
            }
        }
    }

    private static String digest(UUID eventId, String idempotencyKey, AuditSourceService sourceService,
            String legalEntityId, String correlationId, String actorId, UUID userId, UUID clientId,
            UUID accountId, String action, AuditOutcome outcome, String reasonCode, Instant occurredAt,
            CanonicalAuditPayload payload) {
        String canonical = String.join(SEPARATOR,
                String.valueOf(CURRENT_SCHEMA_VERSION), String.valueOf(eventId), String.valueOf(idempotencyKey),
                String.valueOf(sourceService), String.valueOf(legalEntityId), String.valueOf(correlationId),
                String.valueOf(actorId), String.valueOf(userId), String.valueOf(clientId),
                String.valueOf(accountId), String.valueOf(action), String.valueOf(outcome),
                String.valueOf(reasonCode), String.valueOf(occurredAt), payload.digestValue());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static void requireText(String value, String field, int maximumLength) {
        if (value == null || value.isBlank() || value.length() > maximumLength) {
            throw new IllegalArgumentException(field + " must contain 1 to " + maximumLength + " characters");
        }
    }
}
