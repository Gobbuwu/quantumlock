package com.quantumlock.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;

import com.quantumlock.security.TeamRequestLimits;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The rate-limit settings (KAN-31, KAN-58) refuse values that would switch limiting off or break it. */
class RateLimitSettingsTest {

    private final WebSecurityConfig config = new WebSecurityConfig();

    @ParameterizedTest(name = "refuses {0}")
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE, WebSecurityConfig.MAX_PER_MINUTE + 1, Integer.MAX_VALUE})
    void refusesAValueOutsideTheRange(int value) {
        IllegalStateException perTeam = assertThrows(IllegalStateException.class, () -> teamLimits(value, 20_000));
        assertThat(perTeam.getMessage()).isEqualTo("RATE_LIMIT_PER_MINUTE must be 1 to 1000000.");
        IllegalStateException perAddress = assertThrows(IllegalStateException.class,
                () -> config.failedChecksPerAddressLimiter(value));
        assertThat(perAddress.getMessage()).isEqualTo("RATE_LIMIT_FAILED_CHECKS_PER_MINUTE must be 1 to 1000000.");
    }

    @ParameterizedTest(name = "refuses {0} a day")
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE, WebSecurityConfig.MAX_PER_DAY + 1, Integer.MAX_VALUE})
    void refusesALimitPerDayOutsideTheRange(int value) {
        IllegalStateException perDay = assertThrows(IllegalStateException.class, () -> teamLimits(120, value));
        assertThat(perDay.getMessage()).isEqualTo("RATE_LIMIT_PER_DAY must be 1 to 1000000000.");
    }

    @ParameterizedTest(name = "accepts {0}")
    @ValueSource(ints = {1, 20, 120, WebSecurityConfig.MAX_PER_MINUTE})
    void acceptsAValueInTheRange(int value) {
        assertThat(teamLimits(value, value)).isNotNull();
        assertThat(teamLimits(120, WebSecurityConfig.MAX_PER_DAY)).isNotNull();
        assertThat(config.failedChecksPerAddressLimiter(value)).isNotNull();
    }

    /** Only the settings are checked here, so nothing behind them is needed. The counting is TeamRequestLimitsTest's. */
    private static TeamRequestLimits teamLimits(int perMinute, int perDay) {
        return WebSecurityConfig.teamLimits(null, null, null, perMinute, perDay, Clock.systemUTC());
    }
}
