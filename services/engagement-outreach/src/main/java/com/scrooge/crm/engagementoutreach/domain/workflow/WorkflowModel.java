package com.scrooge.crm.engagementoutreach.domain.workflow;

/** Receives strategy/configuration only, never client facts. */
public interface WorkflowModel {
    final class RequestLimitReached extends IllegalStateException {
        public RequestLimitReached() {
            super("Live model request budget exhausted");
        }
    }

    String provider();

    String complete(String system, String instruction);
}
