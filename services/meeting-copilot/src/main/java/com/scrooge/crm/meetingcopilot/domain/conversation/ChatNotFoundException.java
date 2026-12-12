package com.scrooge.crm.meetingcopilot.domain.conversation;

import java.util.UUID;

/**
 * No live chat with this ID exists in this meeting: the ID is unknown, belongs to a different meeting, or the chat
 * was deleted. The three look the same to the caller on purpose - answering differently would let an Agent probe
 * for other meetings' chat IDs.
 */
public class ChatNotFoundException extends RuntimeException {

    private final UUID chatId;

    public ChatNotFoundException(UUID chatId) {
        super("no chat in this meeting: " + chatId);
        this.chatId = chatId;
    }

    public UUID chatId() {
        return chatId;
    }
}
