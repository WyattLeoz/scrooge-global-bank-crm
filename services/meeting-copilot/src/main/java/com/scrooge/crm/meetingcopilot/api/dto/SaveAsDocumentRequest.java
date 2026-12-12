package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import jakarta.validation.constraints.NotNull;

/** Which kind of reviewable document an assistant reply should become. */
public record SaveAsDocumentRequest(@NotNull DocumentKind kind) {
}
