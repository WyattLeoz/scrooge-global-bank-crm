package com.scrooge.crm.clientrequest.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class CaseDeadlinesTest {

    @Test
    void aCaseIsDueTheRightNumberOfWeekdaysAfterItOpensAtTheSameTime() {
        Instant thursday = Instant.parse("2026-10-01T09:00:00Z"); // 17:00 in Singapore
        assertThat(CaseDeadlines.dueAt(RequestCategory.GENERAL_ENQUIRY, thursday)).isEqualTo(Instant.parse("2026-10-05T09:00:00Z"));
        assertThat(CaseDeadlines.dueAt(RequestCategory.TRANSACTION_DISPUTE, thursday)).isEqualTo(Instant.parse("2026-10-06T09:00:00Z"));
        assertThat(CaseDeadlines.dueAt(RequestCategory.PERSONAL_DETAILS_CHANGE, thursday)).isEqualTo(Instant.parse("2026-10-08T09:00:00Z"));
    }

    @Test
    void weekdaysAreCountedInSingaporeNotUtc() {
        // Friday 23:30 UTC is already Saturday 07:30 in Singapore, so the two working days are Monday and Tuesday:
        // due Tuesday 07:30 in Singapore. Counted in UTC it would have been Tuesday 23:30 UTC, a day later.
        Instant saturdayInSingapore = Instant.parse("2026-10-02T23:30:00Z");
        assertThat(CaseDeadlines.dueAt(RequestCategory.GENERAL_ENQUIRY, saturdayInSingapore)).isEqualTo(Instant.parse("2026-10-05T23:30:00Z"));
    }

    @Test
    void anOpenCaseIsOnTrackDueSoonOrOverdueAndAClosedOneHasNoState() {
        Instant due = Instant.parse("2026-10-06T09:00:00Z");
        assertThat(CaseDeadlines.state(CaseStatus.IN_REVIEW, due, Instant.parse("2026-10-05T08:59:00Z"))).isEqualTo(CaseDeadlines.State.ON_TRACK);
        assertThat(CaseDeadlines.state(CaseStatus.IN_REVIEW, due, Instant.parse("2026-10-05T09:00:00Z"))).isEqualTo(CaseDeadlines.State.DUE_SOON);
        assertThat(CaseDeadlines.state(CaseStatus.IN_REVIEW, due, due)).isEqualTo(CaseDeadlines.State.OVERDUE);
        assertThat(CaseDeadlines.state(CaseStatus.COMPLETED, due, due)).isNull();
        assertThat(CaseDeadlines.state(CaseStatus.NEW, null, due)).isNull();
    }
}
