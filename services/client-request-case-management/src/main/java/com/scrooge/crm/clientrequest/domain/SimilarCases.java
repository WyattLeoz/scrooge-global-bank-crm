package com.scrooge.crm.clientrequest.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * How the agent's own closed cases in the same category ended, beside the case they are working on: how many were completed
 * or rejected, how long completed ones took, how often each checklist item was received or not needed, and the closest few.
 * Closest means most in common with this case ({@link RepeatCases#inCommon}), then most recently closed. How a case ended is
 * told in fixed fields only (outcome, time taken, checklist), never its notes or emails. Pure.
 *
 * @param typicalTime the median time from opening to completion; null when none was completed
 */
public record SimilarCases(int completed, int rejected, Duration typicalTime, List<ChecklistCount> checklist, List<Similar> closest) {

    public static final Duration LOOK_BACK = Duration.ofDays(365);
    public static final SimilarCases NONE = new SimilarCases(0, 0, null, List.of(), List.of());
    private static final int CLOSEST = 3;

    /** One of the agent's closed cases and when it closed. */
    public record Closed(RequestCase requestCase, Instant closedAt) {
    }

    /** How often a checklist item was received, or marked not applicable, across the completed cases. */
    public record ChecklistCount(RequirementCode code, int received, int notApplicable, int completed) {
    }

    /** @param inCommon what it shares with this case; empty when it is here only for being recent */
    public record Similar(RequestCase requestCase, Instant closedAt, List<CaseRequirement> checklist, List<String> inCommon) {

        public Duration took() {
            return Duration.between(requestCase.createdAt(), closedAt);
        }
    }

    /**
     * @param closed     the agent's closed cases, any category; the case itself and other categories are passed over
     * @param checklists each closed case's checklist, by case id, in order
     */
    public static SimilarCases of(RequestCase requestCase, List<Closed> closed, Map<UUID, List<CaseRequirement>> checklists) {
        List<Closed> alike = closed.stream()
            .filter(c -> !c.requestCase().id().equals(requestCase.id()) && c.requestCase().category() == requestCase.category())
            .toList();
        List<Closed> completed = alike.stream().filter(c -> c.requestCase().status() == CaseStatus.COMPLETED).toList();
        List<Duration> times = completed.stream().map(c -> Duration.between(c.requestCase().createdAt(), c.closedAt())).sorted().toList();
        Duration typical = times.isEmpty() ? null
            : times.size() % 2 == 1 ? times.get(times.size() / 2)
            : times.get(times.size() / 2 - 1).plus(times.get(times.size() / 2)).dividedBy(2);

        List<ChecklistCount> counts = RequirementCode.forCategory(requestCase.category()).stream()
            .map(code -> {
                List<RequirementStatus> statuses = completed.stream()
                    .flatMap(c -> checklists.getOrDefault(c.requestCase().id(), List.of()).stream())
                    .filter(r -> r.code() == code)
                    .map(CaseRequirement::status)
                    .toList();
                return new ChecklistCount(code, (int) statuses.stream().filter(s -> s == RequirementStatus.RECEIVED).count(),
                    (int) statuses.stream().filter(s -> s == RequirementStatus.NOT_APPLICABLE).count(), completed.size());
            })
            .toList();

        List<Similar> closest = alike.stream()
            .map(c -> new Similar(c.requestCase(), c.closedAt(), checklists.getOrDefault(c.requestCase().id(), List.of()),
                RepeatCases.inCommon(requestCase, c.requestCase())))
            .sorted(Comparator.comparingInt((Similar s) -> s.inCommon().size()).reversed()
                .thenComparing(Similar::closedAt, Comparator.reverseOrder()))
            .limit(CLOSEST)
            .toList();
        return new SimilarCases(completed.size(), alike.size() - completed.size(), typical, counts, closest);
    }
}
