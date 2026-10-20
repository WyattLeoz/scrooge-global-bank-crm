package com.scrooge.crm.clientmanagement.infrastructure.serialization;

import com.scrooge.crm.clientmanagement.domain.shared.SanitizedJson;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Uses the application-wide, configured mapper for sanitized metadata. */
@Component
public class JacksonSanitizedJson implements SanitizedJson {
    private final ObjectMapper objectMapper;

    public JacksonSanitizedJson(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception failure) {
            throw new IllegalStateException("Could not serialize sanitized metadata", failure);
        }
    }

    @Override
    public Object read(String value) {
        try {
            return objectMapper.readTree(value);
        } catch (Exception failure) {
            throw new IllegalStateException("Stored business-event metadata is not valid JSON", failure);
        }
    }
}
