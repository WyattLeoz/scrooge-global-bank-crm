package com.scrooge.crm.meetingcopilot.domain.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Unit coverage for a chat's own rules: titles, renaming, soft delete (no Spring context). */
class MeetingConversationTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private static MeetingConversation newChat() {
        return MeetingConversation.create(UUID.randomUUID(), UUID.randomUUID(), NOW);
    }

    @Test
    void theDefaultChatIsCalledConversationAndAnAdditionalOneNewChat() {
        MeetingConversation defaultChat = MeetingConversation.start(UUID.randomUUID(), UUID.randomUUID(), NOW);
        MeetingConversation extra = newChat();

        assertThat(defaultChat.title()).isEqualTo("Conversation");
        assertThat(defaultChat.isDefault()).isTrue();
        assertThat(extra.title()).isEqualTo("New chat");
        assertThat(extra.isDefault()).isFalse();
        assertThat(extra.isDeleted()).isFalse();
    }

    @Test
    void aShortFirstMessageBecomesTheTitleWithWhitespaceCollapsed() {
        assertThat(MeetingConversation.titleFrom("  Deposit   check\n today ")).isEqualTo("Deposit check today");
        assertThat(MeetingConversation.titleFrom("x".repeat(40))).hasSize(40).doesNotEndWith("…");
    }

    @Test
    void aLongFirstMessageIsCutAtAWordBoundaryAndMarkedAsShortened() {
        String title = MeetingConversation.titleFrom("Can you summarise the recent portfolio activity for this client please?");

        assertThat(title).isEqualTo("Can you summarise the recent portfolio…");
        assertThat(title.length()).isLessThanOrEqualTo(41);
    }

    @Test
    void aLongUnbrokenFirstMessageIsHardCutAtTheLimit() {
        assertThat(MeetingConversation.titleFrom("x".repeat(100))).isEqualTo("x".repeat(40) + "…");
    }

    @Test
    void aTitleIsNeverCutThroughAnEmoji() {
        // 39 letters, then a 2-char emoji straddling the 40-char limit, then more text with no space to cut at.
        String title = MeetingConversation.titleFrom("a".repeat(39) + "😀" + "b".repeat(20));

        assertThat(title).isEqualTo("a".repeat(39) + "…");
    }

    @Test
    void onlyAChatStillCalledNewChatIsTitledFromItsFirstMessage() {
        MeetingConversation fresh = newChat();
        MeetingConversation defaultChat = MeetingConversation.start(UUID.randomUUID(), UUID.randomUUID(), NOW);
        MeetingConversation renamed = newChat();
        renamed.rename("Pension review");

        fresh.titleFromFirstMessage("Deposit check");
        defaultChat.titleFromFirstMessage("Deposit check");
        renamed.titleFromFirstMessage("Deposit check");

        assertThat(fresh.title()).isEqualTo("Deposit check");
        assertThat(defaultChat.title()).as("the default chat keeps its name").isEqualTo("Conversation");
        assertThat(renamed.title()).as("the Agent's own title is never overwritten").isEqualTo("Pension review");
    }

    @Test
    void aBlankFirstMessageLeavesTheChatCalledNewChat() {
        MeetingConversation fresh = newChat();

        fresh.titleFromFirstMessage("   \n ");

        assertThat(fresh.title()).isEqualTo("New chat");
    }

    @Test
    void renameTrimsTheTitleAndRejectsBlankAndTooLongOnes() {
        MeetingConversation chat = newChat();

        chat.rename("  Pension review  ");
        assertThat(chat.title()).isEqualTo("Pension review");
        assertThatThrownBy(() -> chat.rename("   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> chat.rename("x".repeat(81))).isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> chat.rename("x".repeat(80))).doesNotThrowAnyException();
        assertThat(chat.title()).hasSize(80);
    }

    @Test
    void deletingHidesTheChatAndDeletingTwiceIsHarmless() {
        MeetingConversation chat = newChat();

        chat.delete(NOW.plusSeconds(5));
        chat.delete(NOW.plusSeconds(60));

        assertThat(chat.isDeleted()).isTrue();
    }

    @Test
    void activityMovesTheLastMessageTime() {
        MeetingConversation chat = newChat();

        chat.recordActivity(NOW.plusSeconds(90));

        assertThat(chat.lastMessageAt()).isEqualTo(NOW.plusSeconds(90));
        assertThatThrownBy(() -> chat.recordActivity(null)).isInstanceOf(NullPointerException.class);
    }
}
