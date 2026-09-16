package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import com.scrooge.crm.usermanagement.domain.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.PasswordResetService;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(PasswordResetController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {AuthorizationCheckService.class, JwtDecoder.class, PasswordResetService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class PasswordResetControllerTest {

    private final MockMvcTester mvc;
    private final PasswordResetService resets;

    PasswordResetControllerTest(MockMvcTester mvc, PasswordResetService resets) {
        this.mvc = mvc;
        this.resets = resets;
    }

    @Test
    void acceptsAnAnonymousWellFormedRequest() {
        assertThat(mvc.post().uri("/api/v1/password-reset-requests")
                        .contentType("application/json").content("{\"email\":\"ada@example.test\"}"))
                .hasStatus(202);
        verify(resets).request(eq("ada@example.test"), any());
    }

    @Test
    void rejectsAMalformedEmailWithoutCallingTheService() {
        assertThat(mvc.post().uri("/api/v1/password-reset-requests")
                        .contentType("application/json").content("{\"email\":\"not-an-email\"}"))
                .hasStatus(400);
    }
}
