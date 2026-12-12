package com.scrooge.crm.meetingcopilot.infrastructure.ai;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatCompletionPort;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatMessage;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatRequest;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatTurnResult;
import com.scrooge.crm.meetingcopilot.domain.conversation.MessageRole;
import com.scrooge.crm.meetingcopilot.domain.conversation.ToolCall;
import com.scrooge.crm.meetingcopilot.domain.conversation.ToolInvocation;
import com.scrooge.crm.meetingcopilot.domain.conversation.ToolRound;
import com.scrooge.crm.meetingcopilot.infrastructure.config.AiProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * The {@link ChatCompletionPort} calling the Claude Messages API directly
 * over {@link RestClient} - the same "adapter, not an SDK" reasoning Phase 9
 * used for Google Calendar: one HTTP endpoint does not justify a new SDK
 * dependency (AGENTS.md #4). Built on raw {@link JsonNode} rather than fixed
 * request/response records because a message's {@code content} is a plain
 * string for ordinary turns but a block array for tool use/results - one
 * shape per case, not one Java type for both.
 *
 * <p>The system block carries {@code cache_control: ephemeral} since it is
 * identical on every round of one turn.
 *
 * <p><b>Tool rounds replay the model's own turn.</b> A current model thinks
 * before it calls a tool, and the API requires that thinking block to come
 * back unchanged alongside the tool results, or the follow-up request is
 * rejected. So when the model asks for tools, the whole {@code content} array
 * it produced is handed to the domain as opaque
 * {@link ChatTurnResult.ToolCallsRequested#providerState()} and sent back
 * verbatim on the next round; nothing here (or in the domain) reads inside it.
 *
 * <p>No {@code thinking} parameter and no forced {@code tool_choice} are sent:
 * the current models think by default and reject both an explicit "disabled"
 * and a forced tool. Depth is the model's own to choose.
 *
 * <p>A refusal, or a reply cut off by {@code max_tokens}, is a failure, not a
 * short answer: it throws, and {@code ChatService} turns that into its
 * "prepare manually" reply (invariant 5).
 *
 * <p># ponytail: no backoff/retry on 429/5xx - add if real usage shows
 * flakiness. No streaming - replies are short prose, not documents, and
 * streaming would need WebFlux, a dependency this does not otherwise need.
 */
@Component
@ConditionalOnProperty(name = "crm.copilot.ai.provider", havingValue = "anthropic")
public class AnthropicChatCompletionAdapter implements ChatCompletionPort {

    private static final String MESSAGES_URL = "https://api.anthropic.com/v1/messages";
    private static final String ANTHROPIC_VERSION = "2023-06-01";
    /** The model spends from this while thinking, before it writes anything. */
    private static final int MAX_TOKENS = 8000;

    private static final Map<String, String> TOOL_DESCRIPTIONS = Map.of(
            "search_crm", "Look up this client's CRM record: profile, identity verification status, accounts and recent record activity.",
            "search_calendar", "Look up Google Calendar events this client is an attendee of.",
            "search_gmail", "Search recent Gmail messages sent to or from this client.",
            "search_zoom", "Read transcripts of recorded Zoom meetings this client attended - what was discussed and agreed.",
            "search_transactions", "Look up this client's recent bank transactions: type, amount, status and time, plus a summary. No currency is given.");

    private final RestClient restClient;
    private final AiProperties properties;
    private final ObjectMapper mapper;

    public AnthropicChatCompletionAdapter(RestClient.Builder restClientBuilder, AiProperties properties, ObjectMapper mapper) {
        this.restClient = Objects.requireNonNull(restClientBuilder, "restClientBuilder").build();
        this.properties = Objects.requireNonNull(properties, "properties");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public ChatTurnResult reply(ChatRequest request) {
        ObjectNode body = buildRequestBody(request);

        JsonNode response = restClient.post()
                .uri(MESSAGES_URL)
                .header("x-api-key", properties.apiKey())
                .header("anthropic-version", ANTHROPIC_VERSION)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);

        if (response == null || !response.has("content")) {
            throw new IllegalStateException("Claude API returned no content");
        }

        String stopReason = response.path("stop_reason").asText();
        if ("refusal".equals(stopReason) || "max_tokens".equals(stopReason)) {
            throw new IllegalStateException("Claude API stopped without an answer: " + stopReason);
        }

        if ("tool_use".equals(stopReason)) {
            List<ToolCall> calls = new ArrayList<>();
            for (JsonNode block : response.get("content")) {
                if ("tool_use".equals(block.path("type").asText())) {
                    calls.add(new ToolCall(block.get("id").asText(), block.get("name").asText()));
                }
            }
            if (calls.isEmpty()) {
                throw new IllegalStateException("Claude API reported tool_use but sent no tool_use blocks");
            }
            return new ChatTurnResult.ToolCallsRequested(calls, mapper.writeValueAsString(response.get("content")));
        }

        for (JsonNode block : response.get("content")) {
            if ("text".equals(block.path("type").asText())) {
                return new ChatTurnResult.FinalReply(block.get("text").asText());
            }
        }
        throw new IllegalStateException("Claude API returned no text content");
    }

    private ObjectNode buildRequestBody(ChatRequest request) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", properties.model());
        body.put("max_tokens", MAX_TOKENS);

        ObjectNode systemBlock = body.putArray("system").addObject();
        systemBlock.put("type", "text");
        systemBlock.put("text", request.systemContext());
        systemBlock.putObject("cache_control").put("type", "ephemeral");

        ArrayNode messages = body.putArray("messages");
        for (ChatMessage message : request.history()) {
            ObjectNode turn = messages.addObject();
            turn.put("role", message.role() == MessageRole.AGENT ? "user" : "assistant");
            turn.put("content", message.content());
        }
        ObjectNode newTurn = messages.addObject();
        newTurn.put("role", "user");
        newTurn.put("content", request.newMessage());

        for (ToolRound round : request.completedRounds()) {
            ObjectNode assistantTurn = messages.addObject();
            assistantTurn.put("role", "assistant");
            if (round.providerState().isBlank()) {
                // No state to replay (e.g. a round this adapter did not produce): rebuild the bare calls.
                ArrayNode toolUseBlocks = assistantTurn.putArray("content");
                for (ToolInvocation invocation : round.invocations()) {
                    ObjectNode block = toolUseBlocks.addObject();
                    block.put("type", "tool_use");
                    block.put("id", invocation.toolCallId());
                    block.put("name", invocation.toolName());
                    block.putObject("input");
                }
            } else {
                assistantTurn.set("content", mapper.readTree(round.providerState()));
            }
            ArrayNode toolResultBlocks = messages.addObject().put("role", "user").putArray("content");
            for (ToolInvocation invocation : round.invocations()) {
                ObjectNode block = toolResultBlocks.addObject();
                block.put("type", "tool_result");
                block.put("tool_use_id", invocation.toolCallId());
                block.put("content", invocation.resultContent());
            }
        }

        if (!request.availableTools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (String toolName : request.availableTools()) {
                ObjectNode tool = tools.addObject();
                tool.put("name", toolName);
                tool.put("description", TOOL_DESCRIPTIONS.getOrDefault(toolName, toolName));
                ObjectNode schema = tool.putObject("input_schema");
                schema.put("type", "object");
                schema.putObject("properties");
                schema.put("additionalProperties", false);
            }
        }

        return body;
    }
}
