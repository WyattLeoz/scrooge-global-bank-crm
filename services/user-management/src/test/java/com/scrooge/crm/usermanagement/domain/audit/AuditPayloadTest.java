package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;
import com.scrooge.crm.usermanagement.domain.session.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class AuditPayloadTest {

    @Test
    void anEmptyPayloadIsAnEmptyJsonObject() {
        assertThat(AuditPayload.empty().json()).isEqualTo("{}");
        assertThat(AuditPayload.empty().isEmpty()).isTrue();
    }

    @Test
    void anEmptyChangeSetProducesTheEmptyPayload() {
        assertThat(AuditPayload.of(AuditChangeSet.empty())).isEqualTo(AuditPayload.empty());
    }

    @Test
    void payloadMirrorsItsChangeSet() {
        AuditChangeSet changes = AuditChangeSet.of(new AuditChange(AuditField.ROLE, "AGENT", "ADMIN"));

        assertThat(AuditPayload.of(changes).json()).isEqualTo(changes.asJson());
        assertThat(AuditPayload.of(changes).isEmpty()).isFalse();
    }

    @Test
    void aStoredPayloadMustBeAJsonObject() {
        assertThatIllegalArgumentException().isThrownBy(() -> AuditPayload.stored("not json"));
        assertThatIllegalArgumentException().isThrownBy(() -> AuditPayload.stored("[]"));
        assertThat(AuditPayload.stored("  {\"ROLE\":{}}  ").json()).isEqualTo("{\"ROLE\":{}}");
    }

    @Test
    void toStringRevealsLengthButNeverContent() {
        AuditPayload payload = AuditPayload.of(
                AuditChangeSet.of(AuditChange.set(AuditField.EMAIL, "secret@example.invalid")));

        assertThat(payload.toString())
                .startsWith("AuditPayload[length=")
                .doesNotContain("secret@example.invalid")
                .doesNotContain("EMAIL");
    }
}
