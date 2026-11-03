package com.scrooge.crm.engagementoutreach.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpBoard;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.CompletedCase;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.NoteReminder;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.OpenCase;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort.Source;
import com.scrooge.crm.engagementoutreach.domain.queue.QueueItem;
import java.time.LocalDate;
import java.util.List;

/**
 * {@code GET /api/v1/follow-ups}: the Agent's Follow-ups board, most pressing client first, and which sources could not
 * be read. A reason carries only the fields for its kind.
 */
public record FollowUpBoardResponse(LocalDate today, List<Item> items, List<OpenCase> openCases, List<Source> unavailable) {

    public record Item(String clientId, String clientName, FollowUpBoard.Column column, LocalDate date, List<Reason> reasons,
            List<OpenCase> openCases) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Reason(String id, FollowUpBoard.Kind kind, FollowUpBoard.Column column, LocalDate date, String reminderKey,
            Integer age, Integer years, NoteReminder note, CompletedCase completedCase, QueueItem callback) {
    }

    public static FollowUpBoardResponse of(FollowUpBoard.Board board) {
        return new FollowUpBoardResponse(board.today(),
                board.items().stream().map(i -> new Item(i.clientId(), i.clientName(), i.column(), i.date(),
                        i.reasons().stream().map(r -> new Reason(r.id(), r.kind(), r.column(), r.date(), r.reminderKey(), r.age(),
                                r.years(), r.note(), r.completedCase(), r.callback())).toList(),
                        i.openCases())).toList(),
                board.openCases(),
                board.unavailable().stream().sorted().toList());
    }
}
