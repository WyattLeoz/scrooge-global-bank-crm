package com.scrooge.crm.meetingcopilot.domain.conversation;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextAssemblyService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItemRepository;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates a meeting's chat with agentic retrieval: the model is offered
 * one tool per authorised source and decides, per question, which to call -
 * invariant 4 (bounded context) is enforced per tool call by
 * {@link ContextAssemblyService}, not once up front. Replaces the earlier
 * "build a snapshot, then chat over it" design; there is no user-visible
 * gathering step left.
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    /** Invariant 5: a model that keeps asking for tools forever must not hang the request. */
    private static final int MAX_TOOL_ROUNDS = 6;

    private static final List<String> AVAILABLE_TOOLS =
            List.of("search_crm", "search_transactions", "search_calendar", "search_gmail");

    private final Clock clock;
    private final ChatCompletionPort generator;
    private final ContextAssemblyService contextAssembly;
    private final MeetingConversationRepository conversations;
    private final ConversationMessageRepository messages;
    private final MessageContextCitationRepository citations;
    private final ContextItemRepository contextItems;
    private final CopilotEventService auditEvents;

    public ChatService(
            Clock clock, ChatCompletionPort generator, ContextAssemblyService contextAssembly,
            MeetingConversationRepository conversations, ConversationMessageRepository messages,
            MessageContextCitationRepository citations, ContextItemRepository contextItems, CopilotEventService auditEvents) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.generator = Objects.requireNonNull(generator, "generator");
        this.contextAssembly = Objects.requireNonNull(contextAssembly, "contextAssembly");
        this.conversations = Objects.requireNonNull(conversations, "conversations");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.citations = Objects.requireNonNull(citations, "citations");
        this.contextItems = Objects.requireNonNull(contextItems, "contextItems");
        this.auditEvents = Objects.requireNonNull(auditEvents, "auditEvents");
    }

    /**
     * Sends one Agent message and returns the assistant's reply. The model may
     * call any of {@link #AVAILABLE_TOOLS} as many times as it needs (bounded
     * by {@link #MAX_TOOL_ROUNDS}) before answering; every item it retrieves
     * is recorded as a citation on the resulting message. Invariant 5: a
     * failed completion or an exceeded round cap never propagates - it lands
     * as a fixed "prepare manually" reply, recorded as a failure.
     *
     * @throws IllegalArgumentException if {@code grant} was not issued for this meeting's client
     */
    @Transactional
    public ConversationMessage sendMessage(ClientAccessGrant grant, Meeting meeting, String content) {
        requireGrantMatches(grant, meeting);

        MeetingConversation conversation = conversations.findByMeetingId(meeting.id())
                .orElseGet(() -> conversations.save(MeetingConversation.start(UUID.randomUUID(), meeting.id(), clock.instant())));
        List<ConversationMessage> history = messages.findByConversationIdOrderByOrdinalAsc(conversation.id());
        int nextOrdinal = history.size();

        messages.save(ConversationMessage.write(
                UUID.randomUUID(), conversation.id(), MessageRole.AGENT, content, nextOrdinal, clock.instant()));

        String systemContext = ChatRequest.formatContext(meeting);
        List<ChatMessage> chatHistory = history.stream().map(m -> new ChatMessage(m.role(), m.content())).toList();

        String replyBody;
        // Preserves insertion order and de-duplicates by item id across every tool
        // round in this turn, so citing the same item twice (e.g. the model calls
        // search_crm again after search_transactions) records it once.
        Map<UUID, ContextItem> citedItems = new LinkedHashMap<>();
        boolean failed = false;
        try {
            replyBody = runToolLoop(grant, meeting, chatHistory, content, systemContext, citedItems);
            auditEvents.record(grant.agentId(), meeting.id(), grant.clientId(), "CHAT_MESSAGE_SENT", CopilotEventOutcome.SUCCEEDED, null);
        } catch (RuntimeException e) {
            log.warn("chat completion failed", e);
            auditEvents.record(grant.agentId(), meeting.id(), grant.clientId(), "CHAT_REPLY_FAILED",
                    CopilotEventOutcome.FAILED, e.getMessage());
            replyBody = "Couldn't generate a reply - prepare this turn manually.";
            failed = true;
        }

        Instant now = clock.instant();
        ConversationMessage assistantMessage = messages.save(
                ConversationMessage.write(UUID.randomUUID(), conversation.id(), MessageRole.ASSISTANT, replyBody, nextOrdinal + 1, now));
        if (!failed && !citedItems.isEmpty()) {
            citations.saveAll(citedItems.keySet().stream()
                    .map(itemId -> MessageContextCitation.cite(UUID.randomUUID(), assistantMessage.id(), itemId, now))
                    .toList());
        }
        conversation.recordActivity(now);
        conversations.save(conversation);

        return assistantMessage;
    }

    private String runToolLoop(
            ClientAccessGrant grant, Meeting meeting, List<ChatMessage> chatHistory, String content,
            String systemContext, Map<UUID, ContextItem> citedItems) {
        ChatRequest request = ChatRequest.withTools(systemContext, chatHistory, content, AVAILABLE_TOOLS);

        for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
            ChatTurnResult result = generator.reply(request);
            if (result instanceof ChatTurnResult.FinalReply reply) {
                return reply.content();
            }
            if (round == MAX_TOOL_ROUNDS) {
                break;
            }
            ChatTurnResult.ToolCallsRequested requested = (ChatTurnResult.ToolCallsRequested) result;
            List<ToolInvocation> invocations = new ArrayList<>();
            for (ToolCall call : requested.calls()) {
                List<ContextItem> items = contextAssembly.gatherForTool(grant, meeting, call.name());
                for (ContextItem item : items) {
                    citedItems.putIfAbsent(item.id(), item);
                }
                invocations.add(new ToolInvocation(call.id(), call.name(), renderToolResult(items)));
            }
            request = request.withRoundAppended(new ToolRound(invocations));
        }
        throw new ToolLoopExceededException(MAX_TOOL_ROUNDS);
    }

    private static String renderToolResult(List<ContextItem> items) {
        if (items.isEmpty()) {
            return "No relevant records found for this source.";
        }
        StringBuilder text = new StringBuilder();
        for (ContextItem item : items) {
            text.append("- [").append(item.sourceKind()).append(' ').append(item.sourceRef()).append("] ")
                    .append(item.content()).append('\n');
        }
        return text.toString();
    }

    /** A meeting's conversation history in turn order, or empty if no message has been sent yet. */
    public List<ConversationMessage> history(UUID meetingId) {
        return conversations.findByMeetingId(meetingId)
                .map(conversation -> messages.findByConversationIdOrderByOrdinalAsc(conversation.id()))
                .orElseGet(List::of);
    }

    /** The context items cited while producing one message, in no particular order. */
    public List<ContextItem> citationsOf(UUID messageId) {
        return citations.findByMessageId(messageId).stream()
                .map(citation -> contextItems.findById(citation.contextItemId()).orElse(null))
                .filter(Objects::nonNull)
                .toList();
    }

    /**
     * Resolves an assistant reply belonging to this meeting - the only kind of
     * message that can be promoted to a document (an Agent's own turn has
     * nothing to promote).
     *
     * @throws ConversationMessageNotFoundException if the message does not exist, belongs to a
     *                                               different meeting, or is not an assistant reply
     */
    public ConversationMessage requireAssistantMessage(UUID meetingId, UUID messageId) {
        ConversationMessage message = messages.findById(messageId)
                .orElseThrow(() -> new ConversationMessageNotFoundException(messageId));
        MeetingConversation conversation = conversations.findById(message.conversationId())
                .orElseThrow(() -> new ConversationMessageNotFoundException(messageId));
        if (!conversation.meetingId().equals(meetingId) || message.role() != MessageRole.ASSISTANT) {
            throw new ConversationMessageNotFoundException(messageId);
        }
        return message;
    }

    private static void requireGrantMatches(ClientAccessGrant grant, Meeting meeting) {
        Objects.requireNonNull(grant, "grant");
        Objects.requireNonNull(meeting, "meeting");
        if (!grant.clientId().equals(meeting.clientId())) {
            throw new IllegalArgumentException("grant is not for this meeting's client");
        }
    }
}
