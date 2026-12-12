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

    @Test
    void sendsRoomForThinkingAndNeitherAThinkingSettingNorAForcedToolChoice() {
        AiProperties properties = new AiProperties("anthropic", "test-api-key", "claude-opus-5-5");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        // The current models think by default and answer 400 to an explicit "disabled" or a forced tool.
        server.expect(requestTo("https://api.anthropic.com/v1/messages"))
                .andExpect(jsonPath("$.model").value("claude-opus-5-5"))
                .andExpect(jsonPath("$.max_tokens").value(8000))
                .andExpect(jsonPath("$.thinking").doesNotExist())
                .andExpect(jsonPath("$.tool_choice").doesNotExist())
                .andRespond(withSuccess("{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}", MediaType.APPLICATION_JSON));

        new AnthropicChatCompletionAdapter(builder, properties, new ObjectMapper())
                .reply(ChatRequest.withTools("ctx", List.of(), "hi", List.of("search_crm")));

        server.verify();
    }

    @Test
    void aToolUseResponseHandsTheModelsWholeTurnBackAsOpaqueProviderState() {
        AiProperties properties = new AiProperties("anthropic", "test-api-key", "claude-opus-5-5");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("https://api.anthropic.com/v1/messages"))
                .andRespond(withSuccess("""
                        {"stop_reason":"tool_use","content":[
                          {"type":"thinking","thinking":"I should look at the CRM.","signature":"sig-123"},
                          {"type":"tool_use","id":"call-1","name":"search_crm","input":{}}]}
                        """, MediaType.APPLICATION_JSON));

        ChatTurnResult result = new AnthropicChatCompletionAdapter(builder, properties, new ObjectMapper())
                .reply(ChatRequest.withTools("ctx", List.of(), "What's new?", List.of("search_crm")));

        ChatTurnResult.ToolCallsRequested requested = (ChatTurnResult.ToolCallsRequested) result;
        assertThat(requested.calls()).containsExactly(new ToolCall("call-1", "search_crm"));
        assertThat(requested.providerState()).contains("\"type\":\"thinking\"").contains("sig-123").contains("call-1");
    }

    @Test
    void aToolRoundIsSentBackWithTheModelsOwnTurnReplayedVerbatim() {
        AiProperties properties = new AiProperties("anthropic", "test-api-key", "claude-opus-5-5");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        String modelsTurn = "[{\"type\":\"thinking\",\"thinking\":\"I should look at the CRM.\",\"signature\":\"sig-123\"},"
                + "{\"type\":\"tool_use\",\"id\":\"call-1\",\"name\":\"search_crm\",\"input\":{}}]";
        ChatRequest request = ChatRequest.withTools("ctx", List.of(), "What's new?", List.of("search_crm"))
                .withRoundAppended(new com.scrooge.crm.meetingcopilot.domain.conversation.ToolRound(
                        List.of(new com.scrooge.crm.meetingcopilot.domain.conversation.ToolInvocation(
                                "call-1", "search_crm", "- [CRM_PROFILE client/1] Client Amelia Tan.")),
                        modelsTurn));

        // Without the thinking block coming back unchanged, the API rejects the follow-up request.
        server.expect(requestTo("https://api.anthropic.com/v1/messages"))
                .andExpect(jsonPath("$.messages[0].content").value("What's new?"))
                .andExpect(jsonPath("$.messages[1].role").value("assistant"))
                .andExpect(jsonPath("$.messages[1].content[0].type").value("thinking"))
                .andExpect(jsonPath("$.messages[1].content[0].signature").value("sig-123"))
                .andExpect(jsonPath("$.messages[1].content[1].id").value("call-1"))
                .andExpect(jsonPath("$.messages[2].role").value("user"))
                .andExpect(jsonPath("$.messages[2].content[0].type").value("tool_result"))
                .andExpect(jsonPath("$.messages[2].content[0].tool_use_id").value("call-1"))
                .andRespond(withSuccess("{\"content\":[{\"type\":\"text\",\"text\":\"Done.\"}]}", MediaType.APPLICATION_JSON));

        ChatTurnResult result = new AnthropicChatCompletionAdapter(builder, properties, new ObjectMapper()).reply(request);

        assertThat(((ChatTurnResult.FinalReply) result).content()).isEqualTo("Done.");
        server.verify();
    }

    @Test
    void aRoundWithNoProviderStateIsRebuiltFromTheBareToolCalls() {
        AiProperties properties = new AiProperties("anthropic", "test-api-key", "claude-opus-5-5");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        ChatRequest request = ChatRequest.withTools("ctx", List.of(), "hi", List.of("search_crm"))
                .withRoundAppended(new com.scrooge.crm.meetingcopilot.domain.conversation.ToolRound(
                        List.of(new com.scrooge.crm.meetingcopilot.domain.conversation.ToolInvocation("call-1", "search_crm", "result"))));

        server.expect(requestTo("https://api.anthropic.com/v1/messages"))
                .andExpect(jsonPath("$.messages[1].content[0].type").value("tool_use"))
                .andExpect(jsonPath("$.messages[1].content[0].id").value("call-1"))
                .andRespond(withSuccess("{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}", MediaType.APPLICATION_JSON));

        new AnthropicChatCompletionAdapter(builder, properties, new ObjectMapper()).reply(request);

        server.verify();
    }

    @Test
    void aRefusalIsAFailureNotAShortAnswer() {
        AiProperties properties = new AiProperties("anthropic", "test-api-key", "claude-opus-5-5");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.anthropic.com/v1/messages"))
                .andRespond(withSuccess("{\"stop_reason\":\"refusal\",\"content\":[{\"type\":\"text\",\"text\":\"I can't help.\"}]}",
                        MediaType.APPLICATION_JSON));

        AnthropicChatCompletionAdapter adapter = new AnthropicChatCompletionAdapter(builder, properties, new ObjectMapper());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.reply(ChatRequest.withoutTools("ctx", List.of(), "hi")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("refusal");
    }

    @Test
    void aReplyCutOffByMaxTokensIsAFailureNotAShortAnswer() {
        AiProperties properties = new AiProperties("anthropic", "test-api-key", "claude-opus-5-5");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.anthropic.com/v1/messages"))
                .andRespond(withSuccess("{\"stop_reason\":\"max_tokens\",\"content\":[{\"type\":\"text\",\"text\":\"Half a sen\"}]}",
                        MediaType.APPLICATION_JSON));

        AnthropicChatCompletionAdapter adapter = new AnthropicChatCompletionAdapter(builder, properties, new ObjectMapper());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.reply(ChatRequest.withoutTools("ctx", List.of(), "hi")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("max_tokens");
    }
}
