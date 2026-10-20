package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.client.ClientValidationException;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GenderTest {

    @Test
    void exactAppendixValuesAreAccepted() {
        assertThat(Gender.fromExternalValue("Male")).isEqualTo(Gender.MALE);
        assertThat(Gender.fromExternalValue("Female")).isEqualTo(Gender.FEMALE);
        assertThat(Gender.fromExternalValue("Non-binary")).isEqualTo(Gender.NON_BINARY);
        assertThat(Gender.fromExternalValue("prefer not to say")).isEqualTo(Gender.PREFER_NOT_TO_SAY);
    }

    @Test
    void differentlyCasedValueIsRejected() {
        assertThatThrownBy(() -> Gender.fromExternalValue("male"))
            .isInstanceOf(ClientValidationException.class);
    }
}

