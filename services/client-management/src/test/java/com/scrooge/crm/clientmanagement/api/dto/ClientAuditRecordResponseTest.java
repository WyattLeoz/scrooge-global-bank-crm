package com.scrooge.crm.clientmanagement.api.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.client.ClientAuditRecord;
import com.scrooge.crm.clientmanagement.domain.client.FieldChange;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClientAuditRecordResponseTest {

    private static final UUID CLIENT = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    private static final Instant AT = Instant.parse("2026-11-03T01:00:00Z");

    @Test
    void anUpdateReadsAsInAppendixTwo() {
        ClientAuditRecordResponse response = ClientAuditRecordResponse.from(record(AuditAction.UPDATE, List.of(
            new FieldChange("firstName", "LEE", "TAN"),
            new FieldChange("address", "ABC", "XX"))));

        assertThat(response.operation()).isEqualTo("UPDATE");
        assertThat(response.attributeName()).isEqualTo("First Name|Address");
        assertThat(response.beforeValue()).isEqualTo("LEE|ABC");
        assertThat(response.afterValue()).isEqualTo("TAN|XX");
        assertThat(response.agentId()).isEqualTo("agent-1");
        assertThat(response.clientId()).isEqualTo(CLIENT);
        assertThat(response.dateTime()).isEqualTo(AT);
    }

    @Test
    void theClientIdAttributeHasItsLabel() {
        ClientAuditRecordResponse response = ClientAuditRecordResponse.from(record(AuditAction.CREATE,
            List.of(new FieldChange("clientId", null, CLIENT.toString()))));

        assertThat(response.attributeName()).isEqualTo("Client ID");
        assertThat(response.beforeValue()).isEmpty();
        assertThat(response.afterValue()).isEqualTo(CLIENT.toString());
    }

    @Test
    void aPipeOrBackslashInAValueIsEscaped() {
        ClientAuditRecordResponse response = ClientAuditRecordResponse.from(record(AuditAction.UPDATE,
            List.of(new FieldChange("address", "A|B", "C\\D"))));

        assertThat(response.beforeValue()).isEqualTo("A\\|B");
        assertThat(response.afterValue()).isEqualTo("C\\\\D");
    }

    private static ClientAuditRecord record(AuditAction action, List<FieldChange> changes) {
        return new ClientAuditRecord(UUID.randomUUID(), action, changes, "agent-1", CLIENT, AT);
    }
}
