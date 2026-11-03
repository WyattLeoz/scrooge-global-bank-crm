package com.scrooge.crm.usermanagement.api.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditSourceService;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class AuditEventResponseTest {

    private static final Instant AT = Instant.parse("2026-09-21T00:00:00Z");

    @Test
    void combinedViewMapsUserAccountAndClientEventsWithTheirOwnIdentifiers() {
        UUID user = UUID.randomUUID();
        UUID client = UUID.randomUUID();
        UUID account = UUID.randomUUID();
        var page = AuditEventPage.from(new PageImpl<>(List.of(
                new AuditReadRecord(UUID.randomUUID(), AuditSourceService.USER_MANAGEMENT, "SG", "SYSTEM", user,
                        null, null, "USER_CREATED", AuditOutcome.SUCCEEDED, null, AT, "c1"),
                new AuditReadRecord(UUID.randomUUID(), AuditSourceService.ACCOUNT_MANAGEMENT, "SG", user.toString(),
                        null, client, account, "ACCOUNT_CREATED", AuditOutcome.SUCCEEDED, null, AT, "c2"),
                new AuditReadRecord(UUID.randomUUID(), AuditSourceService.CLIENT_MANAGEMENT, "SG", user.toString(),
                        null, client, null, "CLIENT_AUTHORIZATION_CHECKED", AuditOutcome.DENIED, "USER_INACTIVE",
                        AT, "c3")),
                PageRequest.of(0, 20), 3));

        assertThat(page.items()).extracting(AuditEventResponse::sourceService)
                .containsExactly("USER_MANAGEMENT", "ACCOUNT_MANAGEMENT", "CLIENT_MANAGEMENT");
        assertThat(page.items().get(0).userId()).isEqualTo(user);
        assertThat(page.items().get(1).accountId()).isEqualTo(account);
        assertThat(page.items().get(1).clientId()).isEqualTo(client);
        assertThat(page.items().get(2).reasonCode()).isEqualTo("USER_INACTIVE");
        assertThat(page.items().get(2).outcome()).isEqualTo("DENIED");
        assertThat(page.totalItems()).isEqualTo(3);
    }

    @Test
    void aCaseDeskEventKeepsItsOrigin() {
        UUID caseId = UUID.randomUUID();
        var response = AuditEventResponse.from(new AuditReadRecord(UUID.randomUUID(),
                AuditSourceService.CLIENT_REQUEST_CASE_MANAGEMENT, "sg", "agent-1", null, null, null, null, caseId,
                "CASE_CREATED", AuditOutcome.SUCCEEDED, null, AT, "c4", "AI_PROPOSED"));

        assertThat(response.origin()).isEqualTo("AI_PROPOSED");
        assertThat(response.caseId()).isEqualTo(caseId);
    }

    @Test
    void aLakeEventKeepsItsDetailsAndOtherEventsHaveNone() {
        var lake = AuditEventResponse.from(new AuditReadRecord(UUID.randomUUID(), AuditSourceService.LAKE_EXPORTER, "sg",
                UUID.randomUUID().toString(), null, null, null, null, null, "LAKE_QUESTION_ASKED", AuditOutcome.SUCCEEDED,
                null, AT, "abc123", null, Map.of("rows", 14L, "answerId", "abc123")));
        var user = AuditEventResponse.from(new AuditReadRecord(UUID.randomUUID(), AuditSourceService.USER_MANAGEMENT,
                "SG", "SYSTEM", null, null, null, "USER_CREATED", AuditOutcome.SUCCEEDED, null, AT, "c1"));

        assertThat(lake.sourceService()).isEqualTo("LAKE_EXPORTER");
        assertThat(lake.details()).containsExactly(Map.entry("answerId", "abc123"), Map.entry("rows", 14L));
        assertThat(user.details()).isEmpty();
    }

    @Test
    void responseShapeHasNoPayloadOrDigestField() {
        assertThat(Arrays.stream(AuditEventResponse.class.getRecordComponents()).map(c -> c.getName()))
                .noneMatch(name -> name.toLowerCase().contains("payload") || name.toLowerCase().contains("digest")
                        || name.toLowerCase().contains("cipher"));
    }
}
