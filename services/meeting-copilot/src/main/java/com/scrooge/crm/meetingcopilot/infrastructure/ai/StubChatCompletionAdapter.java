package com.scrooge.crm.meetingcopilot.infrastructure.ai;

import com.scrooge.crm.meetingcopilot.domain.conversation.ChatCompletionPort;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatRequest;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatTurnResult;
import com.scrooge.crm.meetingcopilot.domain.conversation.ToolCall;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Deterministic {@link ChatCompletionPort} - no AI SDK dependency, no network
 * call. Default ({@code crm.copilot.ai.provider=stub}, matching
 * {@code matchIfMissing}) so tests and CI never depend on a live model; stays
 * available even after a real provider is configured, the same
 * stub-then-real pattern already used for the MCP connectors.
 *
 * <p>When tools are offered and none have been called yet, deterministically
 * requests every offered tool at once (mirroring Claude's parallel tool use).
 * Once grounding text is available - either tool results on a later round, or
 * embedded context on a no-tools call such as regeneration - it renders the
 * same {@code ## Client Overview} / {@code ## Recent Developments} /
 * {@code ## Important Transactions} / {@code ## Outstanding Actions} /
 * {@code ## Topics to Discuss} structure {@link ChatRequest#formatContext}
 * asks a real model to use, bucketing each grounded item by its
 * {@code SourceKind} tag. This stays a template, not generation: every bullet
 * is an item a tool actually returned, nothing is invented, and an ungrounded
 * question still yields a plain, honest reply instead of a fabricated one.
 */
@Component
@ConditionalOnProperty(name = "crm.copilot.ai.provider", havingValue = "stub", matchIfMissing = true)
public class StubChatCompletionAdapter implements ChatCompletionPort {

    /** Matches one rendered context bullet, e.g. {@code "- [CRM_NOTE note-1] outstanding proof of address"}. */
    private static final Pattern CONTEXT_LINE = Pattern.compile("^- \\[(\\w+) [^]]+] (.*)$");

    /**
     * Section order matches {@link ChatRequest#formatContext}'s documented
     * header list, minus the two headers a template cannot honestly fill
     * without inventing content ({@code Suggested Questions},
     * {@code Previous Interaction Summary}) - invariant 2 (grounded only).
     */
    private static final Map<String, List<String>> SECTIONS_BY_KIND = Map.of(
            "## Client Overview", List.of("CRM_PROFILE"),
            "## Recent Developments", List.of("CRM_GOAL", "CRM_NOTE", "CRM_INTERACTION", "GMAIL_THREAD"),
            "## Important Transactions", List.of("BANK_TRANSACTION_SUMMARY"),
            "## Outstanding Actions", List.of("CRM_DOCUMENT_STATUS"),
            "## Topics to Discuss", List.of("CALENDAR_EVENT", "ZOOM_MEETING_NOTE"));

    private static final List<String> SECTION_ORDER = List.of(
            "## Client Overview", "## Recent Developments", "## Important Transactions",
            "## Outstanding Actions", "## Topics to Discuss");

    @Override
    public ChatTurnResult reply(ChatRequest request) {
        if (!request.availableTools().isEmpty() && request.completedRounds().isEmpty()) {
            List<ToolCall> calls = request.availableTools().stream()
                    .map(name -> new ToolCall("stub-" + name, name))
                    .toList();
            return new ChatTurnResult.ToolCallsRequested(calls);
        }

        List<String> lines = request.completedRounds().isEmpty()
                // No tools were offered at all (regeneration) - context lines are
                // embedded directly in the system prompt, not a tool result.
                ? request.systemContext().lines().toList()
                : request.completedRounds().stream()
                        .flatMap(round -> round.invocations().stream())
                        .flatMap(invocation -> invocation.resultContent().lines())
                        .toList();

        return new ChatTurnResult.FinalReply(render(lines, request.newMessage()));
    }

    private static String render(List<String> lines, String newMessage) {
        Map<String, List<String>> bulletsBySection = new LinkedHashMap<>();
        for (String line : lines) {
            Matcher match = CONTEXT_LINE.matcher(line);
            if (!match.matches()) {
                continue;
            }
            String kind = match.group(1);
            String content = match.group(2);
            sectionFor(kind).ifPresent(section -> bulletsBySection
                    .computeIfAbsent(section, s -> new ArrayList<>())
                    .add(content));
        }

        StringBuilder body = new StringBuilder("Here's what's relevant to: \"").append(newMessage).append("\"\n\n");
        if (bulletsBySection.isEmpty()) {
            body.append("No grounded context was found for this question - prepare this point manually.");
            return body.toString();
        }
        for (String section : SECTION_ORDER) {
            List<String> bullets = bulletsBySection.get(section);
            if (bullets == null || bullets.isEmpty()) {
                continue;
            }
            body.append(section).append('\n');
            bullets.forEach(bullet -> body.append("- ").append(bullet).append('\n'));
            body.append('\n');
        }
        return body.toString().stripTrailing();
    }

    private static Optional<String> sectionFor(String kind) {
        return SECTIONS_BY_KIND.entrySet().stream()
                .filter(entry -> entry.getValue().contains(kind))
                .map(Map.Entry::getKey)
                .findFirst();
    }
}
