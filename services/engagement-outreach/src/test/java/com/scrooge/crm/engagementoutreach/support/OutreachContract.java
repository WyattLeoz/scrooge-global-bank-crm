package com.scrooge.crm.engagementoutreach.support;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The published API contract, {@code openapi/engagement-outreach-v1.yaml}, as a JSON tree. */
public final class OutreachContract {

    public static final Path FILE = Path.of("openapi/engagement-outreach-v1.yaml");

    private OutreachContract() {
    }

    public static JsonNode load() throws IOException {
        try (Reader reader = Files.newBufferedReader(FILE)) {
            Object yaml = new Yaml().load(reader);
            return JsonMapper.builder().build().valueToTree(yaml);
        }
    }
}
