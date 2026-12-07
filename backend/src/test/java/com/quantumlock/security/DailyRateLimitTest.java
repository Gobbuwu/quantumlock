package com.quantumlock.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.quantumlock.auth.ApiKeyService;
import com.quantumlock.auth.ApiKeys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The limit per day through the real filter chain (KAN-58), with a small limit: 4 requests per team in 24 hours,
 * while the limit per minute leaves room. The counting and the waits are tested with a test clock in
 * {@link TeamRequestLimitsTest}.
 */
@SpringBootTest(properties = "quantumlock.rate-limit.requests-per-day=4")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DailyRateLimitTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApiKeyService apiKeys;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aTeamGetsItsRequestsForTheDayThenWaitsForHours() throws Exception {
        UUID team = newTeam();
        String first = apiKeys.issue(team, "test").key();
        String second = apiKeys.issue(team, "test").key();
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(get("/api/v1/keys").header(ApiKeys.HEADER, i % 2 == 0 ? first : second))
                    .andExpect(status().isOk());
        }
        MvcResult refused = mockMvc.perform(get("/api/v1/keys").header(ApiKeys.HEADER, first))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().json("{\"error\":\"rate_limited\"}", true))
                .andReturn();
        long wait = Long.parseLong(refused.getResponse().getHeader("Retry-After"));
        // Until the hour of the oldest request is over a day old: more than 24 hours, at most 25.
        assertTrue(wait > 24 * 3600 - 5 && wait <= 25 * 3600, "Retry-After " + wait);
        mockMvc.perform(get("/api/v1/keys").header(ApiKeys.HEADER, second))
                .andExpect(status().isTooManyRequests());
        assertEquals(4, jdbc.queryForObject(
                "SELECT SUM(requests) FROM request_counts WHERE account_id = ? AND slot_seconds = 3600",
                Integer.class, team), "refused requests are not counted");

        String other = apiKeys.issue(newTeam(), "test").key();
        mockMvc.perform(get("/api/v1/keys").header(ApiKeys.HEADER, other)).andExpect(status().isOk());
    }

    private UUID newTeam() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                id, "Daily limit test team", "daily-limit-test@example.com");
        return id;
    }
}
