package com.scrooge.crm.clientrequest.domain.priority;

import com.scrooge.crm.clientrequest.domain.AuditTrail;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Each agent's own priority rules: read, saved after checking, or reset to the defaults. */
@Service
public class PriorityService {

    static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private static final TypeReference<List<PriorityRule>> RULES = new TypeReference<>() {
    };

    private final PriorityRuleSetRepository saved;
    private final AuditTrail audit;
    private final Clock clock;

    public PriorityService(PriorityRuleSetRepository saved, AuditTrail audit, Clock clock) {
        this.saved = saved;
        this.audit = audit;
        this.clock = clock;
    }

    /** @param custom false while the agent is using the default rules */
    public record AgentRules(List<PriorityRule> rules, boolean custom) {
    }

    @Transactional(readOnly = true)
    public AgentRules rulesFor(String agentId) {
        return saved.findById(agentId)
            .map(set -> new AgentRules(parse(set.rules()), true))
            .orElse(new AgentRules(PriorityRules.DEFAULT, false));
    }

    @Transactional
    public AgentRules save(String agentId, List<PriorityRule> rules) {
        List<PriorityRule> valid = PriorityRules.validate(rules);
        String json = JSON.writeValueAsString(valid);
        saved.findById(agentId).ifPresentOrElse(
            set -> set.replace(json, clock.instant()),
            () -> saved.save(new PriorityRuleSet(agentId, json, clock.instant())));
        audit.agentAction(AuditTrail.PRIORITY_RULES_SAVED, agentId);
        return new AgentRules(valid, true);
    }

    @Transactional
    public AgentRules reset(String agentId) {
        saved.deleteById(agentId);
        audit.agentAction(AuditTrail.PRIORITY_RULES_RESET, agentId);
        return new AgentRules(PriorityRules.DEFAULT, false);
    }

    static List<PriorityRule> parse(String json) {
        return JSON.readValue(json, RULES);
    }
}
