package com.quantumlock.tls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.time.Instant;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManagerFactory;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The real web server with TLS switched on (KAN-59), the way the settings file does it: TLS_ENABLED and the two
 * PEM files, made by {@link LocalCertificate}. A client that trusts exactly that certificate gets through, over
 * TLS 1.3. Every other way in is closed: plain HTTP, TLS 1.2, a client that trusts the usual certificate
 * authorities and a client that trusts another certificate from the same command.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class TlsServerTest {

    static LocalCertificate served;

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void tlsSettings(DynamicPropertyRegistry registry) throws Exception {
        served = LocalCertificate.create(Instant.now());
        // A folder name with a space, as in C:\Users\First Last.
        Path dir = Files.createTempDirectory("quantumlock tls test");
        dir.toFile().deleteOnExit();
        Path key = Files.writeString(dir.resolve("tls-key.pem"), served.privateKeyPem());
        Path certificate = Files.writeString(dir.resolve("tls-cert.pem"), served.certificatePem());
        key.toFile().deleteOnExit();
        certificate.toFile().deleteOnExit();
        registry.add("TLS_ENABLED", () -> "true");
        registry.add("TLS_CERTIFICATE", () -> certificate.toString().replace('\\', '/'));
        registry.add("TLS_PRIVATE_KEY", () -> key.toString().replace('\\', '/'));
    }

    @Test
    void aClientThatTrustsTheCertificateGetsThroughOverTls13() throws Exception {
        for (String host : new String[] {"127.0.0.1", "localhost"}) {
            HttpResponse<String> response = client(trusting(served.certificatePem()), null).send(health("https", host),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"status\":\"UP\"");
            assertThat(response.sslSession().orElseThrow().getProtocol()).isEqualTo("TLSv1.3");
        }
    }

    @Test
    void noBrowserIsToldToUseHttpsForEveryLocalAddress() throws Exception {
        // Strict-Transport-Security would make a browser refuse plain http://localhost on every port for a year,
        // also for other programs on this computer. The API never redirects from http, so it has no use here.
        HttpResponse<String> response = client(trusting(served.certificatePem()), null).send(health("https", "localhost"),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.headers().firstValue("Strict-Transport-Security")).isEmpty();
    }

    @Test
    void plainHttpGetsNoAnswerFromTheApi() {
        try {
            HttpResponse<String> response = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(5)).build()
                    .send(health("http", "127.0.0.1"), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(response.body()).doesNotContain("\"status\"");
        } catch (IOException | InterruptedException refused) {
            // Closing the connection is as good as the 400.
        }
    }

    @Test
    void tls12IsRefused() throws Exception {
        SSLParameters onlyTls12 = new SSLParameters();
        onlyTls12.setProtocols(new String[] {"TLSv1.2"});

        assertThatThrownBy(() -> client(trusting(served.certificatePem()), onlyTls12)
                .send(health("https", "127.0.0.1"), HttpResponse.BodyHandlers.ofString()))
                .isInstanceOf(IOException.class);
    }

    @Test
    void aClientThatTrustsTheUsualAuthoritiesRefusesTheServer() throws Exception {
        assertThatThrownBy(() -> client(SSLContext.getDefault(), null)
                .send(health("https", "127.0.0.1"), HttpResponse.BodyHandlers.ofString()))
                .isInstanceOf(IOException.class);
    }

    @Test
    void aClientThatTrustsAnotherCertificateRefusesTheServer() throws Exception {
        LocalCertificate other = LocalCertificate.create(Instant.now());

        assertThatThrownBy(() -> client(trusting(other.certificatePem()), null)
                .send(health("https", "127.0.0.1"), HttpResponse.BodyHandlers.ofString()))
                .isInstanceOf(IOException.class);
    }

    private HttpRequest health(String scheme, String host) {
        return HttpRequest.newBuilder(URI.create(scheme + "://" + host + ":" + port + "/api/v1/health"))
                .timeout(Duration.ofSeconds(10)).build();
    }

    private static HttpClient client(SSLContext context, SSLParameters parameters) {
        HttpClient.Builder builder = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5)).sslContext(context);
        if (parameters != null) {
            builder.sslParameters(parameters);
        }
        return builder.build();
    }

    private static SSLContext trusting(String certificatePem) throws Exception {
        KeyStore trusted = KeyStore.getInstance(KeyStore.getDefaultType());
        trusted.load(null, null);
        trusted.setCertificateEntry("trusted", CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(certificatePem.getBytes(StandardCharsets.US_ASCII))));
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trusted);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        return context;
    }
}
