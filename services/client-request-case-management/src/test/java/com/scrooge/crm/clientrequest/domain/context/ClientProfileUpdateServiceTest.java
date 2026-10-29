package com.scrooge.crm.clientrequest.domain.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.CaseView;
import com.scrooge.crm.clientrequest.domain.IllegalCaseTransitionException;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClientProfileUpdateServiceTest {

    static final Instant NOW = Instant.parse("2026-10-20T04:00:00Z");
    static final UUID CLIENT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    static final ProfileChanges NEW_ADDRESS = new ProfileChanges(null, null, null, null, "10 Marina Boulevard", null, null, null, "018983");

    final CaseService cases = mock(CaseService.class);
    final ClientProfilePort profiles = mock(ClientProfilePort.class);
    final ClientProfileUpdateService service = new ClientProfileUpdateService(cases, profiles);

    static CaseDetail detail(RequestCategory category, CaseStatus status, String clientRef) {
        RequestCase requestCase = RequestCase.open("CASE-2026-9", category, "Priya Nair", clientRef, "Moved house", UUID.randomUUID(), NOW);
        if (status != CaseStatus.NEW) {
            requestCase.moveTo(status, NOW);
        }
        return new CaseDetail(new CaseView(requestCase, false, EnumSet.noneOf(CaseStatus.class), false), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    @Test
    void writesTheProfileThenCompletesTheCaseWithAnAccountOfWhatChanged() {
        when(cases.get("CASE-2026-9", "agent-1")).thenReturn(detail(RequestCategory.PERSONAL_DETAILS_CHANGE, CaseStatus.APPROVED, CLIENT.toString()));
        CaseDetail completed = detail(RequestCategory.PERSONAL_DETAILS_CHANGE, CaseStatus.COMPLETED, CLIENT.toString());
        when(cases.changeStatus(any(), any(), any(), any())).thenReturn(completed);

        assertThat(service.complete("CASE-2026-9", "agent-1", NEW_ADDRESS)).isSameAs(completed);

        var order = org.mockito.Mockito.inOrder(profiles, cases);
        order.verify(profiles).apply(CLIENT, NEW_ADDRESS);
        order.verify(cases).changeStatus("CASE-2026-9", "agent-1", CaseStatus.COMPLETED,
            "Client profile updated in Client Management: address");
    }

    @Test
    void aFailedWriteLeavesTheCaseApproved() {
        when(cases.get("CASE-2026-9", "agent-1")).thenReturn(detail(RequestCategory.PERSONAL_DETAILS_CHANGE, CaseStatus.APPROVED, CLIENT.toString()));
        org.mockito.Mockito.doThrow(new ProfileUpdateException(ProfileUpdateException.Reason.UNAVAILABLE, "down", null))
            .when(profiles).apply(CLIENT, NEW_ADDRESS);

        assertThatThrownBy(() -> service.complete("CASE-2026-9", "agent-1", NEW_ADDRESS)).isInstanceOf(ProfileUpdateException.class);

        verify(cases, org.mockito.Mockito.never()).changeStatus(any(), any(), any(), any());
    }

    @Test
    void onlyAnApprovedCaseUpdatesTheProfile() {
        when(cases.get("CASE-2026-9", "agent-1")).thenReturn(detail(RequestCategory.PERSONAL_DETAILS_CHANGE, CaseStatus.IN_REVIEW, CLIENT.toString()));

        assertThatThrownBy(() -> service.complete("CASE-2026-9", "agent-1", NEW_ADDRESS)).isInstanceOf(IllegalCaseTransitionException.class);

        verifyNoInteractions(profiles);
    }

    @Test
    void otherCategoriesAndUnlinkedClientsAreRefusedBeforeAnythingIsWritten() {
        when(cases.get("CASE-A", "agent-1")).thenReturn(detail(RequestCategory.TRANSACTION_DISPUTE, CaseStatus.APPROVED, CLIENT.toString()));
        when(cases.get("CASE-B", "agent-1")).thenReturn(detail(RequestCategory.PERSONAL_DETAILS_CHANGE, CaseStatus.APPROVED, "CLI-1001"));

        assertThatThrownBy(() -> service.complete("CASE-A", "agent-1", NEW_ADDRESS)).isInstanceOf(CaseValidationException.class);
        assertThatThrownBy(() -> service.complete("CASE-B", "agent-1", NEW_ADDRESS)).isInstanceOf(CaseValidationException.class);

        verifyNoInteractions(profiles);
    }

    @Test
    void blankFieldsCountAsNotChangedAndNamesTheFieldsThatAre() {
        var changes = new ProfileChanges(" ", null, "", "+6598765432", null, null, null, null, null);

        assertThat(changes.fields()).containsExactly("phone number");
        assertThat(new ProfileChanges(null, null, null, null, " ", null, null, null, null).isEmpty()).isTrue();
    }
}
