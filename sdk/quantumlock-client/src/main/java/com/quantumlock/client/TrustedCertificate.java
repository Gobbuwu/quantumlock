package com.quantumlock.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.Collection;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * TLS settings that trust only the certificates in one PEM file ({@link QuantumLockClient.Builder#trustedCertificate}).
 * The usual certificate authorities are left out on purpose: the file names the one server to talk to.
 * Error messages never repeat the path or anything from the file.
 */
final class TrustedCertificate {

    /** Far more than a certificate needs (about 1 KiB). Keeps a wrong path from loading a huge file. */
    private static final int MAX_FILE_BYTES = 64 * 1024;

    private TrustedCertificate() {
    }

    static SSLContext onlyTrusting(Path pemFile) {
        byte[] content;
        try {
            if (Files.size(pemFile) > MAX_FILE_BYTES) {
                throw new IllegalArgumentException("The trusted certificate file is too large to be a certificate");
            }
            content = Files.readAllBytes(pemFile);
        } catch (IOException | SecurityException e) {
            throw new IllegalArgumentException("The trusted certificate file could not be read");
        }
        if (new String(content, StandardCharsets.ISO_8859_1).contains("PRIVATE KEY")) {
            // An easy mix-up with the server's key file. A client must never be handed the private key.
            throw new IllegalArgumentException("The trusted certificate file holds a private key. Give the "
                    + "certificate file, and keep the private key on the server only");
        }
        try {
            Collection<? extends Certificate> certificates =
                    CertificateFactory.getInstance("X.509").generateCertificates(new ByteArrayInputStream(content));
            if (certificates.isEmpty()) {
                throw new IllegalArgumentException("The trusted certificate file holds no certificate");
            }
            KeyStore trusted = KeyStore.getInstance(KeyStore.getDefaultType());
            trusted.load(null, null);
            int number = 0;
            for (Certificate certificate : certificates) {
                trusted.setCertificateEntry("trusted-" + number++, certificate);
            }
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(trusted);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, trust.getTrustManagers(), null);
            return context;
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalArgumentException("The trusted certificate file does not hold a valid certificate");
        }
    }
}
