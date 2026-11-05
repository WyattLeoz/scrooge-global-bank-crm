package com.scrooge.crm.clientmanagement.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import org.apache.catalina.connector.Connector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class AlbTlsConnectorConfigTest {

    private static final String PASSWORD = "test-only-password";
    private static final String CUSTOMIZER = "albTlsConnector";

    @TempDir
    Path dir;

    private Path keystore;
    private WebServer server;

    @BeforeEach
    void makeKeystore() throws Exception {
        keystore = dir.resolve("alb.p12");
        // The same keytool command as the image's docker/alb-tls.sh.
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-noprompt", "-alias", "alb", "-keyalg", "EC", "-groupname", "secp256r1",
                "-sigalg", "SHA256withECDSA", "-validity", "825", "-dname", "CN=test.alb-target",
                "-storetype", "PKCS12", "-keystore", keystore.toString(), "-storepass", PASSWORD, "-keypass", PASSWORD)
                .redirectErrorStream(true).start();
        String output = new String(keytool.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(keytool.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(keytool.exitValue()).as(output).isZero();
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    void theLoadBalancerPortServesHttpsWhileTheUsualPortStaysPlain() throws Exception {
        TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory(0);
        factory.addAdditionalConnectors(AlbTlsConnectorConfig.connector(0, keystore.toString(), PASSWORD));
        server = factory.getWebServer(context -> context.addServlet("scheme", new SchemeServlet()).addMapping("/*"));
        server.start();

        HttpResponse<String> plain = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getPort() + "/")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(plain.statusCode()).isEqualTo(200);
        assertThat(plain.body()).isEqualTo("http");

        int tlsPort = tlsPort();
        for (String protocol : new String[] {"TLSv1.2", "TLSv1.3"}) {
            try (SSLSocket socket = trustAllSocket(tlsPort, protocol)) {
                socket.startHandshake();
                assertThat(socket.getSession().getProtocol()).isEqualTo(protocol);
                X509Certificate certificate = (X509Certificate) socket.getSession().getPeerCertificates()[0];
                assertThat(certificate.getPublicKey().getAlgorithm()).isEqualTo("EC");
                assertThat(certificate.getSubjectX500Principal().getName()).isEqualTo("CN=test.alb-target");
                assertThat(get(socket)).isEqualTo("HTTP/1.1 200|https");
            }
        }
    }

    @Test
    void theEnvironmentVariablesTurnTheConnectorOn() {
        new WebApplicationContextRunner()
                .withPropertyValues("server.tomcat.max-swallow-size=11000000B")
                .withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                        new SystemEnvironmentPropertySource("systemEnvironment", Map.of(
                                "CRM_ALB_TLS_PORT", "8443",
                                "CRM_ALB_TLS_KEYSTORE", keystore.toString(),
                                "CRM_ALB_TLS_KEYSTORE_PASSWORD", PASSWORD))))
                .withUserConfiguration(AlbTlsConnectorConfig.class)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasBean(CUSTOMIZER);
                    TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory(0);
                    @SuppressWarnings("unchecked")
                    WebServerFactoryCustomizer<TomcatServletWebServerFactory> customizer =
                            context.getBean(CUSTOMIZER, WebServerFactoryCustomizer.class);
                    customizer.customize(factory);
                    assertThat(factory.getAdditionalConnectors()).singleElement().satisfies(connector -> {
                        assertThat(connector.getPort()).isEqualTo(8443);
                        assertThat(((org.apache.coyote.http11.AbstractHttp11Protocol<?>) connector.getProtocolHandler()).getMaxSwallowSize())
                                .isEqualTo(11_000_000);
                        assertThat(connector.getSecure()).isTrue();
                        assertThat(connector.findSslHostConfigs()).singleElement()
                                .satisfies(tls -> assertThat(tls.getProtocols()).containsExactlyInAnyOrder("TLSv1.2", "TLSv1.3"));
                    });
                });
    }

    @Test
    void withoutThePortThereIsNoSecondConnector() {
        new WebApplicationContextRunner()
                .withUserConfiguration(AlbTlsConnectorConfig.class)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(CUSTOMIZER));
    }

    @Test
    void aTaskWithoutAWebServerIgnoresThePort() {
        new ApplicationContextRunner()
                .withPropertyValues("crm.alb-tls.port=8443")
                .withUserConfiguration(AlbTlsConnectorConfig.class)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(CUSTOMIZER));
    }

    @Test
    void thePortWithoutAKeystoreStopsStartup() {
        new WebApplicationContextRunner()
                .withPropertyValues("crm.alb-tls.port=8443", "crm.alb-tls.keystore=" + dir.resolve("missing.p12"),
                        "crm.alb-tls.keystore-password=" + PASSWORD)
                .withUserConfiguration(AlbTlsConnectorConfig.class)
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause().hasMessageContaining("CRM_ALB_TLS_KEYSTORE"));
    }

    private int tlsPort() {
        return Arrays.stream(((TomcatWebServer) server).getTomcat().getService().findConnectors())
                .filter(Connector::getSecure)
                .mapToInt(Connector::getLocalPort)
                .findFirst()
                .orElseThrow();
    }

    private static SSLSocket trustAllSocket(int port, String protocol) throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[] {new TrustAll()}, new SecureRandom());
        SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket("127.0.0.1", port);
        socket.setSoTimeout(10_000);
        socket.setEnabledProtocols(new String[] {protocol});
        return socket;
    }

    /** The status code and body of a GET over an open socket, as "{HTTP version} {code}|{body}". */
    private static String get(SSLSocket socket) throws IOException {
        OutputStream out = socket.getOutputStream();
        out.write("GET / HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
        BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
        String status = in.readLine().substring(0, "HTTP/1.1 200".length());
        String line = in.readLine();
        while (line != null && !line.isEmpty()) {
            line = in.readLine();
        }
        return status + "|" + in.readLine();
    }

    /** Answers with the scheme the request arrived on. */
    private static final class SchemeServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
            byte[] body = request.getScheme().getBytes(StandardCharsets.US_ASCII);
            response.setContentType("text/plain");
            response.setContentLength(body.length);
            response.getOutputStream().write(body);
        }
    }

    /** The load balancer does not verify target certificates either. Test only. */
    private static final class TrustAll implements X509TrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
