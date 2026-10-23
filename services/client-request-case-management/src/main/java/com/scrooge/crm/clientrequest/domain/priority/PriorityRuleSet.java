package com.scrooge.crm.clientrequest.domain.priority;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/** One agent's saved priority rules, in order, as JSON. An agent with none uses {@link PriorityRules#DEFAULT}. */
@Entity
@Table(name = "priority_rule_set")
public class PriorityRuleSet {

    @Id
    @Column(name = "agent_id", nullable = false, updatable = false)
    private String agentId;

    @Column(nullable = false, columnDefinition = "text")
    private String rules;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected PriorityRuleSet() {
    }

    PriorityRuleSet(String agentId, String rules, Instant now) {
        this.agentId = agentId;
        this.rules = rules;
        this.updatedAt = now;
    }

    void replace(String rules, Instant now) {
        this.rules = rules;
        this.updatedAt = now;
    }

    String rules() {
        return rules;
    }

    Instant updatedAt() {
        return updatedAt;
    }
}
