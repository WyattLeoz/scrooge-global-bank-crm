package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExport;

/** Where the exported Google Doc lives, so the agent can open it. */
public record GoogleDocsExportResponse(String url) {

    public static GoogleDocsExportResponse from(GoogleDocsExport export) {
        return new GoogleDocsExportResponse(export.url());
    }
}
