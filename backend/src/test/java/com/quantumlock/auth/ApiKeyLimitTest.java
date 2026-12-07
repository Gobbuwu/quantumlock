package com.quantumlock.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.jayway.jsonpath.JsonPath;
import com.quantumlock.account.AccountRepository;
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

/**
 * The cap on API keys per team (KAN-46), set to 3 here: creating a key through the API stops at the cap, revoked keys
 * do not count, two requests at once cannot both pass, and the issue-api-key command still works.
 * Each test uses a team of its own.
 */
@SpringBootTest(properties = "quantumlock.api-keys.max-active-per-team=3")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApiKeyLimitTest {

    private static final String LIMIT_REACHED = "{\"error\":\"api_key_limit_reached\"}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApiKeyService apiKeys;

    @Autowired
    private ApiKeyRepository apiKeyRows;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID team;
    private String key;

    @BeforeEach
    void newTeam() {
        team = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                team, "Limit Test Team", "limit-test@example.com");
        key = apiKeys.issue(team, "test").key();
    }

    @Test
    void creatingStopsAtTheCapAndCreatesNothingMore() throws Exception {
        create().andExpect(status().isCreated());
        create().andExpect(status().isCreated());
        assertEquals(3, apiKeys.activeCount(team));

        create().andExpect(status().isConflict()).andExpect(content().json(LIMIT_REACHED, true));
        create().andExpect(status().isConflict());
        assertEquals(3, apiKeyRows.findByAccountIdOrderByCreatedAtDesc(team).size());
    }

    @Test
    void revokedKeysDoNotCount() throws Exception {
        String second = JsonPath.read(create().andReturn().getResponse().getContentAsString(), "$.apiKeyId");
        create().andExpect(status().isCreated());
        create().andExpect(status().isConflict());

        mockMvc.perform(delete("/api/v1/api-keys/" + second).header(ApiKeys.HEADER, key))
                .andExpect(status().isNoContent());
        create().andExpect(status().isCreated());
        create().andExpect(status().isConflict());
        assertEquals(3, apiKeys.activeCount(team));
    }

    @Test
    void eachTeamHasItsOwnCap() throws Exception {
        create().andExpect(status().isCreated());
        create().andExpect(status().isCreated());
        create().andExpect(status().isConflict());

        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                other, "Other Team", "other@example.com");
        String otherKey = apiKeys.issue(other, "test").key();
        mockMvc.perform(post("/api/v1/api-keys").header(ApiKeys.HEADER, otherKey)).andExpect(status().isCreated());
    }

    @Test
    void requestsAtTheSameMomentCannotBothPassTheCheck() throws Exception {
        apiKeys.issue(team, "test"); // 2 of 3: room for exactly one more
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
                        assertEquals("api_key_limit_reached", e.getMessage());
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
        assertEquals(3, apiKeys.activeCount(team));
    }

    @Test
    void theCommandSkipsTheCapAndSaysSo() {
        apiKeys.issue(team, "test");
        apiKeys.issue(team, "test"); // at the cap

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int exit = IssueApiKeyCommand.run(new String[] {IssueApiKeyCommand.NAME, team.toString()}, apiKeys, accounts,
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(new ByteArrayOutputStream()));

        assertEquals(0, exit);
        assertEquals(4, apiKeys.activeCount(team));
        assertThat(out.toString(StandardCharsets.UTF_8))
                .contains("4 API keys that are not revoked, more than API_KEYS_MAX_ACTIVE (3)");
    }

    @Test
    void theCommandSaysNothingExtraBelowTheCap() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        IssueApiKeyCommand.run(new String[] {IssueApiKeyCommand.NAME, team.toString()}, apiKeys, accounts,
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(new ByteArrayOutputStream()));
        assertThat(out.toString(StandardCharsets.UTF_8)).doesNotContain("API_KEYS_MAX_ACTIVE");
    }

    @ParameterizedTest(name = "refuses {0}")
    @ValueSource(ints = {0, -1, 1001, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void theSettingRefusesAValueOutsideTheRange(int value) {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new ApiKeySettings(value, 20));
        assertEquals("API_KEYS_MAX_ACTIVE must be 1 to 1000.", e.getMessage());
    }

    @ParameterizedTest(name = "accepts {0}")
    @ValueSource(ints = {1, 10, 1000})
    void theSettingAcceptsAValueInTheRange(int value) {
        assertEquals(value, new ApiKeySettings(value, 20).maxActive());
    }

    private org.springframework.test.web.servlet.ResultActions create() throws Exception {
        return mockMvc.perform(post("/api/v1/api-keys").header(ApiKeys.HEADER, key));
    }
}
