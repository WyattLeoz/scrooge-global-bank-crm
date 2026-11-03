package com.scrooge.crm.clientrequest.api;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.AuditTrail;
import com.scrooge.crm.clientrequest.domain.DependencyUnavailableException;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRuleDrafter;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRules;
import com.scrooge.crm.clientrequest.domain.priority.PriorityService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;

class PriorityRuleControllerTest {

    private final PriorityService priorities = mock(PriorityService.class);
    private final PriorityRuleDrafter drafter = mock(PriorityRuleDrafter.class);
    private final AuditTrail audit = mock(AuditTrail.class);
    private final PriorityRuleController controller = new PriorityRuleController(priorities, drafter, audit);
    private final TestingAuthenticationToken agent = new TestingAuthenticationToken("agent-1", null);

    PriorityRuleControllerTest() {
        when(priorities.rulesFor("agent-1")).thenReturn(new PriorityService.AgentRules(PriorityRules.DEFAULT, false));
    }

    @Test
    void rulesTheModelDraftsAreAuditedWithoutTheInstructionOrTheRules() {
        when(drafter.draft(anyString(), any())).thenReturn(new PriorityRuleDrafter.Draft(PriorityRules.DEFAULT, ""));

        controller.draft(new PriorityRuleController.DraftBody("Disputes from my VIP clients first", List.of()), agent);

        verify(audit).agentAction(AuditTrail.PRIORITY_RULES_DRAFTED_BY_AI, "agent-1", AuditTrail.AI_MODEL);
    }

    @Test
    void aDraftTheModelCouldNotWriteIsNotAudited() {
        when(drafter.draft(anyString(), any())).thenThrow(new DependencyUnavailableException("The AI did not answer.", null));

        assertThatThrownBy(() -> controller.draft(new PriorityRuleController.DraftBody("Anything", List.of()), agent))
            .isInstanceOf(DependencyUnavailableException.class);
        verifyNoInteractions(audit);
    }
}
