package com.quantumlock.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The grace period settings call (KAN-49) against a fake API: the request sent, the answer read and every refused one. */
class RotationSettingsClientTest {

    static final String API_KEY = "ql_test_" + "A".repeat(43);

    FakeApi api;
    QuantumLockClient client;

    @BeforeEach
    void start() throws Exception {
        api = new FakeApi();
        client = QuantumLockClient.builder().apiUrl(api.url()).apiKey(API_KEY)
                .requestTimeout(Duration.ofSeconds(2)).build();
    }

    @AfterEach
    void stop() {
        client.close();
        api.close();
    }

    @Test
    void readsTheServersSettings() {
        api.respond(200, "{\"defaultGracePeriodDays\":3,\"maxGracePeriodDays\":30}");

        RotationSettings settings = client.rotationSettings();

        FakeApi.Request request = api.onlyRequest();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/api/v1/rotation-settings");
        assertThat(request.rawQuery()).isNull();
        assertThat(request.header("X-api-key")).isEqualTo(API_KEY);
        assertThat(settings).isEqualTo(new RotationSettings(3, 30));
    }

    @Test
    void zeroAndTheLargestMaximumAreAccepted() {
        api.respond(200, "{\"defaultGracePeriodDays\":0,\"maxGracePeriodDays\":3650}");
        assertThat(client.rotationSettings()).isEqualTo(new RotationSettings(0, 3650));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "[]",
            "{\"defaultGracePeriodDays\":7}",
            "{\"defaultGracePeriodDays\":\"7\",\"maxGracePeriodDays\":90}",
            "{\"defaultGracePeriodDays\":7.5,\"maxGracePeriodDays\":90}",
            "{\"defaultGracePeriodDays\":-1,\"maxGracePeriodDays\":90}",
            "{\"defaultGracePeriodDays\":91,\"maxGracePeriodDays\":90}",
            "{\"defaultGracePeriodDays\":7,\"maxGracePeriodDays\":3651}",
            "{\"defaultGracePeriodDays\":7,\"maxGracePeriodDays\":99999999999}",
    })
    void settingsThatCannotBeTheServersAreRefused(String body) {
        api.respond(200, body);
        assertThatThrownBy(() -> client.rotationSettings()).isInstanceOf(QuantumLockResponseException.class);
    }

    @Test
    void anApiErrorKeepsItsCode() {
        api.respond(401, "{\"error\":\"unauthorized\"}");
        assertThatThrownBy(() -> client.rotationSettings())
                .isInstanceOfSatisfying(QuantumLockApiException.class,
                        e -> assertThat(e.errorCode()).isEqualTo("unauthorized"));
    }
}
