package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import java.util.List;
import java.util.Map;

/** Wire shapes for the local-only Validation Workspace support API. */
public final class LocalValidationDtos {

    private LocalValidationDtos() {
    }

    public record Preset(
        String id,
        String label,
        String kind,
        String role,
        List<String> scopes,
        String expectation,
        String description
    ) {
        static Preset from(LocalIdentityPreset preset) {
            return new Preset(
                preset.id(),
                preset.label(),
                preset.kind().wire(),
                preset.role() == null ? "NONE" : preset.role(),
                List.copyOf(preset.scopes()),
                preset.expectation().wire(),
                preset.description()
            );
        }
    }

    public record Features(boolean reset, boolean seed, boolean importRuns, boolean auditSimulation) {
    }

    public record Capabilities(
        boolean enabled,
        String environment,
        String legalEntityId,
        String database,
        List<Preset> presets,
        Features features
    ) {
    }

    public record FixtureRecord(String label, String id, String detail) {
    }

    public record FixtureManifest(
        String generatedAt,
        String legalEntityId,
        List<FixtureRecord> clients,
        List<FixtureRecord> accounts,
        List<FixtureRecord> transactions,
        List<String> notes
    ) {
    }

    public record ResetResponse(
        List<String> resetTables,
        Map<String, Long> deleted,
        String completedAt
    ) {
    }

    public record ResetRequest(boolean confirm, String reason) {
    }

    public record SeedResponse(
        FixtureManifest manifest,
        Map<String, Long> created,
        String completedAt
    ) {
    }

    public record ImportRunEvidence(
        String runId,
        String status,
        int processed,
        int accepted,
        int rejected,
        String committedCursor,
        String startedAt,
        String completedAt
    ) {
    }
}
