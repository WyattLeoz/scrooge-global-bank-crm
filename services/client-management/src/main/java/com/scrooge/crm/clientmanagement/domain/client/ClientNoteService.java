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
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Notes and pinned facts about a client. The owning Agent writes them; an Admin in the same legal
 * entity reads them. Every change is audited with the note's text encrypted, like a profile change.
 */
@Service
public class ClientNoteService {

    /** The client page shows this many notes, pinned facts first. */
    public static final int MAX_LISTED = 200;
    public static final int MAX_PINNED = 8;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final ClientRepository clients;
    private final ClientNoteRepository notes;
    private final AuditOutboxPort audits;
    private final PayloadEncryptionPort encryption;
    private final ClientOperationAuthorizationService authorization;
    private final ClientReminderService reminders;
    private final Clock clock;

    public ClientNoteService(
        ClientRepository clients,
        ClientNoteRepository notes,
        AuditOutboxPort audits,
        PayloadEncryptionPort encryption,
        ClientOperationAuthorizationService authorization,
        ClientReminderService reminders,
        Clock clock
    ) {
        this.clients = clients;
        this.notes = notes;
        this.audits = audits;
        this.encryption = encryption;
        this.authorization = authorization;
        this.reminders = reminders;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<ClientNote> list(UUID clientId, Actor actor) {
        if (clientId == null || actor == null) {
            throw new IllegalArgumentException("Client ID and actor are required");
        }
        boolean readable = (actor.isAdministrator()
            ? clients.findByLegalEntityIdAndClientIdAndLifecycleNot(actor.legalEntityId(), clientId, ClientLifecycle.DELETED)
            : clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
                actor.legalEntityId(), actor.userId().toString(), clientId, ClientLifecycle.DELETED))
            .isPresent();
        if (!readable) {
            throw DomainException.clientNotFound();
        }
        return notes.findByLegalEntityIdAndClientIdAndDeletedAtIsNullOrderByPinnedDescCreatedAtDesc(
            actor.legalEntityId(), clientId, PageRequest.of(0, MAX_LISTED));
    }

    @Transactional
    public ClientNote add(AddClientNoteCommand command, Actor actor, String correlationId) {
        if (command == null || actor == null) {
            throw new IllegalArgumentException("Command and actor are required");
        }
        authorization.reauthorizeMutation(actor, actor.legalEntityId(), correlationId);
        lockOwnedClient(command.clientId(), actor);
        if (command.pinned()) {
            requirePinRoom(command.clientId(), actor);
        }

        Instant now = clock.instant();
        ClientNote note = notes.saveAndFlush(ClientNote.write(actor.legalEntityId(), command.clientId(),
            actor.userId().toString(), command.body(), command.kind(), command.pinned(), command.remindOn(), now));

        List<Map<String, String>> changes = new ArrayList<>();
        changes.add(change("body", "", note.body()));
        changes.add(change("kind", "", name(note.kind())));
        changes.add(change("pinned", "", String.valueOf(note.pinned())));
        if (note.remindOn() != null) {
            changes.add(change("remindOn", "", note.remindOn().toString()));
        }
        audit(note, AuditAction.NOTE_ADDED, changes, "add", actor, correlationId, now);
        return note;
    }

    @Transactional
    public ClientNote update(UpdateClientNoteCommand command, Actor actor, String correlationId) {
        if (command == null || actor == null) {
            throw new IllegalArgumentException("Command and actor are required");
        }
        if (command.recordVersion() == null) {
            throw new IllegalArgumentException("recordVersion is required");
        }
        authorization.reauthorizeMutation(actor, actor.legalEntityId(), correlationId);
        lockOwnedClient(command.clientId(), actor);
        ClientNote note = ownedNote(command.clientId(), command.noteId(), actor);
        if (command.recordVersion() != note.recordVersion()) {
            throw DomainException.staleVersion();
        }

        String beforeBody = note.body();
        String beforeKind = name(note.kind());
        boolean beforePinned = note.pinned();
        String beforeRemindOn = date(note.remindOn());
        if (Boolean.TRUE.equals(command.pinned()) && !beforePinned) {
            requirePinRoom(command.clientId(), actor);
        }
        Instant now = clock.instant();
        note.revise(command.body(), command.kind(), command.pinned(), command.remindOn(), command.clearRemindOn(), now);

        List<Map<String, String>> changes = new ArrayList<>();
        if (!beforeBody.equals(note.body())) changes.add(change("body", beforeBody, note.body()));
        if (!beforeKind.equals(name(note.kind()))) changes.add(change("kind", beforeKind, name(note.kind())));
        if (beforePinned != note.pinned()) {
            changes.add(change("pinned", String.valueOf(beforePinned), String.valueOf(note.pinned())));
        }
        if (!beforeRemindOn.equals(date(note.remindOn()))) {
            changes.add(change("remindOn", beforeRemindOn, date(note.remindOn())));
        }
        if (changes.isEmpty()) {
            return note;
        }
        note = notes.saveAndFlush(note);
        audit(note, AuditAction.NOTE_UPDATED, changes, "update", actor, correlationId, now);
        // A new remind-me date is a new reminder, so one marked done or snoozed for the old date opens again.
        if (note.remindOn() != null && !beforeRemindOn.equals(date(note.remindOn()))) {
            reminders.reopenNote(note.clientId(), note.noteId(), actor, correlationId, now);
        }
        return note;
    }

    @Transactional
    public void delete(UUID clientId, UUID noteId, Actor actor, String correlationId) {
        if (clientId == null || noteId == null || actor == null) {
            throw new IllegalArgumentException("Client ID, note ID and actor are required");
        }
        authorization.reauthorizeMutation(actor, actor.legalEntityId(), correlationId);
        lockOwnedClient(clientId, actor);
        ClientNote note = ownedNote(clientId, noteId, actor);
        Instant now = clock.instant();
        String body = note.body();
        note.delete(now);
        note = notes.saveAndFlush(note);
        audit(note, AuditAction.NOTE_DELETED, List.of(change("body", body, "")), "delete", actor, correlationId, now);
    }

    /** Holds the client row so two requests cannot both pin past the limit. */
    private void lockOwnedClient(UUID clientId, Actor actor) {
        clients.findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            actor.legalEntityId(), actor.userId().toString(), clientId, ClientLifecycle.DELETED
        ).orElseThrow(DomainException::clientNotFound);
    }

    private ClientNote ownedNote(UUID clientId, UUID noteId, Actor actor) {
        return notes.findByLegalEntityIdAndClientIdAndNoteIdAndDeletedAtIsNull(actor.legalEntityId(), clientId, noteId)
            .orElseThrow(DomainException::noteNotFound);
    }

    private void requirePinRoom(UUID clientId, Actor actor) {
        if (notes.countByLegalEntityIdAndClientIdAndPinnedTrueAndDeletedAtIsNull(actor.legalEntityId(), clientId)
            >= MAX_PINNED) {
            throw DomainException.conflict("A client can have at most " + MAX_PINNED + " pinned facts");
        }
    }

    private void audit(ClientNote note, AuditAction action, List<Map<String, String>> changes, String verb,
                       Actor actor, String correlationId, Instant now) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("clientId", note.clientId().toString());
        payload.put("noteId", note.noteId().toString());
        payload.put("changes", changes);
        UUID eventId = UUID.randomUUID();
        audits.append(new AuditEvent(
            eventId,
            "audit:note-" + verb + ":" + note.noteId() + ":" + eventId,
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            note.clientId(),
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

    private static String date(java.time.LocalDate value) {
        return value == null ? "" : value.toString();
    }

    private static String name(ClientNoteKind kind) {
        return Objects.toString(kind == null ? null : kind.name(), "");
    }
}
