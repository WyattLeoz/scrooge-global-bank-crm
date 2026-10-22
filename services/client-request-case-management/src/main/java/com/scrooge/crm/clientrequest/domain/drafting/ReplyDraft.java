package com.scrooge.crm.clientrequest.domain.drafting;

import java.util.List;

/**
 * A suggested reply for the agent to edit; never sent or stored by itself.
 *
 * @param generatedBy "model" or "template"
 * @param model the model that wrote it, or null for a template
 * @param facts what the draft was based on, for the agent to check against
 * @param warnings things the agent should check before sending
 */
public record ReplyDraft(String text, String generatedBy, String model, List<String> facts, List<String> warnings) {

    public ReplyDraft {
        facts = List.copyOf(facts);
        warnings = List.copyOf(warnings);
    }
}
