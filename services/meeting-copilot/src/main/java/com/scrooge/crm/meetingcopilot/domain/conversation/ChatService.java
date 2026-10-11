package com.scrooge.crm.meetingcopilot.domain.conversation;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextAssemblyService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItemRepository;
import com.scrooge.crm.meetingcopilot.domain.context.ToolGatherResult;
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
     * call any tool {@link ContextAssemblyService#availableTools()} offers, as
     * many times as it needs (bounded
     * by {@link #MAX_TOOL_ROUNDS}) before answering; every item it retrieves
     * is recorded as a citation on the resulting message. Invariant 5: a
     * failed completion or an exceeded round cap never propagates - it lands
     * as a fixed "prepare manually" reply, recorded as a failure.
     *
     * @throws IllegalArgumentException if {@code grant} was not issued for this meeting's client
     */
    @Transactional
    public ConversationMessage sendMessage(ClientAccessGrant grant, Meeting meeting, MeetingConversation conversation, String content) {
        requireGrantMatches(grant, meeting);
        if (!conversation.meetingId().equals(meeting.id()) || conversation.isDeleted()) {
            throw new IllegalArgumentException("chat is not a live chat of this meeting");
        }

        // Only this chat's turns go to the model; what the copilot has looked up (the context snapshot) is the
        // meeting's, shared by all of its chats.
        List<ConversationMessage> history = messages.findByConversationIdOrderByOrdinalAsc(conversation.id());
        int nextOrdinal = history.size();
        if (history.isEmpty()) {
            conversation.titleFromFirstMessage(content);
        }

        messages.save(ConversationMessage.write(
                UUID.randomUUID(), conversation.id(), MessageRole.AGENT, content, nextOrdinal, clock.instant()));

        List<String> tools = contextAssembly.availableTools(grant.agentId());
        String systemContext = ChatRequest.formatContext(meeting, tools, clock.instant());
        List<ChatMessage> chatHistory = replayableHistory(history);

        String replyBody;
        // Everything the tools returned this turn. Preserves insertion order and de-duplicates by item id across
        // every tool round, so looking the same item up twice (e.g. search_crm again after search_transactions)
        // records it once. Which of these the reply relied on is decided by CitationPolicy below.
        Map<UUID, ContextItem> lookedUp = new LinkedHashMap<>();
        List<ContextItem> cited = List.of();
        boolean inferred = false;
        boolean failed = false;
        try {
            CitationPolicy.Resolution resolution = CitationPolicy.resolve(
                    runToolLoop(grant, meeting, chatHistory, content, systemContext, tools, lookedUp), lookedUp.values());
            replyBody = resolution.text();
            cited = resolution.cited();
            inferred = resolution.inferred();
            if (resolution.inventedTagsStripped() > 0) {
                // The count only: a tag the model made up is a model fault worth noticing, and its text is not ours to log.
                log.warn("reply carried {} invented source tag(s); stripped (meeting {})", resolution.inventedTagsStripped(), meeting.id());
            }
            auditEvents.record(grant.agentId(), meeting.id(), grant.clientId(), "CHAT_MESSAGE_SENT", CopilotEventOutcome.SUCCEEDED, null);
        } catch (RuntimeException e) {
            // The failure's type only: a provider error's message carries the provider's whole response body,
            // which belongs in neither the audit trail nor the log.
            log.warn("chat completion failed ({})", e.getClass().getSimpleName());
            auditEvents.record(grant.agentId(), meeting.id(), grant.clientId(), "CHAT_REPLY_FAILED",
                    CopilotEventOutcome.FAILED, e.getClass().getSimpleName());
            replyBody = "Couldn't generate a reply - prepare this turn manually.";
            failed = true;
        }

        Instant now = clock.instant();
        ConversationMessage reply;
        if (failed) {
            reply = ConversationMessage.writeFailedReply(UUID.randomUUID(), conversation.id(), replyBody, nextOrdinal + 1, now);
        } else if (inferred) {
            reply = ConversationMessage.writeReplyWithInferredSources(UUID.randomUUID(), conversation.id(), replyBody, nextOrdinal + 1, now);
        } else {
            reply = ConversationMessage.write(UUID.randomUUID(), conversation.id(), MessageRole.ASSISTANT, replyBody, nextOrdinal + 1, now);
        }
        ConversationMessage assistantMessage = messages.save(reply);
        if (!cited.isEmpty()) {
            citations.saveAll(cited.stream()
                    .map(item -> MessageContextCitation.cite(UUID.randomUUID(), assistantMessage.id(), item.id(), now))
                    .toList());
        }
        conversation.recordActivity(now);
        conversations.save(conversation);

        return assistantMessage;
    }

    private String runToolLoop(
            ClientAccessGrant grant, Meeting meeting, List<ChatMessage> chatHistory, String content,
            String systemContext, List<String> tools, Map<UUID, ContextItem> lookedUp) {
        ChatRequest request = ChatRequest.withTools(systemContext, chatHistory, content, tools);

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
                ToolGatherResult gathered = contextAssembly.gatherForTool(grant, meeting, call.name());
                for (ContextItem item : gathered.items()) {
                    lookedUp.putIfAbsent(item.id(), item);
                }
                invocations.add(new ToolInvocation(call.id(), call.name(), renderToolResult(gathered)));
            }
            request = request.withRoundAppended(new ToolRound(invocations, requested.providerState()));
        }
        throw new ToolLoopExceededException(MAX_TOOL_ROUNDS);
    }

    private static String renderToolResult(ToolGatherResult gathered) {
        if (gathered.isUnavailable()) {
            // Distinct from "no records": the model must not read an unreadable source as an empty one.
            return "SOURCE UNAVAILABLE: " + gathered.unavailableNote() + ". You could not look at it, so you have no "
                    + "information from it. Tell the Agent plainly that it was unavailable; do not guess, infer or "
                    + "reuse anything you remember about what it might contain.";
        }
        List<ContextItem> items = gathered.items();
        if (items.isEmpty()) {
            // Said differently from "nothing found": a source cut by the size budget does have records, and "no
            // relevant records" would have the model tell the Agent the client has no such data.
            return gathered.isTruncatedByBudget()
                    ? gathered.omittedNote() + ". Do not tell the Agent there is no data for this source."
                    : "No relevant records found for this source.";
        }
        StringBuilder text = new StringBuilder();
        for (ContextItem item : items) {
            text.append("- ").append(CitationPolicy.tag(item)).append(' ').append(item.content()).append('\n');
        }
        if (gathered.isTruncatedByBudget()) {
            text.append('(').append(gathered.omittedNote()).append(")\n");
        }
        return text.toString();
    }

    /** One chat's history in turn order, or empty if no message has been sent in it yet. */
    public List<ConversationMessage> history(UUID chatId) {
        return messages.findByConversationIdOrderByOrdinalAsc(chatId);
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
        // A failed turn's notice is not an answer, so it is not a reply anyone can turn into a draft. Neither is
        // anything in a chat the Agent deleted: it is hidden from them, so it must not be reachable by id either.
        if (!conversation.meetingId().equals(meetingId) || conversation.isDeleted()
                || message.role() != MessageRole.ASSISTANT || message.failed()) {
            throw new ConversationMessageNotFoundException(messageId);
        }
        return message;
    }

    /**
     * What the model is shown of the conversation so far. A failed turn gave it nothing to build on, so the
     * notice is left out together with the question it never answered; replaying either would have the model
     * read its own error as its previous answer.
     */
    private static List<ChatMessage> replayableHistory(List<ConversationMessage> history) {
        List<ChatMessage> replay = new ArrayList<>();
        for (ConversationMessage message : history) {
            if (!message.failed()) {
                replay.add(new ChatMessage(message.role(), message.content()));
            } else if (!replay.isEmpty()) {
                replay.remove(replay.size() - 1); // the Agent's unanswered question, always written just before the notice
            }
        }
        return replay;
    }

    private static void requireGrantMatches(ClientAccessGrant grant, Meeting meeting) {
        Objects.requireNonNull(grant, "grant");
        Objects.requireNonNull(meeting, "meeting");
        if (!grant.clientId().equals(meeting.clientId())) {
            throw new IllegalArgumentException("grant is not for this meeting's client");
        }
    }
}
