package com.scrooge.crm.clientmanagement.infrastructure.web;

import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.catalina.connector.Connector;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * An HTTPS port for the internal load balancer, beside the plain HTTP port that other services
 * use through Cloud Map. It opens only when {@code crm.alb-tls.port} (env {@code CRM_ALB_TLS_PORT})
 * is set; the container's {@code alb-tls.sh} then makes a self-signed key at start and passes its
 * PKCS12 keystore as {@code CRM_ALB_TLS_KEYSTORE} and {@code CRM_ALB_TLS_KEYSTORE_PASSWORD}.
 * The load balancer does not check target certificates, so the certificate only has to exist.
 * TLS 1.2 stays on because the load balancer's default target policy offers nothing newer.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty("crm.alb-tls.port")
public class AlbTlsConnectorConfig {

    static final String KEY_ALIAS = "alb";

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> albTlsConnector(Environment environment) {
        int port = environment.getRequiredProperty("crm.alb-tls.port", Integer.class);
        String keystore = environment.getProperty("crm.alb-tls.keystore", "");
        String password = environment.getProperty("crm.alb-tls.keystore-password", "");
        if (keystore.isBlank() || password.isEmpty() || !Files.isReadable(Path.of(keystore))) {
            throw new IllegalStateException("crm.alb-tls.port is set, but no readable keystore and password were given "
                    + "in CRM_ALB_TLS_KEYSTORE and CRM_ALB_TLS_KEYSTORE_PASSWORD (the image's alb-tls.sh makes them)");
        }
        // Additional connectors do not receive Boot's primary-connector Tomcat settings.
        int maxSwallowSize = Math.toIntExact(org.springframework.util.unit.DataSize.parse(
                environment.getProperty("server.tomcat.max-swallow-size", "2MB")).toBytes());
        return factory -> {
            Connector connector = connector(port, keystore, password);
            connector.setProperty("maxSwallowSize", Integer.toString(maxSwallowSize));
            factory.addAdditionalConnectors(connector);
        };
    }

    static Connector connector(int port, String keystore, String password) {
        Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
        connector.setPort(port);
        connector.setScheme("https");
        connector.setSecure(true);
        connector.setProperty("SSLEnabled", "true");
        SSLHostConfig tls = new SSLHostConfig();
        tls.setProtocols("TLSv1.2+TLSv1.3");
        SSLHostConfigCertificate certificate = new SSLHostConfigCertificate(tls, SSLHostConfigCertificate.Type.EC);
        certificate.setCertificateKeystoreFile(keystore);
        certificate.setCertificateKeystorePassword(password);
        certificate.setCertificateKeystoreType("PKCS12");
        certificate.setCertificateKeyAlias(KEY_ALIAS);
        tls.addCertificate(certificate);
        connector.addSslHostConfig(tls);
        return connector;
    }
}
