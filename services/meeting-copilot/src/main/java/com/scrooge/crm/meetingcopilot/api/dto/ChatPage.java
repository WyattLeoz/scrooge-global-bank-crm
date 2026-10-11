package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService.ChatSummary;
import java.util.List;

/** Never a bare array. A meeting's chats are few enough to return in full, most recently active first. */
public record ChatPage(List<ChatResponse> items) {

    public static ChatPage from(List<ChatSummary> summaries) {
        return new ChatPage(summaries.stream().map(ChatResponse::from).toList());
    }
}
