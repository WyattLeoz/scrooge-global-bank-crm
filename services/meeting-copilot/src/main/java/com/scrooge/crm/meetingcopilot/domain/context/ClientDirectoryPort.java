package com.scrooge.crm.meetingcopilot.domain.context;

import java.util.List;
import java.util.UUID;

/**
 * CRM context for one client - profile, goals, notes, document status and
 * interaction history (source spec Component 1). Bank transactions and
 * external sources are gathered through their own ports in
 * {@code domain/transaction} and {@code domain/external}, since each has a
 * source-specific summarisation step this one does not.
 */
public interface ClientDirectoryPort {

    List<ContextCandidate> gather(UUID clientId);
}
