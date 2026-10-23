package com.scrooge.crm.clientmanagement.infrastructure.cognito;

import com.scrooge.crm.clientmanagement.ClientManagementApplication;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.util.Base64;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Test-classpath-only process launcher; production configuration and token validators remain unchanged. */
public final class OutreachHttpFixtureApplication {
    public static void main(String[] args) {
        var context = SpringApplication.run(new Class<?>[]{ClientManagementApplication.class, FixtureTokens.class}, args);
        // Opt-in, loopback-only source-owned test control. This class is absent from production jars.
        var environment = context.getEnvironment();
        if (environment.containsProperty("fixture.control-port")) {
            try {
                var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",
                    environment.getRequiredProperty("fixture.control-port", Integer.class)), 0);
                server.createContext("/reassign", exchange -> {
                    int status = 403;
                    if ("POST".equals(exchange.getRequestMethod()) && environment.getRequiredProperty("fixture.control-key").equals(exchange.getRequestHeaders().getFirst("X-Fixture-Key"))) {
                        try {
                            var mapper = context.getBean(tools.jackson.databind.ObjectMapper.class);
                            var input = mapper.readTree(exchange.getRequestBody().readAllBytes());
                            var tx = new org.springframework.transaction.support.TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class));
                            tx.executeWithoutResult(ignored -> {
                                var client = context.getBean(com.scrooge.crm.clientmanagement.domain.client.ClientRepository.class)
                                    .findWithLockByClientId(java.util.UUID.fromString(input.path("clientId").asText())).orElseThrow();
                                client.transferOwnership(input.path("owner").asText(), java.time.Instant.now());
                            });
                            status = 200;
                        } catch (Exception failure) { status = 500; }
                    }
                    exchange.sendResponseHeaders(status, -1); exchange.close();
                });
                server.start();
                context.addApplicationListener((org.springframework.context.ApplicationListener<org.springframework.context.event.ContextClosedEvent>) event -> server.stop(0));
            } catch (java.io.IOException failure) { context.close(); throw new IllegalStateException(failure); }
        }
    }
    @TestConfiguration(proxyBeanMethods = false)
    public static class FixtureTokens {
        @Bean @Primary JwtDecoder fixtureDecoder(CognitoProperties properties, Environment environment) throws Exception {
            byte[] encoded = Base64.getDecoder().decode(environment.getRequiredProperty("fixture.public-key"));
            var key = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encoded));
            var decoder = NimbusJwtDecoder.withPublicKey(key).build();
            decoder.setJwtValidator(CognitoJwtConfig.tokenValidator(properties, Clock.systemUTC()));
            return decoder;
        }
    }
}
