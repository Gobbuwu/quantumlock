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
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.postgresql.Driver;
import org.springframework.mock.env.MockEnvironment;

/**
 * KAN-53: an impostor on the database port must get neither the database password nor the backend's queries. A fake
 * server plays the impostor, as the real PostgreSQL driver sees it: it asks for a cleartext password, or it asks for
 * no login at all and waits for queries.
 */
class DatabaseAuthConfigTest {

    private static final String PASSWORD = "dummy-test-password-not-a-secret";

    @Test
    void postgresDataSourceGetsScramOnlyByDefault() {
        assertThat(ruleFor("jdbc:postgresql://127.0.0.1:5432/quantumlock", new MockEnvironment()))
                .isEqualTo("scram-sha-256");
    }

    @Test
    void theRuleCanBeChangedForAServerWithoutPasswords() {
        MockEnvironment environment = new MockEnvironment().withProperty(DatabaseAuthConfig.SETTING, "none");
        assertThat(ruleFor("jdbc:postgresql://127.0.0.1:5432/quantumlock", environment)).isEqualTo("none");
    }

    @Test
    void anEmptyRuleStopsTheStart() {
        MockEnvironment environment = new MockEnvironment().withProperty(DatabaseAuthConfig.SETTING, " ");
        assertThatThrownBy(() -> DatabaseAuthConfig.databaseAuthPostProcessor(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("DB_REQUIRE_AUTH must not be empty. Leave it out for scram-sha-256.");
    }

    @Test
    void otherDriversAreLeftAlone() {
        assertThat(ruleFor("jdbc:h2:mem:test", new MockEnvironment())).isNull();
    }

    @Test
    void withoutARuleTheDriverHandsOverThePassword() throws Exception {
        // Shows that the fake server is a real test: the driver's own default sends the password.
        assertThat(connectTo(Impostor.CLEARTEXT, new Properties())).isEqualTo("password " + PASSWORD);
    }

    @Test
    void withoutARuleTheDriverTrustsAServerThatAsksForNoLogin() throws Exception {
        // The driver takes it for a database and starts sending it queries.
        assertThat(connectTo(Impostor.NO_LOGIN, new Properties())).isEqualTo("query");
    }

    @Test
    void withTheRuleAnImpostorAskingForThePasswordGetsNothing() throws Exception {
        assertThat(connectTo(Impostor.CLEARTEXT, restricted())).isEqualTo("refused");
    }

    @Test
    void withTheRuleAnImpostorAskingForNoLoginGetsNoConnection() throws Exception {
        assertThat(connectTo(Impostor.NO_LOGIN, restricted())).isEqualTo("refused");
    }

    private static String ruleFor(String url, MockEnvironment environment) {
        try (HikariDataSource dataSource = new HikariDataSource()) {
            dataSource.setJdbcUrl(url);
            DatabaseAuthConfig.databaseAuthPostProcessor(environment)
                    .postProcessBeforeInitialization(dataSource, "dataSource");
            return dataSource.getDataSourceProperties().getProperty(DatabaseAuthConfig.REQUIRE_AUTH);
        }
    }

    private static Properties restricted() {
        Properties properties = new Properties();
        properties.setProperty(DatabaseAuthConfig.REQUIRE_AUTH, DatabaseAuthConfig.DEFAULT_AUTH);
        return properties;
    }

    private enum Impostor { CLEARTEXT, NO_LOGIN }

    /**
     * Connects to a fake server. Returns what the impostor got: "password ..." when the driver sent its password,
     * "query" when the driver sent it a query, otherwise "connected" or "refused", as the driver answered.
     */
    private static String connectTo(Impostor impostor, Properties rule) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> received = CompletableFuture.supplyAsync(() -> serve(server, impostor));
            Properties properties = new Properties();
            properties.putAll(rule);
            properties.setProperty("user", "quantumlock");
            properties.setProperty("password", PASSWORD);
            properties.setProperty("sslmode", "disable");
            properties.setProperty("connectTimeout", "5");
            properties.setProperty("socketTimeout", "5");
            String url = "jdbc:postgresql://127.0.0.1:" + server.getLocalPort() + "/quantumlock";
            String result;
            try (Connection connection = new Driver().connect(url, properties)) {
                result = "connected";
            } catch (SQLException e) {
                result = "refused";
            }
            String got = received.get(10, TimeUnit.SECONDS);
            return got != null ? got : result;
        }
    }

    private static void parameter(DataOutputStream out, String name, String value) throws IOException {
        byte[] body = (name + "\0" + value + "\0").getBytes(StandardCharsets.UTF_8);
        out.writeByte('S'); // ParameterStatus
        out.writeInt(body.length + 4);
        out.write(body);
    }

    /** Plays the impostor for one connection. Returns the password it received, or null. */
    private static String serve(ServerSocket server, Impostor impostor) {
        try (Socket client = server.accept()) {
            client.setSoTimeout(5000);
            DataInputStream in = new DataInputStream(client.getInputStream());
            DataOutputStream out = new DataOutputStream(client.getOutputStream());
            in.readFully(new byte[in.readInt() - 4]); // startup message
            out.writeByte('R');
            out.writeInt(8);
            if (impostor == Impostor.CLEARTEXT) {
                out.writeInt(3); // AuthenticationCleartextPassword
                out.flush();
                if (in.read() != 'p') {
                    return null; // the driver hung up without answering
                }
                byte[] body = new byte[in.readInt() - 4];
                in.readFully(body);
                return "password " + new String(body, 0, body.length - 1, StandardCharsets.UTF_8);
            }
            out.writeInt(0); // AuthenticationOk without asking for anything
            parameter(out, "server_version", "16.0");
            parameter(out, "client_encoding", "UTF8");
            parameter(out, "standard_conforming_strings", "on");
            parameter(out, "integer_datetimes", "on");
            out.writeByte('Z'); // ReadyForQuery, idle
            out.writeInt(5);
            out.writeByte('I');
            out.flush();
            int type = in.read();
            return type == 'Q' || type == 'P' ? "query" : null; // a simple or extended query, or nothing
        } catch (IOException e) {
            return null;
        }
    }
}
