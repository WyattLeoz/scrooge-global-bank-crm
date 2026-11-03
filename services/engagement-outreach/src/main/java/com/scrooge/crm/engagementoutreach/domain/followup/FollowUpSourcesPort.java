package com.scrooge.crm.engagementoutreach.domain.followup;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What the Follow-ups board needs from the other services, read for the calling Agent with their own credentials. Each
 * source is read on its own and is null when it could not be reached, so the board shows the rest and names it. Nothing
 * read here is stored or logged.
 */
public interface FollowUpSourcesPort {

    /**
     * @param from first day of note reminders to read (Singapore)
     * @param to last day of note reminders to read, inclusive
     */
    Sources read(LocalDate from, LocalDate to);

    /** The three sources the board joins with this service's own callbacks. */
    enum Source { CLIENTS, REMINDERS, CASES }

    /**
     * @param clients the Agent's clients from Client Management, or null when unavailable
     * @param reminders their note reminders and done or snoozed states from Client Management, or null when unavailable
     * @param cases their open and recently completed cases from Smart Case Desk, or null when unavailable
     */
    record Sources(List<ClientSummary> clients, Reminders reminders, Cases cases) {
    }

    /**
     * One of the Agent's clients, as far as the board needs it.
     *
     * @param joinedOn the Singapore day the client joined the bank
     */
    record ClientSummary(String clientId, String name, LocalDate dateOfBirth, LocalDate joinedOn, boolean deleted) {
    }

    record Reminders(List<NoteReminder> notes, List<ReminderState> states) {
    }

    /** A client note the Agent asked to be reminded about on {@code remindOn}. */
    record NoteReminder(String noteId, String clientId, String clientName, String body, LocalDate remindOn) {
    }

    /** A reminder the Agent marked {@code DONE} or {@code SNOOZED} (until {@code snoozedUntil}). */
    record ReminderState(String clientId, String key, String status, LocalDate snoozedUntil) {
    }

    record Cases(List<OpenCase> open, List<CompletedCase> completed) {
    }

    /** A case still open with this Agent, passed on to the board as Smart Case Desk gave it. */
    record OpenCase(String caseNumber, String clientRef, String clientName, String category, String status, Instant dueAt,
            String deadline) {
    }

    /** A case completed in the last 30 days; {@code handedOver} when the client's previous Agent completed it. */
    record CompletedCase(String caseNumber, String clientRef, String clientName, String category, Instant completedAt,
            boolean handedOver) {
    }
}
