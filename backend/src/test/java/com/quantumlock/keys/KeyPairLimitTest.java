package com.quantumlock.keys;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import com.quantumlock.auth.ApiKeyService;
import com.quantumlock.auth.ApiKeys;
import com.quantumlock.auth.IssuedApiKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The cap on key pairs stored per team (KAN-57), set to 3 here: generating stops at the cap, rotated and revoked
 * key pairs still count, a rotation at the cap is refused and changes nothing, refusals are audited, and two
 * requests at once cannot both take the last place. Each test uses a team of its own.
 */
@SpringBootTest(properties = "quantumlock.key-pairs.max-per-team=3")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class KeyPairLimitTest {

    private static final String LIMIT_REACHED = "{\"error\":\"key_pair_limit_reached\"}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApiKeyService apiKeys;

    @Autowired
    private KeyService keys;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID team;
    private UUID apiKeyId;
    private String key;

    @BeforeEach
    void newTeam() {
        team = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                team, "Key Pair Limit Test Team", "key-pair-limit-test@example.com");
        IssuedApiKey issued = apiKeys.issue(team, "test");
        key = issued.key();
        apiKeyId = issued.entity().getApiKeyId();
    }

    @Test
    void generatingStopsAtTheCapAndStoresNothingMore() throws Exception {
        generate("ML-KEM-1024").andExpect(status().isCreated());
        generate("ML-DSA-65").andExpect(status().isCreated());
        generate("ML-KEM-1024").andExpect(status().isCreated());
        generate("ML-KEM-1024").andExpect(status().isConflict()).andExpect(content().json(LIMIT_REACHED, true));
        generate("ML-DSA-65").andExpect(status().isConflict()).andExpect(content().json(LIMIT_REACHED, true));

        assertEquals(3, rows());
        assertEquals(3, audited("generate", "success"));
        assertEquals(2, audited("generate", "failure"), "each refusal is in the audit log");
        // What is stored still works.
        mockMvc.perform(get("/api/v1/keys").header(ApiKeys.HEADER, key))
                .andExpect(status().isOk()).andExpect(jsonPath("$.keyPairs.length()").value(3));
    }

    @Test
    void rotatedAndRevokedKeyPairsStillCount() throws Exception {
        String first = id(generate("ML-KEM-1024"));
        String replacement = id(rotate(first).andExpect(status().isCreated()));
        mockMvc.perform(post("/api/v1/keys/" + replacement + "/revoke").header(ApiKeys.HEADER, key))
                .andExpect(status().isOk());
        generate("ML-DSA-65").andExpect(status().isCreated());

        // Three rows: one rotated, one revoked, one active. Their rows stay for the audit trail, so they count.
        generate("ML-DSA-65").andExpect(status().isConflict()).andExpect(content().json(LIMIT_REACHED, true));
        assertEquals(3, rows());
    }

    @Test
    void aRotationAtTheCapIsRefusedAndTheOldKeyPairStaysActive() throws Exception {
        String first = id(generate("ML-DSA-65"));
        generate("ML-DSA-65").andExpect(status().isCreated());
        generate("ML-KEM-1024").andExpect(status().isCreated());

        rotate(first).andExpect(status().isConflict()).andExpect(content().json(LIMIT_REACHED, true));

        assertEquals(3, rows());
        assertEquals("active", jdbc.queryForObject("SELECT status FROM key_pairs WHERE key_pair_id = ?",
                String.class, UUID.fromString(first)));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE account_id = ? AND key_pair_id = ? "
                + "AND action = 'rotate' AND status = 'failure'", Integer.class, team, UUID.fromString(first)));
        // It can still be used and revoked.
        mockMvc.perform(post("/api/v1/keys/" + first + "/sign").header(ApiKeys.HEADER, key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"aGVsbG8=\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/keys/" + first + "/revoke").header(ApiKeys.HEADER, key))
                .andExpect(status().isOk());
    }

    @Test
    void eachTeamHasItsOwnCap() throws Exception {
        for (int i = 0; i < 3; i++) {
            generate("ML-KEM-1024").andExpect(status().isCreated());
        }
        generate("ML-KEM-1024").andExpect(status().isConflict());

        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                other, "Other Team", "other@example.com");
        String otherKey = apiKeys.issue(other, "test").key();
        mockMvc.perform(post("/api/v1/keys/generate").header(ApiKeys.HEADER, otherKey)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"algorithm\":\"ML-KEM-1024\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void requestsAtTheSameMomentCannotBothTakeTheLastPlace() throws Exception {
        keys.generate(team, apiKeyId, "ML-KEM-1024");
        keys.generate(team, apiKeyId, "ML-KEM-1024"); // 2 of 3: room for exactly one more
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<Boolean> attempt = () -> {
                    start.await();
                    try {
                        keys.generate(team, apiKeyId, "ML-KEM-1024");
                        return true;
                    } catch (ApiException e) {
                        assertEquals("key_pair_limit_reached", e.getMessage());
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
        assertEquals(3, rows());
        assertEquals(3, audited("generate", "success"));
        assertEquals(7, audited("generate", "failure"));
    }

    @Test
    void rotationsAtTheSameMomentCannotBothTakeTheLastPlace() throws Exception {
        UUID first = keys.generate(team, apiKeyId, "ML-DSA-65").getKeyPairId();
        UUID second = keys.generate(team, apiKeyId, "ML-DSA-65").getKeyPairId(); // 2 of 3
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (UUID keyPairId : List.of(first, second)) {
                Callable<Boolean> attempt = () -> {
                    start.await();
                    try {
                        keys.rotate(team, apiKeyId, keyPairId, null);
                        return true;
                    } catch (ApiException e) {
                        assertEquals("key_pair_limit_reached", e.getMessage());
                        return false;
                    }
                };
                results.add(pool.submit(attempt));
            }
            start.countDown();
            int rotated = 0;
            for (Future<Boolean> result : results) {
                if (result.get()) {
                    rotated++;
                }
            }
            assertEquals(1, rotated);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(3, rows());
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM key_pairs WHERE account_id = ? AND status = 'rotated'", Integer.class, team));
    }

    @ParameterizedTest(name = "refuses {0}")
    @ValueSource(ints = {0, -1, 1_000_001, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void theSettingRefusesAValueOutsideTheRange(int value) {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new KeyPairSettings(value));
        assertEquals("KEY_PAIRS_MAX_PER_TEAM must be 1 to 1000000.", e.getMessage());
    }

    @ParameterizedTest(name = "accepts {0}")
    @ValueSource(ints = {1, 1000, 1_000_000})
    void theSettingAcceptsAValueInTheRange(int value) {
        assertEquals(value, new KeyPairSettings(value).maxPerTeam());
    }

    private ResultActions generate(String algorithm) throws Exception {
        return mockMvc.perform(post("/api/v1/keys/generate").header(ApiKeys.HEADER, key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"algorithm\":\"" + algorithm + "\"}"));
    }

    private ResultActions rotate(String keyPairId) throws Exception {
        return mockMvc.perform(post("/api/v1/keys/" + keyPairId + "/rotate").header(ApiKeys.HEADER, key));
    }

    private static String id(ResultActions created) throws Exception {
        return JsonPath.read(created.andReturn().getResponse().getContentAsString(), "$.keyPairId");
    }

    private int rows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM key_pairs WHERE account_id = ?", Integer.class, team);
    }

    private int audited(String action, String status) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE account_id = ? AND action = ? AND status = ?",
                Integer.class, team, action, status);
    }
}
