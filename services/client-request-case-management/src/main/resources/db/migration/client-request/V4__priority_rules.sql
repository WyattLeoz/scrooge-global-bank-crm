-- Each agent's own priority rules, in order. A case's priority is the number of the first rule it
-- matches, worked out when cases are read, so nothing about priority is stored on the case itself.
CREATE TABLE priority_rule_set (
    agent_id   VARCHAR(100) PRIMARY KEY,
    -- A JSON array of {name, when}; the service validates it on every save.
    rules      TEXT         NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL,
    version    BIGINT       NOT NULL DEFAULT 0
);
