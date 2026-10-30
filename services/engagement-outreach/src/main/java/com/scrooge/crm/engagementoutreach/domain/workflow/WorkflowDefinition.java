package com.scrooge.crm.engagementoutreach.domain.workflow;

import com.scrooge.crm.engagementoutreach.domain.admin.AdminValidationException;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;
import java.util.regex.Pattern;

/** V1 is a sequence with fixed slots, never executable model code or a graph. */
@com.fasterxml.jackson.annotation.JsonInclude(
        com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
public record WorkflowDefinition(
        int schemaVersion,
        String trigger,
        int noSuccessfulContactMonths,
        Email email,
        @com.fasterxml.jackson.annotation.JsonInclude(
                        com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
                Integer waitBusinessDays,
        String followUp,
        java.util.List<Step> steps) {
    public WorkflowDefinition(
            int schemaVersion,
            String trigger,
            int months,
            Email email,
            int waitDays,
            String followUp) {
        this(schemaVersion, trigger, months, email, waitDays, followUp, null);
    }

    public WorkflowDefinition(int months, java.util.List<Step> steps) {
        this(2, "CHECK_IN", months, null, null, null, java.util.List.copyOf(steps));
    }

    public enum StepType {
        ELIGIBILITY,
        EMAIL,
        WAIT,
        CALL_TASK,
        END
    }

    @com.fasterxml.jackson.annotation.JsonInclude(
            com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record Step(String id, StepType type, String name, Email email, Integer businessDays) {}

    public static WorkflowDefinition visualStandard() {
        return standard().visual();
    }

    public WorkflowDefinition visual() {
        return schemaVersion == 2
                ? this
                : new WorkflowDefinition(noSuccessfulContactMonths, effectiveSteps());
    }

    public java.util.List<Step> effectiveSteps() {
        if (schemaVersion == 2) return steps;
        return java.util.List.of(
                new Step("eligibility", StepType.ELIGIBILITY, "Check eligibility", null, null),
                new Step("email-1", StepType.EMAIL, "Check-in email", email, null),
                new Step("wait-1", StepType.WAIT, "Wait before follow-up", null, waitBusinessDays),
                new Step("call-1", StepType.CALL_TASK, "Follow-up call", null, null),
                new Step("end", StepType.END, "End", null, null));
    }

    public Email firstEmail() {
        return effectiveSteps().stream()
                .filter(s -> s.type() == StepType.EMAIL)
                .findFirst()
                .orElseThrow()
                .email();
    }

    public record Email(String subject, String body) {}

    public static final JsonMapper JSON =
            JsonMapper.builder()
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .disable(tools.jackson.databind.MapperFeature.ALLOW_COERCION_OF_SCALARS)
                    .build();
    private static final Set<String> FIELDS = Set.of("firstName", "agentName");

    public static WorkflowDefinition standard() {
        return new WorkflowDefinition(
                1,
                "CHECK_IN",
                6,
                new Email(
                        "Checking in, {firstName}",
                        "Hello {firstName},\n"
                            + "It has been a while since we spoke. If there is anything I can help"
                            + " with, please contact your agent.\n"
                            + "{agentName}"),
                5,
                "CALL_TASK_IF_NO_RESPONSE_RECORDED");
    }

    public WorkflowDefinition validate() {
        if (schemaVersion == 2) return validateSteps();
        if (steps != null) throw invalid("steps", "Version 1 cannot contain visual steps");
        if (schemaVersion != 1
                || !"CHECK_IN".equals(trigger)
                || !"CALL_TASK_IF_NO_RESPONSE_RECORDED".equals(followUp)) {
            throw invalid(
                    "definition",
                    "Only v1 Check-in: eligibility → email → business-day wait → call task if no"
                            + " response recorded → end is supported");
        }
        if (noSuccessfulContactMonths < 3 || noSuccessfulContactMonths > 12)
            throw invalid(
                    "noSuccessfulContactMonths",
                    "Use 3–12 calendar months; this audience condition does not redefine Quiet or"
                            + " Dormant");
        if (waitBusinessDays == null || waitBusinessDays < 1 || waitBusinessDays > 30)
            throw invalid("waitBusinessDays", "Use 1–30 business days");
        if (email == null) throw invalid("email", "An email template is required");
        text("email.subject", email.subject(), 150);
        text("email.body", email.body(), 4000);
        if (email.subject().contains("\n") || email.subject().contains("\r"))
            throw invalid("email.subject", "Use one line");
        return this;
    }

    private WorkflowDefinition validateSteps() {
        if (!"CHECK_IN".equals(trigger)
                || email != null
                || waitBusinessDays != null
                || followUp != null)
            throw invalid(
                    "definition",
                    "Version 2 uses CHECK_IN and steps only; legacy settings are not allowed");
        if (noSuccessfulContactMonths < 3 || noSuccessfulContactMonths > 12)
            throw invalid("noSuccessfulContactMonths", "Use 3–12 calendar months");
        if (steps == null || steps.size() < 3 || steps.size() > 7)
            throw invalid(
                    "steps",
                    "Use eligibility, one or two emails, waits between actions, optional final call"
                        + " task, and End (3–7 steps)");
        var ids = new java.util.HashSet<String>();
        int emails = 0, calls = 0, totalWait = 0;
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            if (step == null
                    || step.type() == null
                    || step.id() == null
                    || !step.id().matches("[a-z][a-z0-9-]{0,39}")
                    || !ids.add(step.id()))
                throw invalid(
                        "steps",
                        "Each supported step needs a unique stable ID (lowercase letters, digits,"
                            + " hyphens, up to 40 characters)");
            if (step.name() == null || step.name().isBlank() || step.name().length() > 80)
                throw invalid(
                        "steps." + step.id() + ".name",
                        "Use a readable step name up to 80 characters");
            if (step.type() != StepType.EMAIL && step.email() != null
                    || step.type() != StepType.WAIT && step.businessDays() != null)
                throw invalid("steps." + step.id(), "Settings must match the step type");
            if (step.type() == StepType.EMAIL) {
                emails++;
                validateEmail(step.email());
            }
            if (step.type() == StepType.CALL_TASK) {
                calls++;
                if (i != steps.size() - 2)
                    throw invalid("steps", "The call task must be the final action");
            }
            if (step.type() == StepType.WAIT) {
                if (step.businessDays() == null
                        || step.businessDays() < 1
                        || step.businessDays() > 30)
                    throw invalid(
                            "steps." + step.id() + ".businessDays", "Wait 1–30 business days");
                totalWait += step.businessDays();
            }
            if (i == 0 && (step.type() != StepType.ELIGIBILITY || !step.id().equals("eligibility")))
                throw invalid("steps", "Eligibility is locked first");
            if (i == steps.size() - 1 && (step.type() != StepType.END || !step.id().equals("end")))
                throw invalid("steps", "End is locked last");
            if (i > 0 && i < steps.size() - 1) {
                boolean actionSlot = i % 2 == 1;
                if (actionSlot
                        ? step.type() != StepType.EMAIL && step.type() != StepType.CALL_TASK
                        : step.type() != StepType.WAIT)
                    throw invalid(
                            "steps",
                            "Start with an email, then alternate waits and actions; no adjacent"
                                + " actions or unused waits");
            }
        }
        if (steps.get(1).type() != StepType.EMAIL
                || steps.size() % 2 == 0
                || emails < 1
                || emails > 2
                || calls > 1
                || totalWait > 30)
            throw invalid(
                    "steps",
                    "One required email, at most one reminder and one final call task; total wait"
                        + " cannot exceed 30 business days");
        return this;
    }

    private static void validateEmail(Email template) {
        if (template == null) throw invalid("email", "An email template is required");
        text("email.subject", template.subject(), 150);
        text("email.body", template.body(), 4000);
        if (template.subject().contains("\n") || template.subject().contains("\r"))
            throw invalid("email.subject", "Use one line");
    }

    private static void text(String field, String value, int max) {
        if (value == null || value.isBlank() || value.length() > max)
            throw invalid(field, "Required, maximum " + max + " characters");
        var matcher = Pattern.compile("\\{([^{}]+)}").matcher(value);
        while (matcher.find())
            if (!FIELDS.contains(matcher.group(1)))
                throw invalid(field, "Unknown merge field: " + matcher.group(1));
        String plain = value.replace("{firstName}", "").replace("{agentName}", "");
        if (plain.contains("{")
                || plain.contains("}")
                || Pattern.compile("<|>|https?://|www\\.", Pattern.CASE_INSENSITIVE)
                        .matcher(plain)
                        .find())
            throw invalid(
                    field,
                    "Plain text only, with {firstName} and {agentName}; links and markup are"
                            + " unsupported");
    }

    public static WorkflowDefinition parse(String json) {
        try {
            return JSON.readValue(json, WorkflowDefinition.class).validate();
        } catch (AdminValidationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw invalid("definition", "Use the exact supported workflow fields and value types");
        }
    }

    public String render(String text, String displayName, String agent) {
        return text.replace("{firstName}", displayName.strip().split("\\s+")[0])
                .replace("{agentName}", agent);
    }

    /**
     * Mon–Fri, excluding the acceptance date, same local wall time; holidays are not excluded in
     * v1.
     */
    public Instant dueAfter(Instant acceptedAt, ZoneId zone) {
        return dueAfter(acceptedAt, zone, waitBusinessDays);
    }

    public static Instant dueAfter(Instant acceptedAt, ZoneId zone, int days) {
        var due = acceptedAt.atZone(zone);
        for (int remaining = days; remaining > 0; ) {
            due = due.plusDays(1);
            if (due.getDayOfWeek() != DayOfWeek.SATURDAY && due.getDayOfWeek() != DayOfWeek.SUNDAY)
                remaining--;
        }
        return due.toInstant();
    }

    static AdminValidationException invalid(String field, String message) {
        return new AdminValidationException(field, message);
    }
}
