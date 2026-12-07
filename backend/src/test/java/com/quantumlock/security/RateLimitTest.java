package com.quantumlock.security;

import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.quantumlock.auth.ApiKeyService;
import com.jayway.jsonpath.JsonPath;
import com.quantumlock.auth.ApiKeys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * The rate limits through the real filter chain (KAN-31), with small limits: 5 requests per team and 3 failed
 * key checks per address in a minute. Each test uses its own client address and team, so they do not interfere.
 * Window ends and Retry-After values are tested with a test clock in {@link RateLimiterTest} and
 * {@link TeamRequestLimitsTest}.
 */
@SpringBootTest(properties = {
    "quantumlock.rate-limit.requests-per-minute=5",
    "quantumlock.rate-limit.failed-checks-per-minute=3"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RateLimitTest {

    private static final String WRONG_KEY = "ql_test_" + "W".repeat(43);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApiKeyService apiKeys;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aKeyGetsItsLimitThenATooManyRequestsAnswer() throws Exception {
        String key = apiKeys.issue(newTeam(), "test").key();
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(from("10.0.1.1", get("/api/v1/keys")).header(ApiKeys.HEADER, key))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(from("10.0.1.1", get("/api/v1/keys")).header(ApiKeys.HEADER, key))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().json("{\"error\":\"rate_limited\"}", true))
                // 60 or 61: until the second of the oldest request is over a minute old (exact values: RateLimiterTest).
                .andExpect(header().string("Retry-After", anyOf(is("60"), is("61"))))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void aRefusedRequestDoesNoWork() throws Exception {
        String key = apiKeys.issue(newTeam(), "test").key();
        int before = keyPairCount();
        int auditBefore = auditCount();
        for (int i = 0; i < 8; i++) {
            mockMvc.perform(from("10.0.2.1", post("/api/v1/keys/generate")).header(ApiKeys.HEADER, key)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"algorithm\":\"ML-KEM-1024\"}"));
        }
        assertEquals(before + 5, keyPairCount(), "only the 5 allowed requests generated a key pair");
        assertEquals(auditBefore + 5, auditCount(), "only the 5 allowed requests were audited");
    }

    @Test
    void allKeysOfATeamShareOneLimit() throws Exception {
        UUID team = newTeam();
        String first = apiKeys.issue(team, "test").key();
        String second = apiKeys.issue(team, "test").key();
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(from("10.0.3.1", get("/api/v1/keys")).header(ApiKeys.HEADER, i % 2 == 0 ? first : second))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(from("10.0.3.1", get("/api/v1/keys")).header(ApiKeys.HEADER, first))
                .andExpect(status().isTooManyRequests());
        mockMvc.perform(from("10.0.3.1", get("/api/v1/keys")).header(ApiKeys.HEADER, second))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void anotherTeamKeepsItsOwnLimit() throws Exception {
        String busy = apiKeys.issue(newTeam(), "test").key();
        String other = apiKeys.issue(newTeam(), "test").key();
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(from("10.0.3.2", get("/api/v1/keys")).header(ApiKeys.HEADER, busy));
        }
        mockMvc.perform(from("10.0.3.2", get("/api/v1/keys")).header(ApiKeys.HEADER, busy))
                .andExpect(status().isTooManyRequests());
        mockMvc.perform(from("10.0.3.2", get("/api/v1/keys")).header(ApiKeys.HEADER, other))
                .andExpect(status().isOk());
    }

    @Test
    void newKeysDoNotBringNewRequests() throws Exception {
        // Audit lead 7 (Dec 7): with a limit per key, every new key came with a fresh allowance, so a team could
        // create, use and revoke keys without end and fill the limiter's table. Creating a key is itself a request.
        UUID team = newTeam();
        String key = apiKeys.issue(team, "test").key();
        String newest = null;
        for (int i = 0; i < 4; i++) {
            String body = mockMvc.perform(from("10.0.3.3", post("/api/v1/api-keys")).header(ApiKeys.HEADER, key)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();
            newest = JsonPath.read(body, "$.apiKey");
        }
        assertTrue(newest.startsWith("ql_test_"), newest);
        mockMvc.perform(from("10.0.3.3", get("/api/v1/keys")).header(ApiKeys.HEADER, newest))
                .andExpect(status().isOk());
        mockMvc.perform(from("10.0.3.3", get("/api/v1/keys")).header(ApiKeys.HEADER, newest))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void tooManyFailedChecksBlockTheAddressButNeverAValidKey() throws Exception {
        String valid = apiKeys.issue(newTeam(), "test").key();
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(from("10.0.4.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY))
                    .andExpect(status().isUnauthorized());
        }
        // Failed checks from the address now get 429: a wrong key, a malformed key, no key at all.
        for (String key : new String[] {WRONG_KEY, "not-a-key", null}) {
            MockHttpServletRequestBuilder request = from("10.0.4.1", get("/api/v1/keys"));
            if (key != null) {
                request.header(ApiKeys.HEADER, key);
            }
            mockMvc.perform(request).andExpect(status().isTooManyRequests())
                    .andExpect(content().json("{\"error\":\"rate_limited\"}", true));
        }
        // A valid key from the same address still works (KAN-36): every local client shares 127.0.0.1.
        mockMvc.perform(from("10.0.4.1", get("/api/v1/keys")).header(ApiKeys.HEADER, valid))
                .andExpect(status().isOk());
        mockMvc.perform(from("10.0.4.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void aLockedOutAddressCannotStopTheLocalDashboard() throws Exception {
        // The audit's case (F2): another program on the computer fails the check over and over from 127.0.0.1.
        String dashboardKey = apiKeys.issue(newTeam(), "test").key();
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(from("127.0.0.1", get("/api/v1/keys")));
        }
        mockMvc.perform(from("127.0.0.1", get("/api/v1/keys")))
                .andExpect(status().isTooManyRequests());
        mockMvc.perform(from("127.0.0.1", get("/api/v1/keys")).header(ApiKeys.HEADER, dashboardKey)
                        .header("Sec-Fetch-Site", "same-origin").header("Origin", "http://127.0.0.1:4173"))
                .andExpect(status().isOk());
    }

    @Test
    void crossSiteRequestsAreRefusedWithoutCountingAsFailures() throws Exception {
        String valid = apiKeys.issue(newTeam(), "test").key();
        // A hostile page loads images from the API: the browser marks them cross-site and sends no key.
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(from("10.0.9.1", get("/api/v1/keys")).header("Sec-Fetch-Site", "cross-site"))
                    .andExpect(status().isForbidden())
                    .andExpect(content().json("{\"error\":\"cross_site_request\"}", true));
        }
        // An older browser without Sec-Fetch-Site still sends Origin on a form post.
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(from("10.0.9.1", post("/api/v1/keys/generate")).header("Origin", "https://evil.example"))
                    .andExpect(status().isForbidden());
        }
        // None of them counted: the next 3 failures still get 401, and a cross-site request with a key gets 403.
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(from("10.0.9.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(from("10.0.9.1", get("/api/v1/keys")).header(ApiKeys.HEADER, valid)
                        .header("Sec-Fetch-Site", "cross-site"))
                .andExpect(status().isForbidden());
    }

    @Test
    void successfulChecksDoNotCountAsFailures() throws Exception {
        UUID team = newTeam();
        String valid = apiKeys.issue(team, "test").key();
        String other = apiKeys.issue(team, "test").key();
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(from("10.0.5.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY));
        }
        for (String key : new String[] {valid, valid, valid, other, other}) {
            mockMvc.perform(from("10.0.5.1", get("/api/v1/keys")).header(ApiKeys.HEADER, key))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(from("10.0.5.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(from("10.0.5.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void forwardingHeadersDoNotChangeTheAddress() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(from("10.0.6.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY)
                    .header("X-Forwarded-For", "203.0.113." + i).header("X-Real-IP", "203.0.113." + i));
        }
        mockMvc.perform(from("10.0.6.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY)
                        .header("X-Forwarded-For", "198.51.100.7"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void theHealthCheckIsNeverLimited() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(from("10.0.7.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY));
        }
        for (int i = 0; i < 20; i++) {
            mockMvc.perform(from("10.0.7.1", get("/api/v1/health"))).andExpect(status().isOk());
        }
    }

    @Test
    void theAnswerRepeatsNothingFromTheRequest() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(from("10.0.8.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY));
        }
        String body = mockMvc.perform(from("10.0.8.1", get("/api/v1/keys")).header(ApiKeys.HEADER, WRONG_KEY))
                .andReturn().getResponse().getContentAsString();
        assertTrue(!body.contains("10.0.8.1") && !body.contains(WRONG_KEY), body);
    }

    private static MockHttpServletRequestBuilder from(String address, MockHttpServletRequestBuilder request) {
        RequestPostProcessor remote = r -> {
            r.setRemoteAddr(address);
            return r;
        };
        return request.with(remote);
    }

    /** A new team of its own, so the requests of one test do not count against another's. */
    private UUID newTeam() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                id, "Rate limit test team", "rate-limit-test@example.com");
        return id;
    }

    private int auditCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class);
    }

    private int keyPairCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM key_pairs", Integer.class);
    }
}
