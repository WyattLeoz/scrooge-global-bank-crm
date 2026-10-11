package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * One document's readiness, as shown in a meeting's detail view. {@code createdAt} and the source chat are what
 * tell two documents of the same kind and version apart. {@code sourceChatId} / {@code sourceChatTitle} are null
 * for a document saved before chats were recorded; the title is still given when the chat has since been deleted.
 */
public record DocumentReadinessResponse(
        UUID documentId, DocumentKind kind, DocumentStatus status, int version,
        Instant createdAt, UUID sourceChatId, String sourceChatTitle) {

    public static DocumentReadinessResponse from(GeneratedDocument document, Map<UUID, String> chatTitles) {
        UUID chatId = document.sourceChatId().orElse(null);
        return new DocumentReadinessResponse(
                document.id(), document.kind(), document.status(), document.version(),
                document.createdAt(), chatId, chatId == null ? null : chatTitles.get(chatId));
    }
}
