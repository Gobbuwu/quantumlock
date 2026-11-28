package com.quantumlock.keys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.quantumlock.auth.ApiKeyService;
import com.quantumlock.auth.ApiKeys;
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
 * Pages of the key pair list (KAN-45): order, keyset paging with equal times, limits, team isolation and bad input.
 * Each test uses a team of its own, so key pairs made by other tests never show up.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class KeyPairPageApiTest {

    private static final Instant T0 = Instant.parse("2026-11-20T10:00:00Z");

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
        team = newAccount();
        key = apiKeys.issue(team, "test").key();
    }

    @Test
    void pagesCoverEveryKeyPairOnceNewestFirstEvenWhenTimesAreEqual() throws Exception {
        // 13 key pairs, several sharing a time, so the id must break the ties.
        for (int i = 0; i < 13; i++) {
            insert(team, T0.plusSeconds(i / 3));
        }
        List<String> expected = idsNewestFirst(team);
        assertThat(expected).hasSize(13);
        for (int limit : new int[] {1, 2, 3, 5, 12, 13, 14, 100}) {
            assertEquals(expected, readAll(limit), "limit " + limit);
        }
    }

    @Test
    void keyPairsMadeWhilePagingNeitherRepeatNorPushRowsOff() throws Exception {
        for (int i = 0; i < 6; i++) {
            insert(team, T0.plusSeconds(i));
        }
        List<String> before = idsNewestFirst(team);
        String first = page("limit=3");
        List<String> seen = new ArrayList<>(ids(first));
        insert(team, T0.plusSeconds(100)); // newer than everything: belongs before page one
        seen.addAll(ids(page("limit=3&before=" + JsonPath.read(first, "$.nextBefore"))));
        assertEquals(before, seen);
    }

    @Test
    void theLastPageHasNoCursorAndNoKeyPairsIsAnEmptyPage() throws Exception {
        mockMvc.perform(get("/api/v1/keys").header(ApiKeys.HEADER, key))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"keyPairs\":[],\"nextBefore\":null}", true));
        insert(team, T0);
        insert(team, T0.plusSeconds(1));
        String body = page("limit=2");
        assertThat(ids(body)).hasSize(2);
        assertNull(JsonPath.read(body, "$.nextBefore"));
    }

    @Test
    void theDefaultLimitIs50AndTheMaximumIs100() throws Exception {
        for (int i = 0; i < 101; i++) {
            insert(team, T0.plusMillis(i));
        }
        String defaults = page("");
        assertThat(ids(defaults)).hasSize(50);
        assertEquals(ids(defaults).get(49), JsonPath.read(defaults, "$.nextBefore"));
        assertThat(ids(page("limit=100"))).hasSize(100);
        invalid("limit=101");
    }

    @Test
    void eachKeyPairHasEveryFieldAndNoPrivateKey() throws Exception {
        UUID id = insert(team, T0);
        mockMvc.perform(get("/api/v1/keys").header(ApiKeys.HEADER, key))
                .andExpect(jsonPath("$.keyPairs[0].keyPairId").value(id.toString()))
                .andExpect(jsonPath("$.keyPairs[0].algorithm").value("ML-KEM-1024"))
                .andExpect(jsonPath("$.keyPairs[0].status").value("active"))
                .andExpect(jsonPath("$.keyPairs[0].publicKey").value("AQID"))
                .andExpect(jsonPath("$.keyPairs[0].createdAt").value(T0.toString()))
                .andExpect(jsonPath("$.keyPairs[0].privateKeyCiphertext").doesNotExist())
                .andExpect(jsonPath("$.keyPairs[0].length()").value(8));
    }

    @Test
    void anotherTeamsKeyPairsAndCursorsGiveNothingAway() throws Exception {
        UUID other = newAccount();
        UUID theirs = insert(other, T0.plusSeconds(5));
        insert(team, T0);
        insert(team, T0.plusSeconds(1));

        assertThat(readAll(1)).doesNotContain(theirs.toString()).hasSize(2);
        // Another team's key pair as a cursor gets exactly the answer of an id that does not exist.
        invalid("before=" + theirs);
        invalid("before=" + UUID.randomUUID());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "limit=0", "limit=-1", "limit=01", "limit=1.5", "limit=abc", "limit=", "limit=1000",
            "limit=99999999999999999999",
            "before=", "before=abc", "before=7A2F91C4-0000-4000-8000-000000000002",
            "before=7a2f91c400004000800000000000000002", "before=%7B7a2f91c4-0000-4000-8000-000000000002%7D", "before=7a2f91c4-0000-4000-8000-000000000002%20",
    })
    void badParametersGetOneFixedAnswer(String query) throws Exception {
        invalid(query);
    }

    @Test
    void theErrorRepeatsNothingFromTheRequest() throws Exception {
        String body = mockMvc.perform(get("/api/v1/keys?before=<script>x</script>").header(ApiKeys.HEADER, key))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertEquals("{\"error\":\"invalid_request\"}", body);
    }

    @Test
    void anApiKeyIsRequired() throws Exception {
        mockMvc.perform(get("/api/v1/keys?limit=1"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"error\":\"unauthorized\"}", true));
    }

    // ---- Helpers ----------------------------------------------------------------------------------

    private UUID newAccount() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                id, "Paging Test Team", "paging-test@example.com");
        return id;
    }

    /** A key pair row with a chosen time. Its keys are placeholders: listing never reads them. */
    private UUID insert(UUID account, Instant time) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO key_pairs (key_pair_id, account_id, algorithm, public_key, private_key_ciphertext, "
                        + "status, created_at) VALUES (?, ?, 'ML-KEM-1024', ?, ?, 'active', ?)",
                id, account, new byte[] {1, 2, 3}, new byte[] {1, 9, 9}, Timestamp.from(time));
        return id;
    }

    /** What the API must return: every key pair of the team, newest first, ties broken by the larger id. */
    private List<String> idsNewestFirst(UUID account) {
        return jdbc.queryForList("SELECT key_pair_id FROM key_pairs WHERE account_id = ? "
                + "ORDER BY created_at DESC, key_pair_id DESC", UUID.class, account).stream().map(UUID::toString).toList();
    }

    private String page(String query) throws Exception {
        return mockMvc.perform(get("/api/v1/keys" + (query.isEmpty() ? "" : "?" + query)).header(ApiKeys.HEADER, key))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private List<String> readAll(int limit) throws Exception {
        List<String> all = new ArrayList<>();
        String next = null;
        do {
            String body = page("limit=" + limit + (next == null ? "" : "&before=" + next));
            List<String> ids = ids(body);
            assertThat(ids.size()).isLessThanOrEqualTo(limit);
            all.addAll(ids);
            next = JsonPath.read(body, "$.nextBefore");
        } while (next != null);
        return all;
    }

    private static List<String> ids(String body) {
        return JsonPath.read(body, "$.keyPairs[*].keyPairId");
    }

    private void invalid(String query) throws Exception {
        mockMvc.perform(get("/api/v1/keys?" + query).header(ApiKeys.HEADER, key))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"invalid_request\"}", true));
    }
}
