package com.scrooge.crm.meetingcopilot.infrastructure.ai;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentGenerationPort;
import com.scrooge.crm.meetingcopilot.domain.generation.GenerationRequest;
import org.springframework.stereotype.Component;

/**
 * Deterministic {@link DocumentGenerationPort} - no AI SDK dependency, no
 * network call. Phase 0 decision 2: this is the default
 * ({@code CRM_COPILOT_AI_PROVIDER=stub}) until a metered provider is chosen
 * against the AWS free-tier constraint, and stays the default even after
 * that so CI never depends on a live model.
 */
@Component
public class StubDocumentGenerationAdapter implements DocumentGenerationPort {

    @Override
    public String generate(GenerationRequest request) {
        return switch (request.kind()) {
            case MEETING_BRIEF -> render("Meeting Brief: " + request.meetingTitle(), "Key context", request);
            case TALKING_POINTS -> render("Talking Points: " + request.meetingTitle(), "Discuss", request);
            case FOLLOW_UP_EMAIL -> followUpEmail(request);
            case CLIENT_RECAP, ACTION_ITEM_SUMMARY, PROPOSAL_OUTLINE ->
                    render(request.kind() + ": " + request.meetingTitle(), "Item", request);
        };
    }

    private static String render(String heading, String bulletLabel, GenerationRequest request) {
        StringBuilder body = new StringBuilder(heading).append("\n\n");
        for (ContextItem item : request.items()) {
            body.append("- ").append(bulletLabel).append(": ").append(item.content()).append('\n');
        }
        return body.toString();
    }

    private static String followUpEmail(GenerationRequest request) {
        StringBuilder body = new StringBuilder("Subject: Follow-up - ").append(request.meetingTitle()).append("\n\n");
        body.append("Hi,\n\nFollowing up on our meeting.\n");
        if (!request.notes().isBlank()) {
            body.append('\n').append(request.notes()).append('\n');
        }
        for (ContextItem item : request.items()) {
            body.append("- ").append(item.content()).append('\n');
        }
        body.append("\nBest regards.");
        return body.toString();
    }
}
