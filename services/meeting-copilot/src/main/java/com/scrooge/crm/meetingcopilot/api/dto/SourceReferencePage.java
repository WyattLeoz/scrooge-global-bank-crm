package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import java.util.List;

/** Never a bare array. One document's sources are few enough to return in full. */
public record SourceReferencePage(List<SourceReferenceResponse> items) {

    public static SourceReferencePage from(List<SourceReference> references) {
        return new SourceReferencePage(references.stream().map(SourceReferenceResponse::from).toList());
    }
}
