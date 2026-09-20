package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.parser.OpenAPIParser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Validates the checked-in OpenAPI contract and all local component references. */
class OpenApiSchemaValidationTest {

    private static final Path CONTRACT = Path.of("openapi/user-management-v1.yaml");

    @Test
    void contractIsValidAndResolvesItsLocalReferences() {
        ParseOptions options = new ParseOptions();
        options.setResolve(true);
        options.setResolveFully(true);

        SwaggerParseResult result = new OpenAPIParser().readLocation(CONTRACT.toUri().toString(), null, options);

        assertThat(result.getMessages()).as("OpenAPI parser diagnostics").isEmpty();
        assertThat(result.getOpenAPI()).as("parsed OpenAPI contract").isNotNull();
        assertThat(result.getOpenAPI().getPaths()).as("contract paths").isNotEmpty();
        assertThat(result.getOpenAPI().getComponents()).as("contract components").isNotNull();
    }
}
