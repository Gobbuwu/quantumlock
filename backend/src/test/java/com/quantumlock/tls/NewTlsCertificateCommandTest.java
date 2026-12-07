package com.quantumlock.tls;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The new-tls-certificate command (KAN-59): what it prints, where, and how it answers wrong arguments. */
class NewTlsCertificateCommandTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        return NewTlsCertificateCommand.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    @Test
    void printsThePrivateKeyThenTheCertificateAndNothingElse() throws Exception {
        assertThat(run("new-tls-certificate")).isZero();

        String printed = out.toString(StandardCharsets.UTF_8);
        assertThat(printed).startsWith("-----BEGIN PRIVATE KEY-----\n").endsWith("-----END CERTIFICATE-----\n");
        int certificateStart = printed.indexOf("-----BEGIN CERTIFICATE-----\n");
        assertThat(printed.substring(0, certificateStart)).endsWith("-----END PRIVATE KEY-----\n");
        assertThat(printed.split("-----BEGIN ", -1)).hasSize(3);
        X509Certificate certificate = LocalCertificateTest.parse(printed.substring(certificateStart));
        certificate.checkValidity();
        assertThat(err.size()).isZero();
    }

    @Test
    void furtherArgumentsAreRefusedAndNothingIsPrinted() {
        assertThat(run("new-tls-certificate", "extra")).isEqualTo(2);
        assertThat(out.size()).isZero();
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("Usage: new-tls-certificate");
    }

    @Test
    void isRequestedByItsExactNameOnly() {
        assertThat(NewTlsCertificateCommand.isRequested(new String[] {"new-tls-certificate"})).isTrue();
        assertThat(NewTlsCertificateCommand.isRequested(new String[] {"new-tls-certificate", "x"})).isTrue();
        assertThat(NewTlsCertificateCommand.isRequested(new String[] {})).isFalse();
        assertThat(NewTlsCertificateCommand.isRequested(new String[] {"issue-api-key"})).isFalse();
        assertThat(NewTlsCertificateCommand.isRequested(new String[] {"--server.port=1", "new-tls-certificate"})).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"New-TLS-Certificate", "NEW-TLS-CERTIFICATE", "new-tls-certificates", "new-tls-certificate=x"})
    void aMistypedNameIsNoticedInsteadOfStartingTheServer(String name) {
        assertThat(NewTlsCertificateCommand.isMistyped(new String[] {name})).isTrue();
        assertThat(NewTlsCertificateCommand.isRequested(new String[] {name})).isFalse();
    }

    @Test
    void otherArgumentsAreNotMistaken() {
        assertThat(NewTlsCertificateCommand.isMistyped(new String[] {"new-tls-certificate"})).isFalse();
        assertThat(NewTlsCertificateCommand.isMistyped(new String[] {"issue-api-key"})).isFalse();
        assertThat(NewTlsCertificateCommand.isMistyped(new String[] {"--server.port=8443"})).isFalse();
        assertThat(NewTlsCertificateCommand.isMistyped(new String[] {})).isFalse();
    }
}
