package com.scrooge.crm.meetingcopilot.domain.conversation;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The life of a meeting's chats: list, open a new one, rename, delete. Sending messages is {@link ChatService}'s
 * job; this class only decides which chats exist and what they are called.
 *
 * <p>Deleting is soft and audited ({@code CHAT_DELETED}, the chat's id only - never its title, which is the
 * Agent's own words and may name the client). A deleted chat is gone from every read here, but its row and
 * messages stay, and a document saved from it keeps naming it ({@link #titlesOf}).
 *
 * <p>Callers are expected to have run the meeting through {@code MeetingAccessService} first; this class never
 * checks who is asking.
 */
@Service
public class ChatLifecycleService {

    private static final int PREVIEW_LENGTH = 80;

    private final Clock clock;
    private final MeetingConversationRepository chats;
    private final ConversationMessageRepository messages;
    private final CopilotEventService auditEvents;

    public ChatLifecycleService(
            Clock clock, MeetingConversationRepository chats, ConversationMessageRepository messages, CopilotEventService auditEvents) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.chats = Objects.requireNonNull(chats, "chats");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.auditEvents = Objects.requireNonNull(auditEvents, "auditEvents");
    }

    /** A chat as the list shows it: the chat, how many messages it holds, and a one-line look at the newest. */
    public record ChatSummary(MeetingConversation chat, long messageCount, String preview) {
    }

    /** What opening a chat did: {@code created} is false when an existing empty chat was handed back instead. */
    public record OpenedChat(ChatSummary summary, boolean created) {
    }

    /** The meeting's live chats, most recently active first. */
    @Transactional(readOnly = true)
    public List<ChatSummary> list(UUID meetingId) {
        return summarise(chats.findByMeetingIdAndDeletedAtIsNullOrderByLastMessageAtDescCreatedAtDesc(meetingId));
    }

    /**
     * Opens a new, empty chat - or hands back the newest chat while it is still empty, so pressing "New chat"
     * twice does not pile up blank threads.
     */
    @Transactional
    public OpenedChat open(Meeting meeting) {
        List<ChatSummary> existing = list(meeting.id());
        if (!existing.isEmpty() && existing.get(0).messageCount() == 0) {
            return new OpenedChat(existing.get(0), false);
        }
        MeetingConversation chat = chats.save(MeetingConversation.create(UUID.randomUUID(), meeting.id(), clock.instant()));
        return new OpenedChat(new ChatSummary(chat, 0, ""), true);
    }

    /**
     * Gives the chat the Agent's own title.
     *
     * @throws ChatNotFoundException    if the chat is not a live chat of this meeting
     * @throws IllegalArgumentException if the title is blank or longer than {@link MeetingConversation#MAX_TITLE_LENGTH}
     */
    @Transactional
    public ChatSummary rename(UUID meetingId, UUID chatId, String title) {
        MeetingConversation chat = requireChat(meetingId, chatId);
        chat.rename(title);
        return summaryOf(chats.save(chat));
    }

    /**
     * Hides the chat from the Agent and records {@code CHAT_DELETED}. The messages and any document saved from the
     * chat are kept.
     *
     * @throws ChatNotFoundException if the chat is not a live chat of this meeting
     */
    @Transactional
    public ChatSummary delete(ClientAccessGrant grant, Meeting meeting, UUID chatId) {
        MeetingConversation chat = requireChat(meeting.id(), chatId);
        chat.delete(clock.instant());
        chats.save(chat);
        auditEvents.record(grant.agentId(), meeting.id(), grant.clientId(), "CHAT_DELETED",
                CopilotEventOutcome.SUCCEEDED, "chat " + chat.id());
        return summaryOf(chat);
    }

    /**
     * Resolves a chat through its meeting, so another meeting's chat id gets the same answer as an unknown one.
     *
     * @throws ChatNotFoundException if the chat is unknown, belongs to another meeting, or was deleted
     */
    @Transactional(readOnly = true)
    public MeetingConversation requireChat(UUID meetingId, UUID chatId) {
        return chats.findByIdAndMeetingIdAndDeletedAtIsNull(chatId, meetingId).orElseThrow(() -> new ChatNotFoundException(chatId));
    }

    /**
     * The chat the legacy single-conversation endpoints use, started on first use. A deleted default chat does not
     * count, so deleting it simply makes the next legacy call start a fresh one.
     */
    @Transactional
    public MeetingConversation defaultChat(Meeting meeting) {
        return chats.findFirstByMeetingIdAndDefaultChatTrueAndDeletedAtIsNull(meeting.id())
                .orElseGet(() -> chats.save(MeetingConversation.start(UUID.randomUUID(), meeting.id(), clock.instant())));
    }

    /** The default chat if one exists, without starting one - for reads, which must not write. */
    @Transactional(readOnly = true)
    public Optional<MeetingConversation> findDefaultChat(UUID meetingId) {
        return chats.findFirstByMeetingIdAndDefaultChatTrueAndDeletedAtIsNull(meetingId);
    }

    /**
     * Titles by chat id, deleted chats included: a document saved from a chat the Agent later deleted still says
     * which chat it came from. Ids that name no chat (a document older than the column) are simply absent.
     */
    @Transactional(readOnly = true)
    public Map<UUID, String> titlesOf(Collection<UUID> chatIds) {
        return chats.findAllById(chatIds.stream().filter(Objects::nonNull).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(MeetingConversation::id, MeetingConversation::title));
    }

    private ChatSummary summaryOf(MeetingConversation chat) {
        return summarise(List.of(chat)).get(0);
    }

    /** Two aggregate queries however many chats there are - never one per chat. */
    private List<ChatSummary> summarise(List<MeetingConversation> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = found.stream().map(MeetingConversation::id).toList();
        Map<UUID, Long> counts = new HashMap<>();
        messages.countByConversationIds(ids).forEach(count -> counts.put(count.conversationId(), count.messages()));
        Map<UUID, String> previews = new HashMap<>();
        messages.findLatestByConversationIds(ids).forEach(message -> previews.put(message.conversationId(), previewOf(message.content())));
        return found.stream()
                .map(chat -> new ChatSummary(chat, counts.getOrDefault(chat.id(), 0L), previews.getOrDefault(chat.id(), "")))
                .toList();
    }

    /** One line of the newest message: markdown heading marks and line breaks flattened, cut to a fixed length. */
    private static String previewOf(String content) {
        String flat = content.replaceAll("[#\\s]+", " ").strip();
        if (flat.length() <= PREVIEW_LENGTH) {
            return flat;
        }
        int cut = Character.isHighSurrogate(flat.charAt(PREVIEW_LENGTH - 1)) ? PREVIEW_LENGTH - 1 : PREVIEW_LENGTH;
        return flat.substring(0, cut);
    }
}
