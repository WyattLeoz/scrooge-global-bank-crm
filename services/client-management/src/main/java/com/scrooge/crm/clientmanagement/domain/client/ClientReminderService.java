package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Agent's reminders: notes they asked to be reminded about, and what they did about each reminder.
 * Reminders belong to the Agent's work list, so only the owning Agent reads or changes them. Done and
 * snoozed are workflow state, not client data, and are not audited.
 */
@Service
public class ClientReminderService {

    public static final int MAX_RANGE_DAYS = 400;
    static final int MAX_ITEMS = 2000;
    static final Duration STATE_HISTORY = Duration.ofDays(400);
    private static final Pattern KEY = Pattern.compile("[A-Z_]{3,20}:[A-Za-z0-9-]{1,60}");

    private final ClientRepository clients;
    private final ClientNoteRepository notes;
    private final ClientReminderStateRepository states;
    private final ClientOperationAuthorizationService authorization;
    private final Clock clock;
    private final ZoneId calendarZone;

    public ClientReminderService(
        ClientRepository clients,
        ClientNoteRepository notes,
        ClientReminderStateRepository states,
        ClientOperationAuthorizationService authorization,
        Clock clock,
        ZoneId calendarZone
    ) {
        this.clients = clients;
        this.notes = notes;
        this.states = states;
        this.authorization = authorization;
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
     * the stored state, or null once reopened.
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
        if (status == null) {
            states.findById(id).ifPresent(states::delete);
            return null;
        }
        ClientReminderState state = states.findById(id).orElseGet(() -> new ClientReminderState(id));
        Instant now = clock.instant();
        state.set(status, snoozedUntil, actor.userId().toString(), now);
        return states.saveAndFlush(state);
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
