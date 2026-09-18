package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;
import com.scrooge.crm.usermanagement.domain.session.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AuditChangeTest {

    @Test
    void missingFieldIsRejected() {
        assertThatThrownBy(() -> new AuditChange(null, "a", "b"))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void aChangeWhoseBeforeEqualsAfterIsRejected() {
        // The no-op rule at the value level: a caller cannot assemble a change set
        // that looks non-empty while recording nothing.
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new AuditChange(AuditField.ROLE, "AGENT", "AGENT"))
                .withMessageContaining("no-op");
    }

    @Test
    void twoAbsentSidesAreAlsoANoOp() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new AuditChange(AuditField.EMAIL, null, null));
    }

    @Test
    void anAbsentSideBecomesTheEmptyString() {
        assertThat(AuditChange.set(AuditField.ROLE, "ADMIN").before()).isEmpty();
        assertThat(AuditChange.cleared(AuditField.ROLE, "AGENT").after()).isEmpty();
        assertThat(new AuditChange(AuditField.EMAIL, null, "new@example.invalid").before()).isEmpty();
    }

    @Test
    void aValueAtTheLengthLimitIsAcceptedAndOneOverIsRejected() {
        String atLimit = "x".repeat(AuditChange.MAX_VALUE_LENGTH);
        assertThat(AuditChange.set(AuditField.FIRST_NAME, atLimit).after()).hasSize(256);

        String overLimit = "x".repeat(AuditChange.MAX_VALUE_LENGTH + 1);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AuditChange.set(AuditField.FIRST_NAME, overLimit))
                .withMessageContaining("256");
    }
}
