package com.scrooge.crm.clientrequest.domain.handover;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import com.scrooge.crm.clientrequest.domain.CaseEvent;
import com.scrooge.crm.clientrequest.domain.CaseEventRepository;
import com.scrooge.crm.clientrequest.domain.CaseEventType;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCaseRepository;
import com.scrooge.crm.clientrequest.domain.StaffReadScope;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * After an admin transfers clients to another agent in Client Management, their open cases follow them. The admin names
 * only the agent the clients came from: each open case of that agent goes to whoever Client Management says has its
 * client now, read with the admin's own credentials, so a case can only ever move to the client's real agent and only
 * for clients the admin may see. A case completed within the check-in window stays with the agent who completed it, but
 * the check-in with the client goes to their new agent the same way. Running it again moves nothing more.
 */
@Service
public class CaseHandoverService {

    private static final Set<CaseStatus> CLOSED = EnumSet.of(CaseStatus.REJECTED, CaseStatus.COMPLETED);

    private final RequestCaseRepository cases;
    private final CaseEventRepository events;
    private final AuditOutboxRepository auditOutbox;
    private final ClientOwnersPort owners;
    private final StaffReadScope staff;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public CaseHandoverService(RequestCaseRepository cases, CaseEventRepository events, AuditOutboxRepository auditOutbox,
                               ClientOwnersPort owners, StaffReadScope staff, PlatformTransactionManager transactions, Clock clock) {
        this.cases = cases;
        this.events = events;
        this.auditOutbox = auditOutbox;
        this.owners = owners;
        this.staff = staff;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    /** Only an Admin or Root Admin moves cases between agents. */
    public static final class AdminsOnly extends RuntimeException {

        public AdminsOnly() {
            super("Only an admin can move cases with transferred clients");
        }
    }

    /**
     * {@code moved} are the case numbers that went to a new agent; {@code stayed} counts open cases whose client did not move;
     * {@code checkIns} are the completed cases whose check-in went to the client's new agent.
     */
    public record Handover(List<String> moved, int stayed, List<String> checkIns) {

        public Handover {
            moved = List.copyOf(moved);
            checkIns = List.copyOf(checkIns);
        }
    }

    public Handover handOver(UUID fromUserId, String actorId) {
        if (!staff.isAdministratorCaller()) {
            throw new AdminsOnly();
        }
        List<RequestCase> open = cases.findByAssignedUserIdAndStatusNotInOrderByDueAtAsc(fromUserId, CLOSED);
        List<RequestCase> completed = cases.findCheckInsSince(fromUserId, CaseStatus.COMPLETED,
            clock.instant().minus(CaseService.RECENTLY_COMPLETED)).stream().map(row -> (RequestCase) row[0]).toList();
        if (open.isEmpty() && completed.isEmpty()) {
            return new Handover(List.of(), 0, List.of());
        }
        // Read before writing, so no transaction waits on Client Management.
        Map<String, UUID> now = owners.owners(Stream.concat(open.stream(), completed.stream())
            .map(RequestCase::clientRef).collect(Collectors.toSet()));
        return transaction.execute(status -> {
            List<String> moved = move(open, now, fromUserId, actorId);
            return new Handover(moved, open.size() - moved.size(), passCheckIns(completed, now, fromUserId, actorId));
        });
    }

    private List<String> move(List<RequestCase> open, Map<String, UUID> owners, UUID fromUserId, String actorId) {
        Instant now = clock.instant();
        List<String> moved = new ArrayList<>();
        for (RequestCase listed : open) {
            UUID to = owners.get(listed.clientRef());
            if (to == null || to.equals(fromUserId)) {
                continue;
            }
            // Read again inside the transaction: the case may have closed or moved since it was listed.
            RequestCase requestCase = cases.findById(listed.id()).orElse(null);
            if (requestCase == null || !requestCase.assignedTo(fromUserId) || requestCase.status().isTerminal()) {
                continue;
            }
            requestCase.handOver(to, now);
            CaseEvent event = events.save(new CaseEvent(requestCase.id(), CaseEventType.EDITED, actorId, null, null,
                "Moved with the client to their new agent", now));
            auditOutbox.save(new AuditOutbox(event, requestCase.clientRef(), CaseService.HANDED_OVER, null));
            moved.add(requestCase.caseNumber());
        }
        return moved;
    }

    private List<String> passCheckIns(List<RequestCase> completed, Map<String, UUID> owners, UUID fromUserId, String actorId) {
        Instant now = clock.instant();
        List<String> passed = new ArrayList<>();
        for (RequestCase listed : completed) {
            UUID to = owners.get(listed.clientRef());
            if (to == null || to.equals(fromUserId)) {
                continue;
            }
            // Read again inside the transaction: the check-in may have been passed on since it was listed.
            RequestCase requestCase = cases.findById(listed.id()).orElse(null);
            if (requestCase == null || !requestCase.checksInWith(fromUserId)) {
                continue;
            }
            requestCase.passCheckIn(to, now);
            CaseEvent event = events.save(new CaseEvent(requestCase.id(), CaseEventType.EDITED, actorId, null, null,
                "Check-in passed to the client's new agent", now));
            auditOutbox.save(new AuditOutbox(event, requestCase.clientRef(), CaseService.CHECK_IN_HANDED_OVER, null));
            passed.add(requestCase.caseNumber());
        }
        return passed;
    }
}
