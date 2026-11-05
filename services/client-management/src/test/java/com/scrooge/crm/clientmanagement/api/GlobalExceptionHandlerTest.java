package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.context.ActiveProfiles;

@WebMvcTest(ErrorProbeController.class)
@Import({GlobalExceptionHandler.class, CorrelationIdFilter.class})
@ActiveProfiles("error-probe")
class GlobalExceptionHandlerTest {

    private final MockMvcTester mvc;

    @Autowired
    GlobalExceptionHandlerTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @Test
    void oversizedUploadReturnsActionableProblem() {
        var result = mvc.get().uri("/errors/upload-too-large")
            .header(CorrelationIdFilter.HEADER, "upload-limit-test").exchange();
        assertThat(result).hasStatus(413);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("upload-too-large");
        assertThat(result).bodyJson().extractingPath("$.detail").asString().isEqualTo(
            "Upload too large. Each PDF must be 4.5 MB or smaller and each image 3.75 MB or smaller. Choose smaller files and try again.");
        assertThat(result).bodyJson().extractingPath("$.correlationId").asString().isEqualTo("upload-limit-test");
    }

    @Test
    void notFoundUsesStableProblemContractAndCorrelationId() {
        var result = mvc.get().uri("/errors/not-found")
            .header(CorrelationIdFilter.HEADER, "test-correlation-1")
            .exchange();

        assertThat(result)
            .hasStatus(HttpStatus.NOT_FOUND)
            .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
            .hasHeader(CorrelationIdFilter.HEADER, "test-correlation-1");
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("client-not-found");
        assertThat(result).bodyJson().extractingPath("$.correlationId").asString()
            .isEqualTo("test-correlation-1");
    }

    @Test
    void unmappedRouteUsesNotFoundProblemInsteadOfInternalError() {
        var result = mvc.get().uri("/api/v1").exchange();

        assertThat(result)
            .hasStatus(HttpStatus.NOT_FOUND)
            .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
    }

    @Test
    void unsafeCorrelationIdIsReplaced() {
        var result = mvc.get().uri("/errors/forbidden")
            .header(CorrelationIdFilter.HEADER, "unsafe value with spaces")
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).headers().hasHeaderSatisfying(
            CorrelationIdFilter.HEADER,
            values -> {
                assertThat(values).hasSize(1);
                assertThat(values.getFirst()).matches("[0-9a-f-]{36}");
            }
        );
    }

    @Test
    void beanValidationReturnsSafeFieldErrorsWithoutRejectedValue() {
        var result = mvc.post().uri("/errors/body")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"\"}")
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
            .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[0].field").asString().isEqualTo("name");
        assertThat(result).bodyJson().doesNotHavePath("$.errors[0].rejectedValue");
    }

    @Test
    void malformedJsonUsesMalformedRequestCode() {
        var result = mvc.post().uri("/errors/body")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{not-json")
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @Test
    void conflictStaleDependencyAndUnexpectedFailuresAreMapped() {
        assertProblem("/errors/conflict", 409, "resource-conflict");
        assertProblem("/errors/stale", 409, "stale-version");
        assertProblem("/errors/dependency", 503, "dependency-unavailable");
        assertProblem("/errors/unexpected", 500, "internal-error");
    }

    private void assertProblem(String uri, int status, String code) {
        var result = mvc.get().uri(uri).exchange();
        assertThat(result).hasStatus(status).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo(code);
    }

}
