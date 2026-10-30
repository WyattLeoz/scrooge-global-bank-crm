package com.scrooge.crm.engagementoutreach.domain.workflow;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.ZoneId;

class WorkflowDefinitionTest {
    @Test
    void demoClockSharesItsOffsetAcrossZonesAndRejectsInvalidAdvances() {
        var clock =
                new WorkflowDemoClock(
                        java.time.Clock.fixed(
                                Instant.parse("2026-10-23T01:00:00Z"), ZoneId.of("UTC")));
        var singapore = clock.withZone(ZoneId.of("Asia/Singapore"));
        assertThat(clock.advance(8)).isEqualTo(Instant.parse("2026-10-31T01:00:00Z"));
        assertThat(singapore.instant()).isEqualTo(clock.instant());
        assertThat(singapore.getZone()).isEqualTo(ZoneId.of("Asia/Singapore"));
        assertThatThrownBy(() -> clock.advance(0)).hasMessageContaining("1–60");
    }

    @Test
    void strictRoundTripAndBusinessDays() {
        var d = WorkflowDefinition.standard();
        assertThat(WorkflowDefinition.parse(WorkflowDefinition.JSON.writeValueAsString(d)))
                .isEqualTo(d);
        // Friday 09:00 SGT plus five business days is the next Friday, same time.
        assertThat(d.dueAfter(Instant.parse("2026-10-23T01:00:00Z"), ZoneId.of("Asia/Singapore")))
                .isEqualTo(Instant.parse("2026-10-30T01:00:00Z"));
        assertThat(d.render("Hello {firstName} — {agentName}", "Ada Tan", "Maya"))
                .isEqualTo("Hello Ada — Maya");
    }

    @ParameterizedTest
    @ValueSource(strings = {"birthday", "code", "recipient", "permissions", "race"})
    void unknownFieldsAreRejected(String field) {
        String json = WorkflowDefinition.JSON.writeValueAsString(WorkflowDefinition.standard());
        assertThatThrownBy(
                        () ->
                                WorkflowDefinition.parse(
                                        json.substring(0, json.length() - 1)
                                                + ",\""
                                                + field
                                                + "\":true}"))
                .hasMessageContaining("exact supported");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{email}",
                "{balance}",
                "<b>Hello</b>",
                "https://example.com",
                "{firstName",
                "{}"
            })
    void unsafeTemplatesAreRejected(String body) {
        var d =
                new WorkflowDefinition(
                        1,
                        "CHECK_IN",
                        6,
                        new WorkflowDefinition.Email("Hello", body),
                        5,
                        "CALL_TASK_IF_NO_RESPONSE_RECORDED");
        assertThatThrownBy(d::validate).isInstanceOf(RuntimeException.class);
    }

    @Test
    void shapeRangesAndCoercionCannotExpandVocabulary() {
        String json = WorkflowDefinition.JSON.writeValueAsString(WorkflowDefinition.standard());
        for (String invalid :
                new String[] {
                    json.replace("CHECK_IN", "BIRTHDAY"),
                    json.replace(":6", ":2"),
                    json.replace(":5", ":31"),
                    json.replace(":5", ":5.7"),
                    json.replace(":5", ":\"5\""),
                    json.replace("CALL_TASK_IF_NO_RESPONSE_RECORDED", "SEND_SMS")
                })
            assertThatThrownBy(() -> WorkflowDefinition.parse(invalid))
                    .isInstanceOf(RuntimeException.class);
    }

    @Test
    void visualShapesAreBoundedAndLegacyConversionPreservesSettings() {
        var legacy = WorkflowDefinition.standard();
        var visual = legacy.visual().validate();
        assertThat(visual.schemaVersion()).isEqualTo(2);
        assertThat(
                        WorkflowDefinition.JSON
                                .readValue(
                                        WorkflowDefinition.JSON.writeValueAsString(visual),
                                        WorkflowDefinition.class)
                                .validate())
                .isEqualTo(visual);
        assertThat(visual.steps().get(2).businessDays()).isEqualTo(legacy.waitBusinessDays());
        var onlyEmail =
                new WorkflowDefinition(
                                6,
                                java.util.List.of(
                                        visual.steps().get(0),
                                        visual.steps().get(1),
                                        visual.steps().get(4)))
                        .validate();
        assertThat(onlyEmail.steps()).hasSize(3);
        var steps = new java.util.ArrayList<>(visual.steps());
        steps.add(
                2,
                new WorkflowDefinition.Step(
                        "wait-reminder", WorkflowDefinition.StepType.WAIT, "Wait", null, 3));
        steps.add(
                3,
                new WorkflowDefinition.Step(
                        "reminder",
                        WorkflowDefinition.StepType.EMAIL,
                        "Reminder",
                        legacy.email(),
                        null));
        assertThat(new WorkflowDefinition(6, steps).validate().steps()).hasSize(7);
        var unknown =
                WorkflowDefinition.JSON
                        .writeValueAsString(onlyEmail)
                        .replace("\"EMAIL\"", "\"SMS\"");
        assertThatThrownBy(() -> WorkflowDefinition.parse(unknown))
                .isInstanceOf(RuntimeException.class);
        var adjacent = new java.util.ArrayList<>(steps);
        adjacent.remove(2);
        assertThatThrownBy(() -> new WorkflowDefinition(6, adjacent).validate())
                .isInstanceOf(RuntimeException.class);
        var excessive = new java.util.ArrayList<>(steps);
        excessive.set(
                2,
                new WorkflowDefinition.Step(
                        "wait-reminder", WorkflowDefinition.StepType.WAIT, "Wait", null, 30));
        assertThatThrownBy(() -> new WorkflowDefinition(6, excessive).validate())
                .hasMessageContaining("total wait");
        var duplicate = new java.util.ArrayList<>(steps);
        duplicate.set(3, steps.get(1));
        assertThatThrownBy(() -> new WorkflowDefinition(6, duplicate).validate())
                .hasMessageContaining("unique stable");
    }
}
