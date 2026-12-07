package com.quantumlock;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/**
 * Guards the secure defaults in application.yml, so a later edit cannot quietly weaken them.
 * It reads the file as text and needs no Spring context.
 */
class SecureDefaultsTest {

    @Test
    void serverListensOnThisComputerOnlyByDefault() throws IOException {
        assertTrue(applicationYml().contains("address: ${SERVER_ADDRESS:127.0.0.1}"),
                "server.address must default to 127.0.0.1");
    }

    @Test
    void databasePasswordHasNoDefault() throws IOException {
        String yml = applicationYml();

        assertTrue(yml.contains("password: ${DB_PASSWORD}"), "the password must come from DB_PASSWORD");
        assertFalse(yml.contains("${DB_PASSWORD:"), "DB_PASSWORD must not have a default value");
    }

    @Test
    void masterKeyHasNoDefault() throws IOException {
        String yml = applicationYml();

        assertTrue(yml.contains("master-key: ${MASTER_KEY}"), "the master key must come from MASTER_KEY");
        assertFalse(yml.contains("${MASTER_KEY:"), "MASTER_KEY must not have a default value");
    }

    @Test
    void errorResponsesNeverIncludeInternalDetails() throws IOException {
        String yml = applicationYml();

        assertTrue(yml.contains("include-message: never"));
        assertTrue(yml.contains("include-binding-errors: never"));
        assertTrue(yml.contains("include-stacktrace: never"));
        assertTrue(yml.contains("include-exception: false"));
        assertTrue(yml.contains("include-path: never"));
    }

    @Test
    void databaseLoginIsScramOnlyByDefault() throws IOException {
        // KAN-53: an impostor on the database port must get neither the password nor the backend's queries.
        String yml = applicationYml();

        assertTrue(yml.contains("require-auth: ${DB_REQUIRE_AUTH:scram-sha-256}"), "DB_REQUIRE_AUTH must default to SCRAM");
        assertTrue(yml.contains("url: ${DB_URL:jdbc:postgresql://127.0.0.1:5432/quantumlock}"),
                "the database address must default to 127.0.0.1");
    }

    @Test
    void tlsAllowsVersion13OnlyAndIsOffUntilAsked() throws IOException {
        // KAN-59: turning TLS on must never bring an older protocol version with it.
        String yml = applicationYml();

        assertTrue(yml.contains("enabled-protocols: TLSv1.3"), "TLS 1.3 must be the only protocol version");
        assertTrue(yml.contains("enabled: ${TLS_ENABLED:false}"), "TLS is switched on with TLS_ENABLED");
        assertFalse(yml.contains("TLSv1.2") || yml.contains("TLSv1.1"), "no older TLS version may be listed");
    }

    @Test
    void onlyLocalHostNamesAreAllowedByDefault() throws IOException {
        assertTrue(applicationYml().contains("allowed-hosts: ${ALLOWED_HOSTS:localhost,127.0.0.1}"));
    }

    private static String applicationYml() throws IOException {
        try (InputStream in = SecureDefaultsTest.class.getResourceAsStream("/application.yml")) {
            assertNotNull(in, "application.yml is missing from the classpath");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
