package com.quantumlock.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.postgresql.Driver;

/**
 * KAN-53: an impostor on the database port must not get the database password. A fake server asks for a cleartext
 * password, as an impostor would, and records whatever the real PostgreSQL driver answers.
 */
class DatabaseAuthConfigTest {

    private static final String PASSWORD = "dummy-test-password-not-a-secret";

    @Test
    void postgresDataSourceGetsTheRestriction() {
        try (HikariDataSource dataSource = new HikariDataSource()) {
            dataSource.setJdbcUrl("jdbc:postgresql://127.0.0.1:5432/quantumlock");
            DatabaseAuthConfig.databaseAuthPostProcessor().postProcessBeforeInitialization(dataSource, "dataSource");
            assertThat(dataSource.getDataSourceProperties())
                    .containsEntry(DatabaseAuthConfig.REQUIRE_AUTH, "!password,!md5");
        }
    }

    @Test
    void otherDriversAreLeftAlone() {
        try (HikariDataSource dataSource = new HikariDataSource()) {
            dataSource.setJdbcUrl("jdbc:h2:mem:test");
            DatabaseAuthConfig.databaseAuthPostProcessor().postProcessBeforeInitialization(dataSource, "dataSource");
            assertThat(dataSource.getDataSourceProperties()).isEmpty();
        }
    }

    @Test
    void withoutTheRestrictionTheDriverHandsOverThePassword() throws Exception {
        // Shows that the fake server below is a real test: the driver's own default sends the password.
        assertThat(passwordSentTo(new Properties())).isEqualTo(PASSWORD);
    }

    @Test
    void withTheRestrictionAnImpostorGetsNoPassword() throws Exception {
        try (HikariDataSource dataSource = new HikariDataSource()) {
            dataSource.setJdbcUrl("jdbc:postgresql://127.0.0.1:5432/quantumlock");
            DatabaseAuthConfig.restrict(dataSource);
            assertThat(passwordSentTo(dataSource.getDataSourceProperties())).isNull();
        }
    }

    /** Connects to a fake server that asks for a cleartext password. Returns the password it got, or null. */
    private static String passwordSentTo(Properties restriction) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> received = CompletableFuture.supplyAsync(() -> askForCleartext(server));
            Properties properties = new Properties();
            properties.putAll(restriction);
            properties.setProperty("user", "quantumlock");
            properties.setProperty("password", PASSWORD);
            properties.setProperty("sslmode", "disable");
            properties.setProperty("connectTimeout", "5");
            properties.setProperty("socketTimeout", "5");
            String url = "jdbc:postgresql://127.0.0.1:" + server.getLocalPort() + "/quantumlock";
            assertThatThrownBy(() -> new Driver().connect(url, properties)).isInstanceOf(SQLException.class);
            return received.get(10, TimeUnit.SECONDS);
        }
    }

    private static String askForCleartext(ServerSocket server) {
        try (Socket client = server.accept()) {
            client.setSoTimeout(5000);
            DataInputStream in = new DataInputStream(client.getInputStream());
            DataOutputStream out = new DataOutputStream(client.getOutputStream());
            in.readFully(new byte[in.readInt() - 4]); // startup message
            out.writeByte('R');
            out.writeInt(8);
            out.writeInt(3); // AuthenticationCleartextPassword
            out.flush();
            int type = in.read();
            if (type != 'p') {
                return null; // the driver hung up without answering
            }
            byte[] body = new byte[in.readInt() - 4];
            in.readFully(body);
            return new String(body, 0, body.length - 1, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }
}
