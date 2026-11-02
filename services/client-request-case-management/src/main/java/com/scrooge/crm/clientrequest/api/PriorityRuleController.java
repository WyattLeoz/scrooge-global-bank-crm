package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.domain.AuditTrail;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRule;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRuleDrafter;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRules;
import com.scrooge.crm.clientrequest.domain.priority.PriorityService;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's own priority rules. Saving replaces the whole ordered list; deleting goes back to the defaults.
 * A draft is the AI's suggestion for the caller to check and is never saved by this call.
 */
@RestController
@RequestMapping("/api/v1/cases/priority-rules")
public class PriorityRuleController {

    private final PriorityService priorities;
    private final PriorityRuleDrafter drafter;
    private final AuditTrail audit;

    public PriorityRuleController(PriorityService priorities, PriorityRuleDrafter drafter, AuditTrail audit) {
        this.priorities = priorities;
        this.drafter = drafter;
        this.audit = audit;
    }

    public record RulesBody(List<PriorityRule> rules) {
    }

    public record DraftBody(String instruction, List<PriorityRule> current) {
    }

    @GetMapping
    PriorityService.AgentRules rules(Authentication caller) {
        return priorities.rulesFor(caller.getName());
    }

    @PutMapping
    PriorityService.AgentRules save(@RequestBody RulesBody body, Authentication caller) {
        return priorities.save(caller.getName(), body.rules());
    }

    @DeleteMapping
    PriorityService.AgentRules reset(Authentication caller) {
        return priorities.reset(caller.getName());
    }

    @PostMapping("/draft")
    PriorityRuleDrafter.Draft draft(@RequestBody DraftBody body, Authentication caller) {
        // The rules on the agent's screen, which may be unsaved edits; their saved rules if those are missing or invalid.
        List<PriorityRule> current;
        try {
            current = body.current() != null ? PriorityRules.validate(body.current()) : priorities.rulesFor(caller.getName()).rules();
        } catch (CaseValidationException e) {
            current = priorities.rulesFor(caller.getName()).rules();
        }
        PriorityRuleDrafter.Draft draft = drafter.draft(body.instruction(), current);
        // Only that a model drafted rules; the agent's instruction and the rules are not recorded. Saving them is audited
        // separately, if the agent does.
        audit.agentAction(AuditTrail.PRIORITY_RULES_DRAFTED_BY_AI, caller.getName(), AuditTrail.AI_MODEL);
        return draft;
    }
}
