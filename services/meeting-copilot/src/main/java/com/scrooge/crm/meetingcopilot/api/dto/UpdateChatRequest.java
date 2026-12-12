package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.conversation.MeetingConversation;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Renames a chat ({@code title}) and/or deletes it ({@code archived: true}). Both are optional, but at least one
 * must be present. {@code archived} can only ever be {@code true}: deleting is one-way - there is no restore, so
 * {@code archived: false} is refused rather than quietly ignored.
 */
public record UpdateChatRequest(
        @Size(max = MeetingConversation.MAX_TITLE_LENGTH) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String title,
        @AssertTrue(message = "can only be true - a deleted chat cannot be restored") Boolean archived) {

    /** At least one thing to do. Named like a bean property so Jakarta Validation picks it up on a record. */
    @AssertTrue(message = "title or archived is required")
    public boolean isAnyChangeRequested() {
        return title != null || archived != null;
    }
}
