package com.quantumlock.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.jayway.jsonpath.JsonPath;
import com.quantumlock.api.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The cap on API keys created per team in 24 hours (KAN-57), set to 4 here: creating stops at the cap, revoking
 * does not make room, keys older than a day do, two requests at once cannot both pass, and the issue-api-key
 * command's way of creating a key still works. Each test uses a team of its own, whose first key counts.
 */
@SpringBootTest(properties = "quantumlock.api-keys.max-created-per-day=4")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApiKeyDailyLimitTest {

    private static final String LIMIT_REACHED = "{\"error\":\"api_key_daily_limit_reached\"}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApiKeyService apiKeys;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID team;
    private String key;

    @BeforeEach
    void newTeam() {
        team = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                team, "Daily Limit Test Team", "daily-limit-test@example.com");
        key = apiKeys.issue(team, "test").key();
    }

    @Test
    void creatingStopsAtTheCapAndRevokingMakesNoRoom() throws Exception {
        String second = JsonPath.read(create().andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.apiKeyId");
        create().andExpect(status().isCreated());
        create().andExpect(status().isCreated());
        create().andExpect(status().isConflict()).andExpect(content().json(LIMIT_REACHED, true));
        assertEquals(4, rows());

        // Under a cap on keys that are not revoked alone, creating and revoking in turn would add rows without end.
        mockMvc.perform(delete("/api/v1/api-keys/" + second).header(ApiKeys.HEADER, key))
                .andExpect(status().isNoContent());
        assertEquals(3, apiKeys.activeCount(team));
        create().andExpect(status().isConflict()).andExpect(content().json(LIMIT_REACHED, true));
        assertEquals(4, rows());
    }

    @Test
    void keysOlderThanADayNoLongerCount() throws Exception {
        for (int i = 0; i < 3; i++) {
            create().andExpect(status().isCreated());
        }
        create().andExpect(status().isConflict());

        // Two of the four were made just over a day ago: room for two more.
        Instant overADayAgo = Instant.now().minus(Duration.ofHours(24)).minusSeconds(60);
        List<UUID> ids = jdbc.queryForList("SELECT api_key_id FROM api_keys WHERE account_id = ?", UUID.class, team);
        for (UUID id : ids.subList(0, 2)) {
            jdbc.update("UPDATE api_keys SET created_at = ? WHERE api_key_id = ?", Timestamp.from(overADayAgo), id);
        }
        create().andExpect(status().isCreated());
        create().andExpect(status().isCreated());
        create().andExpect(status().isConflict()).andExpect(content().json(LIMIT_REACHED, true));
        assertEquals(6, rows());
    }

    @Test
    void eachTeamHasItsOwnCap() throws Exception {
        for (int i = 0; i < 3; i++) {
            create().andExpect(status().isCreated());
        }
        create().andExpect(status().isConflict());

        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                other, "Other Team", "other@example.com");
        String otherKey = apiKeys.issue(other, "test").key();
        mockMvc.perform(post("/api/v1/api-keys").header(ApiKeys.HEADER, otherKey)).andExpect(status().isCreated());
    }

    @Test
    void requestsAtTheSameMomentCannotBothPassTheCheck() throws Exception {
        apiKeys.issue(team, "test");
        apiKeys.issue(team, "test"); // 3 of 4: room for exactly one more
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<Boolean> attempt = () -> {
                    start.await();
                    try {
                        apiKeys.issueWithinLimit(team, "test");
                        return true;
                    } catch (ApiException e) {
                        assertEquals("api_key_daily_limit_reached", e.getMessage());
                        return false;
                    }
                };
                results.add(pool.submit(attempt));
            }
            start.countDown();
            int created = 0;
            for (Future<Boolean> result : results) {
                if (result.get()) {
                    created++;
                }
            }
            assertEquals(1, created);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(4, rows());
    }

    @Test
    void theWayBackInSkipsTheCap() throws Exception {
        for (int i = 0; i < 3; i++) {
            create().andExpect(status().isCreated());
        }
        create().andExpect(status().isConflict());
        // What the issue-api-key command calls: it must work when every key is lost, whatever was created today.
        String fromTheCommand = apiKeys.issue(team, "test").key();
        assertEquals(5, rows());
        mockMvc.perform(post("/api/v1/api-keys").header(ApiKeys.HEADER, fromTheCommand))
                .andExpect(status().isConflict()).andExpect(content().json(LIMIT_REACHED, true));
    }

    @ParameterizedTest(name = "refuses {0}")
    @ValueSource(ints = {0, -1, 1001, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void theSettingRefusesAValueOutsideTheRange(int value) {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new ApiKeySettings(10, value));
        assertEquals("API_KEYS_MAX_CREATED_PER_DAY must be 1 to 1000.", e.getMessage());
    }

    @ParameterizedTest(name = "accepts {0}")
    @ValueSource(ints = {1, 20, 1000})
    void theSettingAcceptsAValueInTheRange(int value) {
        assertEquals(value, new ApiKeySettings(10, value).maxCreatedPerDay());
    }

    private ResultActions create() throws Exception {
        return mockMvc.perform(post("/api/v1/api-keys").header(ApiKeys.HEADER, key));
    }

    private int rows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM api_keys WHERE account_id = ?", Integer.class, team);
    }
}
