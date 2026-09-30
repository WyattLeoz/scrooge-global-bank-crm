package com.scrooge.crm.meetingcopilot.infrastructure.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.meetingcopilot.domain.conversation.ChatRequest;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatTurnResult;
import com.scrooge.crm.meetingcopilot.domain.conversation.ToolCall;
import com.scrooge.crm.meetingcopilot.domain.conversation.ToolInvocation;
import com.scrooge.crm.meetingcopilot.domain.conversation.ToolRound;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The stub's behaviours worth a direct check: with tools offered and none
 * called yet it deterministically requests all of them; once grounding text
 * is available - embedded (regeneration) or from a completed tool round - it
 * buckets each grounded bullet into the matching Markdown section by its
 * source-kind tag, proving a reply was actually grounded without a live
 * model; with nothing grounded, it says so rather than inventing an answer.
 */
class StubChatCompletionAdapterTest {

    private final StubChatCompletionAdapter adapter = new StubChatCompletionAdapter();

    @Test
    void withNoToolsOfferedItStructuresEachEmbeddedContextLineByItsSourceKind() {
        String systemContext = "Meeting: Quarterly review\n\nContext:\n"
                + "- [CRM_NOTE note-1] first item\n- [BANK_TRANSACTION_SUMMARY tx-1] second item\n";

        ChatTurnResult result = adapter.reply(ChatRequest.withoutTools(systemContext, List.of(), "What should I know?"));

        assertThat(result).isInstanceOf(ChatTurnResult.FinalReply.class);
        String content = ((ChatTurnResult.FinalReply) result).content();
        assertThat(content).contains("What should I know?");
        assertThat(content).contains("## Recent Developments").contains("- first item");
        assertThat(content).contains("## Important Transactions").contains("- second item");
    }

    @Test
    void withToolsOfferedAndNoneCalledYetItRequestsAllOfThem() {
        ChatTurnResult result = adapter.reply(ChatRequest.withTools("ctx", List.of(), "hi", List.of("search_crm", "search_gmail")));

        assertThat(result).isInstanceOf(ChatTurnResult.ToolCallsRequested.class);
        assertThat(((ChatTurnResult.ToolCallsRequested) result).calls())
                .extracting(ToolCall::name)
                .containsExactlyInAnyOrder("search_crm", "search_gmail");
    }

    @Test
    void oncePendingToolResultsExistItStructuresThemByKindAndKeepsTheNewMessage() {
        ChatRequest afterOneRound = ChatRequest.withTools("ctx", List.of(), "What should I know?", List.of("search_crm"))
                .withRoundAppended(new ToolRound(List.of(new ToolInvocation("call-1", "search_crm", "- [CRM_NOTE note-1] first item\n"))));

        ChatTurnResult result = adapter.reply(afterOneRound);

        assertThat(result).isInstanceOf(ChatTurnResult.FinalReply.class);
        String content = ((ChatTurnResult.FinalReply) result).content();
        assertThat(content).contains("What should I know?");
        assertThat(content).contains("## Recent Developments").contains("- first item");
    }

    @Test
    void withNothingGroundedItSaysSoRatherThanInventingAnAnswer() {
        ChatRequest afterOneRound = ChatRequest.withTools("ctx", List.of(), "Any Zoom notes?", List.of("search_crm"))
                .withRoundAppended(new ToolRound(List.of(new ToolInvocation("call-1", "search_crm", "No relevant records found for this source.\n"))));

        ChatTurnResult result = adapter.reply(afterOneRound);

        String content = ((ChatTurnResult.FinalReply) result).content();
        assertThat(content).contains("Any Zoom notes?");
        assertThat(content).contains("No grounded context was found");
        assertThat(content).doesNotContain("##");
    }
}
