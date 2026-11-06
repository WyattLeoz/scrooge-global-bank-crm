package com.scrooge.crm.clientrequest.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** Against a plain-HTTP server on a real local socket, as Vexa is reached in dev. */
class HttpClientConfigTest {
    private HttpServer server;
    private final List<Map<String, List<String>>> headers = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/bots", exchange -> {
            headers.add(Map.copyOf(exchange.getRequestHeaders()));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = "{\"id\":1}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach void stop() { server.stop(0); }

    @Test
    void aPostOverPlainHttpIsSentAsHttp11WithoutAnUpgradeAndKeepsItsBody() {
        String answer = new HttpClientConfig().outboundRestClient().post()
            .uri("http://127.0.0.1:" + server.getAddress().getPort() + "/bots")
            .contentType(MediaType.APPLICATION_JSON).body("{\"platform\":\"google_meet\"}")
            .retrieve().body(String.class);

        assertThat(answer).isEqualTo("{\"id\":1}");
        assertThat(bodies).containsExactly("{\"platform\":\"google_meet\"}");
        assertThat(headers.getFirst().keySet()).map(String::toLowerCase).doesNotContain("upgrade", "http2-settings");
    }
}
