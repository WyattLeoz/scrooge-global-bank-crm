package com.scrooge.crm.clientrequest.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CaseTransitionPolicyTest {

    private final CaseTransitionPolicy policy = new CaseTransitionPolicy();

    @Test
    void newCaseCanBeReviewedEscalatedOrRejected() {
        assertThat(policy.nextStatuses(CaseStatus.NEW))
            .containsExactlyInAnyOrder(CaseStatus.IN_REVIEW, CaseStatus.ESCALATED, CaseStatus.REJECTED);
    }

    @Test
    void newCaseCannotBeCompletedDirectly() {
        assertThat(policy.permits(CaseStatus.NEW, CaseStatus.COMPLETED)).isFalse();
    }

    @Test
    void escalatedCaseCanBeApprovedThenCompleted() {
        assertThat(policy.permits(CaseStatus.ESCALATED, CaseStatus.APPROVED)).isTrue();
        assertThat(policy.permits(CaseStatus.APPROVED, CaseStatus.COMPLETED)).isTrue();
    }

    @Test
    void completionIsOnlyReachableFromApproved() {
        for (CaseStatus from : CaseStatus.values()) {
            assertThat(policy.permits(from, CaseStatus.COMPLETED)).isEqualTo(from == CaseStatus.APPROVED);
        }
    }

    @ParameterizedTest
    @EnumSource(value = CaseStatus.class, names = {"REJECTED", "COMPLETED"})
    void closedCasesHaveNoFurtherStatuses(CaseStatus closed) {
        assertThat(closed.isTerminal()).isTrue();
        assertThat(policy.nextStatuses(closed)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(CaseStatus.class)
    void noStatusMovesToItself(CaseStatus status) {
        assertThat(policy.permits(status, status)).isFalse();
    }

    @Test
    void onlyContestableDecisionsRequireAReason() {
        assertThat(EnumSet.allOf(CaseStatus.class).stream().filter(policy::requiresReason))
            .containsExactlyInAnyOrder(CaseStatus.ESCALATED, CaseStatus.REJECTED, CaseStatus.NEEDS_INFORMATION);
    }
}