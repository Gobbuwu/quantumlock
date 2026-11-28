package com.quantumlock.keys;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.quantumlock.auth.ApiKeyService;
import com.quantumlock.auth.ApiKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The server's grace period settings (KAN-49), with settings that are not the defaults (3 and 30 days), so a value
 * a client hard-codes (7 and 90) would show: the settings answer, what a rotation without gracePeriodDays gets and
 * where the maximum lies.
 */
@SpringBootTest(properties = {
        "quantumlock.rotation.default-grace-period-days=3",
        "quantumlock.rotation.max-grace-period-days=30" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RotationSettingsApiTest {

    private static final UUID DEMO_ACCOUNT = UUID.fromString("5f1c3a9e-7b2d-4e8f-9a6c-1d0e2b3c4a51");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApiKeyService apiKeys;

    private String apiKey;

    @BeforeEach
    void issueApiKey() {
        apiKey = apiKeys.issue(DEMO_ACCOUNT, "test").key();
    }

    @Test
    void theSettingsAreTheServersOwn() throws Exception {
        mockMvc.perform(get("/api/v1/rotation-settings").header(ApiKeys.HEADER, apiKey))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"defaultGracePeriodDays\":3,\"maxGracePeriodDays\":30}", true));
    }

    @Test
    void theSettingsNeedAnApiKey() throws Exception {
        mockMvc.perform(get("/api/v1/rotation-settings")).andExpect(status().isUnauthorized());
    }

    @Test
    void aRotationWithoutAGracePeriodGetsTheDefaultAndTheMaximumHolds() throws Exception {
        assertEquals(Duration.ofDays(3), graceAfterRotating(null));
        assertEquals(Duration.ofDays(30), graceAfterRotating("{\"gracePeriodDays\":30}"));
        String old = generate();
        rotate(old, "{\"gracePeriodDays\":31}").andExpect(status().isBadRequest());
    }

    private Duration graceAfterRotating(String body) throws Exception {
        String old = generate();
        rotate(old, body).andExpect(status().isCreated());
        String after = mockMvc.perform(get("/api/v1/keys/" + old).header(ApiKeys.HEADER, apiKey))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return Duration.between(Instant.parse(JsonPath.read(after, "$.rotatedAt")),
                Instant.parse(JsonPath.read(after, "$.gracePeriodEndsAt")));
    }

    private String generate() throws Exception {
        String body = mockMvc.perform(post("/api/v1/keys/generate").header(ApiKeys.HEADER, apiKey)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"algorithm\":\"ML-DSA-65\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.keyPairId");
    }

    private ResultActions rotate(String id, String body) throws Exception {
        var request = post("/api/v1/keys/" + id + "/rotate").header(ApiKeys.HEADER, apiKey);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request);
    }
}
