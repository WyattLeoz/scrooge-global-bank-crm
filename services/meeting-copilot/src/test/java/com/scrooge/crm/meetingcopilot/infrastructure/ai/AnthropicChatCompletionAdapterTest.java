package com.scrooge.crm.meetingcopilot.infrastructure.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.conversation.ChatMessage;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatRequest;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatTurnResult;
import com.scrooge.crm.meetingcopilot.domain.conversation.MessageRole;
import com.scrooge.crm.meetingcopilot.domain.conversation.ToolCall;
import com.scrooge.crm.meetingcopilot.infrastructure.config.AiProperties;
import java.util.List;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * Mocks the HTTP boundary with {@link MockRestServiceServer} - the real
 * Claude API is never called in the automated suite, matching
 * {@link com.scrooge.crm.meetingcopilot.infrastructure.google.GoogleCalendarExternalContextAdapterTest}'s
 * reasoning: CI must not depend on live third-party uptime or a metered call.
 */
class AnthropicChatCompletionAdapterTest {

    @Test
    void sendsTheSystemContextAndHistoryAndReturnsTheFirstTextBlock() {
        AiProperties properties = new AiProperties("anthropic", "test-api-key", "claude-sonnet-5");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("https://api.anthropic.com/v1/messages"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-api-key", "test-api-key"))
                .andExpect(header("anthropic-version", "2023-06-01"))
                .andExpect(jsonPath("$.model").value("claude-sonnet-5"))
                .andExpect(jsonPath("$.system[0].cache_control.type").value("ephemeral"))
                .andExpect(jsonPath("$.messages[0].role").value("user"))
                .andExpect(jsonPath("$.messages[1].role").value("assistant"))
                .andExpect(jsonPath("$.messages[2].content").value("What should I know?"))
                .andExpect(jsonPath("$.tools").doesNotExist())
                .andRespond(withSuccess("""
                        {"content":[{"type":"text","text":"Here is a summary."}]}
                        """, MediaType.APPLICATION_JSON));

        AnthropicChatCompletionAdapter adapter = new AnthropicChatCompletionAdapter(builder, properties, new ObjectMapper());

        ChatTurnResult result = adapter.reply(ChatRequest.withoutTools(
                "You are an assistant...",
                List.of(new ChatMessage(MessageRole.AGENT, "Hi"), new ChatMessage(MessageRole.ASSISTANT, "Hello")),
                "What should I know?"));

        assertThat(result).isInstanceOf(ChatTurnResult.FinalReply.class);
        assertThat(((ChatTurnResult.FinalReply) result).content()).isEqualTo("Here is a summary.");
        server.verify();
    }

    @Test
    void offeringToolsAddsAToolsArrayAndAToolUseStopReasonYieldsTheRequestedCalls() {
        AiProperties properties = new AiProperties("anthropic", "test-api-key", "claude-sonnet-5");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("https://api.anthropic.com/v1/messages"))
                .andExpect(jsonPath("$.tools[0].name").value("search_crm"))
                .andRespond(withSuccess("""
                        {"stop_reason":"tool_use","content":[{"type":"tool_use","id":"call-1","name":"search_crm"}]}
                        """, MediaType.APPLICATION_JSON));

        AnthropicChatCompletionAdapter adapter = new AnthropicChatCompletionAdapter(builder, properties, new ObjectMapper());

        ChatTurnResult result = adapter.reply(
                ChatRequest.withTools("ctx", List.of(), "What's new?", List.of("search_crm")));

        assertThat(result).isInstanceOf(ChatTurnResult.ToolCallsRequested.class);
        assertThat(((ChatTurnResult.ToolCallsRequested) result).calls()).containsExactly(new ToolCall("call-1", "search_crm"));
        server.verify();
    }

    @Test
    void noContentInTheResponseIsTreatedAsAFailure() {
        AiProperties properties = new AiProperties("anthropic", "test-api-key", "claude-sonnet-5");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo(Matchers.startsWith("https://api.anthropic.com")))
                .andRespond(withSuccess("{\"content\":[]}", MediaType.APPLICATION_JSON));

        AnthropicChatCompletionAdapter adapter = new AnthropicChatCompletionAdapter(builder, properties, new ObjectMapper());

        assertThat(org.assertj.core.api.Assertions.catchThrowable(
                        () -> adapter.reply(ChatRequest.withoutTools("ctx", List.of(), "hi"))))
                .isInstanceOf(IllegalStateException.class);
    }
}
