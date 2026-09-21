package com.scrooge.crm.accountmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Production machine credentials must come from the deployment. Each is a
 * placeholder without a default, so a missing variable stops startup instead of
 * silently using a fallback.
 */
class ProductionCredentialConfigurationTest {
	private static final String REQUIRED = "\\$\\{[A-Z0-9_]+}";
	private static final String REGISTRATION = "spring.security.oauth2.client.registration.";

	@Test
	void everyMachineRegistrationCredentialIsRequiredFromTheEnvironment() throws IOException {
		Map<String, String> production = productionProfile();

		for (String registration : List.of("user-management", "user-management-audit", "client-management")) {
			assertThat(production.get(REGISTRATION + registration + ".client-id")).matches(REQUIRED);
			assertThat(production.get(REGISTRATION + registration + ".client-secret")).matches(REQUIRED);
		}
		assertThat(production.keySet().stream().filter(key -> key.endsWith(".client-secret")))
				.allSatisfy(key -> assertThat(production.get(key)).matches(REQUIRED));
	}

	@Test
	void tokenEndpointCallerIdentityAndLegalEntityAreRequired() throws IOException {
		Map<String, String> production = productionProfile();

		assertThat(production.get("spring.security.oauth2.client.provider.cognito-machine.token-uri"))
				.matches(REQUIRED);
		assertThat(production.get("crm.security.client-management-client-id")).matches(REQUIRED);
		assertThat(production.get("crm.security.legal-entity-id")).matches(REQUIRED);
	}

	private static Map<String, String> productionProfile() throws IOException {
		Iterable<Object> documents = new Yaml()
				.loadAll(Files.readString(Path.of("src/main/resources/application.yml")));
		List<Map<String, String>> profiles = StreamSupport.stream(documents.spliterator(), false)
				.map(document -> flatten("", document, new TreeMap<>()))
				.filter(document -> "!local".equals(document.get("spring.config.activate.on-profile"))).toList();
		assertThat(profiles).hasSize(1);
		return profiles.getFirst();
	}

	private static Map<String, String> flatten(String prefix, Object value, Map<String, String> into) {
		if (value instanceof Map<?, ?> map) {
			map.forEach(
					(key, child) -> flatten(prefix.isEmpty() ? String.valueOf(key) : prefix + "." + key, child, into));
		} else {
			into.put(prefix, String.valueOf(value));
		}
		return into;
	}
}
