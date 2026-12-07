package com.quantumlock.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The trusted certificate setting against stand-in HTTPS servers on 127.0.0.1, each with a certificate no
 * certificate authority signed (made by the JDK's keytool): the client reaches the server whose certificate it was
 * given, and sends nothing, not even the API key, to any other.
 */
class TrustedCertificateTest {

    static final String API_KEY = "ql_test_" + "A".repeat(43);
    static final String SETTINGS = "{\"defaultGracePeriodDays\":3,\"maxGracePeriodDays\":30}";

    @TempDir
    static Path dir;

    /** The API: a certificate for 127.0.0.1 and localhost. */
    static Identity api;
    /** Another server, with the same names in a certificate of its own. */
    static Identity impostor;
    /** A certificate for another name only. */
    static Identity otherName;

    @BeforeAll
    static void makeCertificates() throws Exception {
        api = Identity.create(dir, "api", "SAN=dns:localhost,ip:127.0.0.1");
        impostor = Identity.create(dir, "impostor", "SAN=dns:localhost,ip:127.0.0.1");
        otherName = Identity.create(dir, "other-name", "SAN=dns:quantumlock.example.com");
    }

    @Test
    void reachesTheServerWhoseCertificateItWasGiven() throws Exception {
        try (TlsApi server = new TlsApi(api); QuantumLockClient client = client(server, api.certificate)) {
            assertThat(client.rotationSettings()).isEqualTo(new RotationSettings(3, 30));
            assertThat(server.requests.get()).isEqualTo(1);
        }
    }

    @Test
    void sendsNothingToAServerWithAnotherCertificate() throws Exception {
        try (TlsApi server = new TlsApi(impostor); QuantumLockClient client = client(server, api.certificate)) {
            assertThatThrownBy(client::rotationSettings).isInstanceOf(QuantumLockTransportException.class);
            assertThat(server.requests.get()).isZero();
        }
    }

    @Test
    void theServersNameIsStillChecked() throws Exception {
        try (TlsApi server = new TlsApi(otherName); QuantumLockClient client = client(server, otherName.certificate)) {
            assertThatThrownBy(client::rotationSettings).isInstanceOf(QuantumLockTransportException.class);
            assertThat(server.requests.get()).isZero();
        }
    }

    @Test
    void withoutTheSettingACertificateNoAuthoritySignedIsRefused() throws Exception {
        try (TlsApi server = new TlsApi(api);
                QuantumLockClient client = QuantumLockClient.builder().apiUrl(server.url()).apiKey(API_KEY)
                        .requestTimeout(Duration.ofSeconds(5)).build()) {
            assertThatThrownBy(client::rotationSettings).isInstanceOf(QuantumLockTransportException.class);
            assertThat(server.requests.get()).isZero();
        }
    }

    @Test
    void aFileWithTwoCertificatesTrustsBoth() throws Exception {
        Path both = dir.resolve("both.pem");
        Files.writeString(both, Files.readString(impostor.certificate) + Files.readString(api.certificate));
        try (TlsApi server = new TlsApi(api); QuantumLockClient client = client(server, both)) {
            assertThat(client.rotationSettings()).isEqualTo(new RotationSettings(3, 30));
        }
    }

    @Test
    void isRefusedForPlainHttp() {
        assertThatThrownBy(() -> QuantumLockClient.builder().apiUrl("http://127.0.0.1:8080").apiKey(API_KEY)
                .trustedCertificate(api.certificate).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("https://");
    }

    @Test
    void aMissingFileIsRefusedWithoutRepeatingThePath() {
        Path missing = dir.resolve("no-such-certificate.pem");
        assertThat(refusal(missing)).contains("could not be read").doesNotContain("no-such-certificate");
    }

    @Test
    void aFileWithoutACertificateIsRefused() throws Exception {
        Path empty = Files.writeString(dir.resolve("empty.pem"), "");
        assertThat(refusal(empty)).contains("holds no certificate");
    }

    @Test
    void aFileThatIsNotACertificateIsRefusedWithoutRepeatingIt() throws Exception {
        Path broken = Files.writeString(dir.resolve("broken.pem"),
                "-----BEGIN CERTIFICATE-----\nc2VjcmV0LXRleHQ=\n-----END CERTIFICATE-----\n");
        assertThat(refusal(broken)).contains("does not hold a valid certificate").doesNotContain("c2VjcmV0");
    }

    @Test
    void aPrivateKeyFileIsRefusedWithoutRepeatingIt() throws Exception {
        Path key = Files.writeString(dir.resolve("key.pem"), "-----BEGIN PRIVATE KEY-----\nTUlHSEFnRUFNQk1HQnlxR1NN\n"
                + "-----END PRIVATE KEY-----\n" + Files.readString(api.certificate));
        assertThat(refusal(key)).contains("private key").doesNotContain("TUlHSEFnRUFNQk1HQnlxR1NN");
    }

    @Test
    void aHugeFileIsRefused() throws Exception {
        Path huge = Files.writeString(dir.resolve("huge.pem"), "x".repeat(64 * 1024 + 1));
        assertThat(refusal(huge)).contains("too large");
    }

    private static QuantumLockClient client(TlsApi server, Path certificate) {
        return QuantumLockClient.builder().apiUrl(server.url()).apiKey(API_KEY)
                .requestTimeout(Duration.ofSeconds(5)).trustedCertificate(certificate).build();
    }

    private static String refusal(Path file) {
        IllegalArgumentException e = catchThrowableOfType(IllegalArgumentException.class,
                () -> QuantumLockClient.builder().apiUrl("https://127.0.0.1:8443").apiKey(API_KEY)
                        .trustedCertificate(file).build());
        assertThat(e.getMessage()).doesNotContain(dir.toString());
        return e.getMessage();
    }

    /** A key and its certificate, made by the keytool of the JDK that runs the tests. */
    record Identity(Path keyStore, Path certificate) {

        static final char[] PASSWORD = "test-only".toCharArray();

        static Identity create(Path dir, String name, String subjectAlternativeNames) throws Exception {
            Path keyStore = dir.resolve(name + ".p12");
            Path certificate = dir.resolve(name + "-cert.pem");
            keytool("-genkeypair", "-alias", "tls", "-keyalg", "EC", "-groupname", "secp256r1", "-dname",
                    "CN=QuantumLock test", "-ext", subjectAlternativeNames, "-validity", "2", "-storetype", "PKCS12",
                    "-keystore", keyStore.toString(), "-storepass", new String(PASSWORD));
            keytool("-exportcert", "-rfc", "-alias", "tls", "-keystore", keyStore.toString(), "-storepass",
                    new String(PASSWORD), "-file", certificate.toString());
            return new Identity(keyStore, certificate);
        }

        private static void keytool(String... arguments) throws Exception {
            String[] command = new String[arguments.length + 1];
            command[0] = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
            System.arraycopy(arguments, 0, command, 1, arguments.length);
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IllegalStateException("keytool failed: " + output);
            }
        }

        SSLContext serverContext() throws Exception {
            KeyStore keys = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(keyStore)) {
                keys.load(in, PASSWORD);
            }
            KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            factory.init(keys, PASSWORD);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(factory.getKeyManagers(), null, null);
            return context;
        }
    }

    /** An HTTPS server on 127.0.0.1 that answers every request with the grace period settings and counts them. */
    static final class TlsApi implements AutoCloseable {

        final AtomicInteger requests = new AtomicInteger();
        private final HttpsServer server;

        TlsApi(Identity identity) throws Exception {
            server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(identity.serverContext()));
            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                byte[] body = SETTINGS.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                try {
                    exchange.sendResponseHeaders(200, body.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                } catch (IOException e) {
                    // The client went away: nothing to do.
                } finally {
                    exchange.close();
                }
            });
            server.start();
        }

        String url() {
            return "https://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
