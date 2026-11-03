package com.scrooge.crm.engagementoutreach.domain.followup;

import com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpBoard.Board;
import com.scrooge.crm.engagementoutreach.domain.queue.QueueItem;
import com.scrooge.crm.engagementoutreach.domain.queue.QueueService;
import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The Agent's Follow-ups board, put together here from their callbacks and what Client Management and Smart Case Desk
 * give them. A source that can't be read is named in the answer and the rest is still shown.
 */
@Service
public class FollowUpService {

    /** The most callbacks put on the board, as the browser asked for before. */
    static final int CALLBACK_LIMIT = 100;

    private final FollowUpSourcesPort sources;
    private final QueueService queues;
    private final ClientClosureRepository closures;
    private final BusinessCalendar calendar;
    private final OutreachEntity entity;

    public FollowUpService(FollowUpSourcesPort sources, QueueService queues, ClientClosureRepository closures,
            BusinessCalendar calendar, OutreachEntity entity) {
        this.sources = sources;
        this.queues = queues;
        this.closures = closures;
        this.calendar = calendar;
        this.entity = entity;
    }

    public Board board(String agentId) {
        LocalDate today = calendar.today();
        FollowUpSourcesPort.Sources read = sources.read(FollowUpBoard.from(today), FollowUpBoard.to(today));
        List<QueueItem> callbacks = queues.queue(agentId, FollowUpBoard.callbacksUntil(today), CALLBACK_LIMIT);
        return FollowUpBoard.build(today, read, callbacks, this::closed);
    }

    private boolean closed(String clientId) {
        UUID id;
        try {
            id = UUID.fromString(clientId);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return closures.findOpen(id, entity.entity()).isPresent();
    }
}
