package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.ClientAuditRecord;
import com.scrooge.crm.clientmanagement.domain.client.FieldChange;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

@Schema(description = "One client audit event in the Appendix 2 shape. An update or verification lists each changed "
    + "attribute; a create, read or delete has the one attribute \"Client ID\". Attribute names and values are "
    + "\"|\"-joined lists aligned by position; a literal \"|\" or \"\\\" in a value is backslash-escaped.",
    requiredProperties = {"operation", "attributeName", "beforeValue", "afterValue", "agentId", "clientId", "dateTime"})
public record ClientAuditRecordResponse(
    @Schema(description = "What happened to the client record", allowableValues = {"CREATE", "READ", "UPDATE", "DELETE", "VERIFY"})
    String operation,

    @Schema(description = "Changed attributes, \"|\"-joined; \"Client ID\" for a create, read or delete; empty for an "
        + "update or verification recorded before values were kept", example = "First Name|Address")
    String attributeName,

    @Schema(description = "Each attribute's value before, \"|\"-joined; empty where it had none")
    String beforeValue,

    @Schema(description = "Each attribute's value after, \"|\"-joined; empty where it has none")
    String afterValue,

    @Schema(description = "User identifier of whoever made the change")
    String agentId,

    @Schema(description = "Client identifier", format = "uuid")
    UUID clientId,

    @Schema(description = "When the change happened")
    Instant dateTime,

    @Schema(description = "Why, when one was given", nullable = true)
    String reason
) {

    private static final Map<String, String> LABELS = Map.ofEntries(
        Map.entry("clientId", "Client ID"),
        Map.entry("firstName", "First Name"),
        Map.entry("lastName", "Last Name"),
        Map.entry("dateOfBirth", "Date of Birth"),
        Map.entry("gender", "Gender"),
        Map.entry("email", "Email Address"),
        Map.entry("phoneNumber", "Phone Number"),
        Map.entry("address", "Address"),
        Map.entry("city", "City"),
        Map.entry("state", "State"),
        Map.entry("country", "Country"),
        Map.entry("postalCode", "Postal Code"),
        Map.entry("nric", "NRIC/FIN"),
        Map.entry("verificationStatus", "Verification Status"),
        Map.entry("result", "Review Result"),
        Map.entry("reasonCode", "Reason Code")
    );

    public static ClientAuditRecordResponse from(ClientAuditRecord record) {
        List<FieldChange> changes = record.changes();
        return new ClientAuditRecordResponse(
            record.operation().name(),
            joined(changes, change -> LABELS.getOrDefault(change.attribute(), change.attribute())),
            joined(changes, FieldChange::before),
            joined(changes, FieldChange::after),
            record.actorId(),
            record.clientId(),
            record.occurredAt(),
            null
        );
    }

    private static String joined(List<FieldChange> changes, Function<FieldChange, String> value) {
        return String.join("|", changes.stream()
            .map(value)
            .map(text -> text == null ? "" : text.replace("\\", "\\\\").replace("|", "\\|"))
            .toList());
    }
}
