package com.quantumlock.tls;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The certificate the backend makes for TLS on this computer (KAN-59), read back with the JDK's own parser: what
 * it may be used for, which names it covers and for how long, and that the private key printed with it is its key.
 */
class LocalCertificateTest {

    static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");

    static LocalCertificate created;
    static X509Certificate certificate;

    @BeforeAll
    static void create() throws Exception {
        created = LocalCertificate.create(NOW);
        certificate = parse(created.certificatePem());
    }

    @Test
    void isSignedWithItsOwnKey() throws Exception {
        certificate.verify(certificate.getPublicKey());
        assertThat(certificate.getSubjectX500Principal()).isEqualTo(certificate.getIssuerX500Principal());
        assertThat(certificate.getSubjectX500Principal().getName()).isEqualTo("CN=QuantumLock on this computer");
        assertThat(certificate.getSigAlgName()).isEqualToIgnoringCase("SHA256withECDSA");
    }

    @Test
    void usesTheP256Curve() {
        ECPublicKey key = (ECPublicKey) certificate.getPublicKey();
        assertThat(key.getParams().getCurve().getField().getFieldSize()).isEqualTo(256);
        assertThat(key.getParams().toString()).contains("secp256r1");
    }

    @Test
    void coversOnlyThisComputersNames() throws Exception {
        // 2 is a DNS name and 7 an IP address (RFC 5280).
        assertThat(certificate.getSubjectAlternativeNames()).containsExactlyInAnyOrder(
                List.of(2, "localhost"), List.of(7, "127.0.0.1"), List.of(7, "0:0:0:0:0:0:0:1"));
    }

    @Test
    void cannotSignOtherCertificates() {
        // -1: not a certificate authority. The extension is critical, so no client may ignore it.
        assertThat(certificate.getBasicConstraints()).isEqualTo(-1);
        assertThat(certificate.getCriticalExtensionOIDs()).contains("2.5.29.19", "2.5.29.15");
        boolean[] usage = certificate.getKeyUsage();
        assertThat(usage[0]).as("digitalSignature").isTrue();
        for (int i = 1; i < usage.length; i++) {
            assertThat(usage[i]).as("key usage bit " + i + " (5 is keyCertSign)").isFalse();
        }
    }

    @Test
    void isForTlsServersOnly() throws Exception {
        assertThat(certificate.getExtendedKeyUsage()).containsExactly("1.3.6.1.5.5.7.3.1");
    }

    @Test
    void isValidFromFiveMinutesAgoFor397Days() {
        assertThat(certificate.getNotBefore().toInstant()).isEqualTo(NOW.minus(Duration.ofMinutes(5)));
        assertThat(certificate.getNotAfter().toInstant()).isEqualTo(NOW.plus(Duration.ofDays(397)));
        assertThat(certificate.getVersion()).isEqualTo(3);
        assertThat(certificate.getSerialNumber().signum()).isEqualTo(1);
    }

    @Test
    void thePrivateKeyBelongsToTheCertificate() throws Exception {
        PrivateKey key = KeyFactory.getInstance("EC")
                .generatePrivate(new PKCS8EncodedKeySpec(der(created.privateKeyPem(), "PRIVATE KEY")));
        byte[] message = "QuantumLock".getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(key);
        signer.update(message);
        byte[] signature = signer.sign();

        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(certificate.getPublicKey());
        verifier.update(message);
        assertThat(verifier.verify(signature)).isTrue();
    }

    @Test
    void pemTextHasOneBlockOfShortLinesEach() {
        for (String pem : List.of(created.privateKeyPem(), created.certificatePem())) {
            assertThat(pem).endsWith("-----\n").doesNotContain("\r");
            assertThat(pem.lines()).allMatch(line -> line.length() <= 64);
            assertThat(pem.split("-----BEGIN ", -1)).hasSize(2);
        }
        assertThat(created.certificatePem()).startsWith("-----BEGIN CERTIFICATE-----\n").doesNotContain("PRIVATE KEY");
        assertThat(created.privateKeyPem()).startsWith("-----BEGIN PRIVATE KEY-----\n");
    }

    @Test
    void everyCertificateHasItsOwnKeyAndSerialNumber() throws Exception {
        LocalCertificate other = LocalCertificate.create(NOW);
        assertThat(other.privateKeyPem()).isNotEqualTo(created.privateKeyPem());
        assertThat(parse(other.certificatePem()).getSerialNumber()).isNotEqualTo(certificate.getSerialNumber());
        assertThat(parse(other.certificatePem()).getPublicKey()).isNotEqualTo(certificate.getPublicKey());
    }

    @Test
    void toStringDoesNotShowTheKey() {
        String body = created.privateKeyPem().lines().skip(1).findFirst().orElseThrow();
        assertThat(created.toString()).doesNotContain(body).doesNotContain("BEGIN");
    }

    static X509Certificate parse(String pem) throws Exception {
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
    }

    private static byte[] der(String pem, String label) {
        String body = pem.replace("-----BEGIN " + label + "-----", "").replace("-----END " + label + "-----", "");
        return Base64.getMimeDecoder().decode(body);
    }
}
