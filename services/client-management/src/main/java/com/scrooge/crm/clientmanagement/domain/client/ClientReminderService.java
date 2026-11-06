package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * The Agent's reminders: notes they asked to be reminded about, and what they did about each reminder.
 * Reminders belong to the Agent's work list, so only the owning Agent reads or changes them. Marking
 * one done, snoozing it and opening it again are audited in the same transaction, with the reminder's
 * key and the before and after state encrypted, like a note change.
 */
@Service
public class ClientReminderService {

    public static final int MAX_RANGE_DAYS = 400;
    static final int MAX_ITEMS = 2000;
    static final Duration STATE_HISTORY = Duration.ofDays(400);
    private static final Pattern KEY = Pattern.compile("[A-Z_]{3,20}:[A-Za-z0-9-]{1,60}");
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final ClientRepository clients;
    private final ClientNoteRepository notes;
    private final ClientReminderStateRepository states;
    private final ClientOperationAuthorizationService authorization;
    private final AuditOutboxPort audits;
    private final PayloadEncryptionPort encryption;
    private final Clock clock;
    private final ZoneId calendarZone;

    public ClientReminderService(
        ClientRepository clients,
        ClientNoteRepository notes,
        ClientReminderStateRepository states,
        ClientOperationAuthorizationService authorization,
        AuditOutboxPort audits,
        PayloadEncryptionPort encryption,
        Clock clock,
        ZoneId calendarZone
    ) {
        this.clients = clients;
        this.notes = notes;
        this.states = states;
        this.authorization = authorization;
        this.audits = audits;
        this.encryption = encryption;
        this.clock = clock;
        this.calendarZone = calendarZone;
    }

    public record Reminders(List<NoteReminder> notes, List<ClientReminderState> states) {
    }

    /** Note reminders dated within {@code from}–{@code to}, and the Agent's recent done or snoozed states. */
    @Transactional(readOnly = true)
    public Reminders forAgent(Actor actor, LocalDate from, LocalDate to) {
        requireAgent(actor);
        if (from == null || to == null || to.isBefore(from)) {
            throw new ClientValidationException("to", "The range must end on or after its start");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) {
            throw new ClientValidationException("to", "The range can be at most " + MAX_RANGE_DAYS + " days");
        }
        String agent = actor.userId().toString();
        PageRequest limit = PageRequest.of(0, MAX_ITEMS);
        return new Reminders(
            notes.findReminders(actor.legalEntityId(), agent, ClientLifecycle.DELETED, from, to, limit),
            states.findForAgent(actor.legalEntityId(), agent, ClientLifecycle.DELETED, ReminderStatus.SNOOZED,
                clock.instant().minus(STATE_HISTORY), limit)
        );
    }

    /**
     * Marks one reminder done, snoozes it to a later day, or reopens it ({@code status} null). Returns
     * the stored state, or null once reopened. A change is audited; asking for the state it already has
     * is not.
     */
    @Transactional
    public ClientReminderState set(UUID clientId, String key, ReminderStatus status, LocalDate snoozedUntil,
                                   Actor actor, String correlationId) {
        requireAgent(actor);
        if (key == null || !KEY.matcher(key).matches()) {
            throw new ClientValidationException("key", "Unknown reminder");
        }
        if (status == ReminderStatus.SNOOZED) {
            LocalDate today = LocalDate.now(clock.withZone(calendarZone));
            if (snoozedUntil == null || !snoozedUntil.isAfter(today)) {
                throw new ClientValidationException("snoozedUntil", "Snooze to a day after today");
            }
            if (snoozedUntil.isAfter(today.plusDays(MAX_RANGE_DAYS))) {
                throw new ClientValidationException("snoozedUntil", "Snooze to a day within a year");
            }
        }
        authorization.reauthorizeMutation(actor, actor.legalEntityId(), correlationId);
        clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            actor.legalEntityId(), actor.userId().toString(), clientId, ClientLifecycle.DELETED
        ).orElseThrow(DomainException::clientNotFound);

        ClientReminderState.Key id = new ClientReminderState.Key(actor.legalEntityId(), clientId, key);
        ClientReminderState existing = states.findById(id).orElse(null);
        String beforeStatus = existing == null ? "" : existing.status().name();
        String beforeSnoozedUntil = existing == null ? "" : date(existing.snoozedUntil());
        Instant now = clock.instant();
        if (status == null) {
            if (existing != null) {
                states.delete(existing);
                audit(clientId, key, AuditAction.REMINDER_REOPENED, beforeStatus, "", beforeSnoozedUntil, "", actor,
                    correlationId, now);
            }
            return null;
        }
        ClientReminderState state = existing == null ? new ClientReminderState(id) : existing;
        state.set(status, snoozedUntil, actor.userId().toString(), now);
        ClientReminderState saved = states.saveAndFlush(state);
        String afterSnoozedUntil = date(saved.snoozedUntil());
        if (!beforeStatus.equals(status.name()) || !beforeSnoozedUntil.equals(afterSnoozedUntil)) {
            audit(clientId, key, status == ReminderStatus.DONE ? AuditAction.REMINDER_COMPLETED : AuditAction.REMINDER_SNOOZED,
                beforeStatus, status.name(), beforeSnoozedUntil, afterSnoozedUntil, actor, correlationId, now);
        }
        return saved;
    }

    /**
     * Opens a note's reminder again because the Agent gave the note a new remind-me date: a reminder marked
     * done or snoozed for the old date shouldn't hide the new one. Runs inside the note change's transaction,
     * which has already checked the Agent owns the client, and is audited like any reopening.
     */
    void reopenNote(UUID clientId, UUID noteId, Actor actor, String correlationId, Instant now) {
        String key = "NOTE:" + noteId;
        ClientReminderState existing = states.findById(new ClientReminderState.Key(actor.legalEntityId(), clientId, key))
            .orElse(null);
        if (existing == null) {
            return;
        }
        states.delete(existing);
        audit(clientId, key, AuditAction.REMINDER_REOPENED, existing.status().name(), "", date(existing.snoozedUntil()), "",
            actor, correlationId, now);
    }

    private void audit(UUID clientId, String key, AuditAction action, String beforeStatus, String afterStatus,
                       String beforeSnoozedUntil, String afterSnoozedUntil, Actor actor, String correlationId, Instant now) {
        List<Map<String, String>> changes = new ArrayList<>();
        changes.add(change("status", beforeStatus, afterStatus));
        if (!beforeSnoozedUntil.equals(afterSnoozedUntil)) {
            changes.add(change("snoozedUntil", beforeSnoozedUntil, afterSnoozedUntil));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("clientId", clientId.toString());
        payload.put("reminderKey", key);
        payload.put("changes", changes);
        UUID eventId = UUID.randomUUID();
        audits.append(new AuditEvent(
            eventId,
            "audit:reminder-" + action.name().toLowerCase(Locale.ROOT) + ":" + clientId + ":" + eventId,
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            clientId,
            action,
            AuditOutcome.SUCCESS,
            now,
            encryption.encrypt(OBJECT_MAPPER.writeValueAsString(payload))
        ));
    }

    private static Map<String, String> change(String attribute, String before, String after) {
        Map<String, String> change = new LinkedHashMap<>();
        change.put("attribute", attribute);
        change.put("before", before);
        change.put("after", after);
        return change;
    }

    private static String date(LocalDate value) {
        return Objects.toString(value, "");
    }

    private static void requireAgent(Actor actor) {
        if (actor == null) {
            throw new IllegalArgumentException("Actor is required");
        }
        if (actor.isAdministrator()) {
            throw new ClientForbiddenException();
        }
    }
}
