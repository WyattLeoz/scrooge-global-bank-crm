package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.drafting.ReplyDraft;
import java.util.List;

/** A suggested reply: the agent edits and sends it with the normal reply. Nothing is sent or stored. */
public record ReplyDraftResponse(String text, String generatedBy, String model, List<String> facts, List<String> warnings) {

    public static ReplyDraftResponse from(ReplyDraft draft) {
        return new ReplyDraftResponse(draft.text(), draft.generatedBy(), draft.model(), draft.facts(), draft.warnings());
    }
}
