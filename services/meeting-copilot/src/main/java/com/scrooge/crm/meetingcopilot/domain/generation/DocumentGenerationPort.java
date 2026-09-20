package com.scrooge.crm.meetingcopilot.domain.generation;

/**
 * Drafts one document's body from bounded context. Phase 0 decision 2: a
 * stub implementation stands in until a metered AI provider is chosen
 * against the AWS free-tier constraint - {@code CRM_COPILOT_AI_PROVIDER=stub}
 * stays the default.
 */
public interface DocumentGenerationPort {

    String generate(GenerationRequest request);
}
