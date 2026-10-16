package com.scrooge.crm.clientrequest.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CaseService {

    private final RequestCaseRepository cases;
    private final CaseFlagRepository flags;
    private final CaseEventRepository events;
    private final CaseTransitionPolicy policy;
    private final AgentClientAccessPort clientAccess;
    private final Clock clock;

    public CaseService(
        RequestCaseRepository cases,
        CaseFlagRepository flags,
        CaseEventRepository events,
        AgentClientAccessPort clientAccess,
        Clock clock
    ) {
        this.cases = cases;
        this.flags = flags;
        this.events = events;
        this.policy = new CaseTransitionPolicy();
        this.clientAccess = clientAccess;
        this.clock = clock;
    }

    @Transactional
    public CaseDetail create(CreateCaseCommand command, String agentId) {
        requireClientAccess(agentId, command.clientRef());
        Instant now = clock.instant();
        String caseNumber = "CASE-%d-%d".formatted(now.atZone(ZoneOffset.UTC).getYear(), cases.nextCaseSequence());
        RequestCase created = cases.save(RequestCase.open(
            caseNumber, command.category(), command.clientName(), command.clientRef(), command.details(), agentId, now));
        events.save(new CaseEvent(created.id(), CaseEventType.CREATED, agentId, null, CaseStatus.NEW, null, now));
        return detail(created, agentId);
    }

    @Transactional(readOnly = true)
    public Page<CaseView> list(String agentId, CaseStatus status, RequestCategory category, boolean flaggedOnly, int page, int size) {
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "updatedAt"));
        Page<RequestCase> found = cases.findAll(CaseSearchSpecification.forAgent(agentId, status, category, flaggedOnly), pageable);
        Set<UUID> flagged = flags.findByAgentIdAndCaseIdIn(agentId, found.map(RequestCase::id).getContent()).stream()
            .map(CaseFlag::caseId)
            .collect(Collectors.toSet());
        return found.map(c -> view(c, flagged.contains(c.id())));
    }

    @Transactional(readOnly = true)
    public CaseDetail get(String caseNumber, String agentId) {
        return detail(load(caseNumber, agentId), agentId);
    }

    @Transactional
    public CaseDetail edit(String caseNumber, String agentId, UpdateCaseCommand command) {
        RequestCase requestCase = load(caseNumber, agentId);
        if (requestCase.status().isTerminal()) {
            throw new CaseLockedException(caseNumber, requestCase.status());
        }
        if (command.clientRef() != null) {
            requireClientAccess(agentId, command.clientRef());
        }
        Instant now = clock.instant();
        requestCase.edit(command.category(), command.clientName(), command.clientRef(), command.details(), now);
        events.save(new CaseEvent(requestCase.id(), CaseEventType.EDITED, agentId, null, null, "Case details updated", now));
        return detail(requestCase, agentId);
    }

    @Transactional
    public CaseDetail changeStatus(String caseNumber, String agentId, CaseStatus target, String reason) {
        RequestCase requestCase = load(caseNumber, agentId);
        CaseStatus from = requestCase.status();
        if (!policy.permits(from, target)) {
            throw new IllegalCaseTransitionException(from, target);
        }
        String trimmedReason = reason == null || reason.isBlank() ? null : reason.trim();
        if (policy.requiresReason(target) && trimmedReason == null) {
            throw new CaseValidationException("reason", "A reason is required to move a case to " + target);
        }
        Instant now = clock.instant();
        requestCase.moveTo(target, now);
        events.save(new CaseEvent(requestCase.id(), CaseEventType.STATUS_CHANGED, agentId, from, target, trimmedReason, now));
        return detail(requestCase, agentId);
    }

    @Transactional
    public CaseDetail flag(String caseNumber, String agentId) {
        RequestCase requestCase = load(caseNumber, agentId);
        if (!flags.existsByCaseIdAndAgentId(requestCase.id(), agentId)) {
            Instant now = clock.instant();
            flags.save(new CaseFlag(requestCase.id(), agentId, now));
            events.save(new CaseEvent(requestCase.id(), CaseEventType.FLAGGED, agentId, null, null, null, now));
        }
        return detail(requestCase, agentId);
    }

    @Transactional
    public CaseDetail unflag(String caseNumber, String agentId) {
        RequestCase requestCase = load(caseNumber, agentId);
        if (flags.deleteByCaseIdAndAgentId(requestCase.id(), agentId) > 0) {
            events.save(new CaseEvent(requestCase.id(), CaseEventType.UNFLAGGED, agentId, null, null, null, clock.instant()));
        }
        return detail(requestCase, agentId);
    }

    private RequestCase load(String caseNumber, String agentId) {
        RequestCase requestCase = cases.findByCaseNumber(caseNumber)
            .filter(found -> found.assignedAgentId().equals(agentId))
            .orElseThrow(() -> new CaseNotFoundException(caseNumber));
        requireClientAccess(agentId, requestCase.clientRef());
        return requestCase;
    }

    private void requireClientAccess(String agentId, String clientRef) {
        if (!clientAccess.mayActFor(agentId, clientRef)) {
            throw new CaseAccessDeniedException(agentId, clientRef);
        }
    }

    private CaseView view(RequestCase requestCase, boolean flaggedByMe) {
        return new CaseView(requestCase, flaggedByMe, policy.nextStatuses(requestCase.status()));
    }

    private CaseDetail detail(RequestCase requestCase, String agentId) {
        boolean flagged = flags.existsByCaseIdAndAgentId(requestCase.id(), agentId);
        List<CaseEvent> timeline = events.findByCaseIdOrderByOccurredAtAsc(requestCase.id());
        return new CaseDetail(view(requestCase, flagged), timeline);
    }
}