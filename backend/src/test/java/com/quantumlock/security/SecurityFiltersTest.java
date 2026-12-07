package com.quantumlock.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.quantumlock.auth.ApiKeyService;
import com.quantumlock.auth.ApiKeys;
import com.quantumlock.auth.Caller;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Unit tests for the decisions the security filters make. Plain JUnit, no Spring context.
 * The filters are attacked end to end, over real HTTP, in {@link ApiSecurityTest}.
 */
class SecurityFiltersTest {

    // ---- Host allow list ----

    @Test
    void defaultHostsAreAllowedHoweverTheyAreWritten() {
        AllowedHostsFilter filter = AllowedHostsFilter.fromCommaSeparated("localhost,127.0.0.1");

        assertTrue(filter.isAllowed("localhost"));
        assertTrue(filter.isAllowed("LOCALHOST"));
        assertTrue(filter.isAllowed("localhost."));
        assertTrue(filter.isAllowed("127.0.0.1"));
    }

    @Test
    void otherHostsAreRefused() {
        AllowedHostsFilter filter = AllowedHostsFilter.fromCommaSeparated("localhost,127.0.0.1");

        assertFalse(filter.isAllowed("evil.example"));
        assertFalse(filter.isAllowed("localhost.evil.example"));
        assertFalse(filter.isAllowed("127.0.0.1.evil.example"));
        assertFalse(filter.isAllowed("evil-localhost"));
        assertFalse(filter.isAllowed("0.0.0.0"));
        assertFalse(filter.isAllowed("[::1]"));
        assertFalse(filter.isAllowed(""));
        assertFalse(filter.isAllowed(null));
    }

    @Test
    void extraHostsCanBeConfigured() {
        AllowedHostsFilter filter = AllowedHostsFilter.fromCommaSeparated(" localhost , [::1], api.example.org ");

        assertTrue(filter.isAllowed("[::1]"));
        assertTrue(filter.isAllowed("API.example.org"));
        assertFalse(filter.isAllowed("127.0.0.1"));
    }

    @Test
    void anEmptyAllowListIsAConfigurationError() {
        assertThrows(IllegalArgumentException.class, () -> AllowedHostsFilter.fromCommaSeparated(" , "));
        assertThrows(IllegalArgumentException.class, () -> new AllowedHostsFilter(List.of()));
    }

    // ---- Cross-site requests (KAN-36) ----

    private static final AllowedHostsFilter LOCAL = AllowedHostsFilter.fromCommaSeparated("localhost,127.0.0.1");

    private static boolean crossSite(String... headers) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/keys");
        for (int i = 0; i < headers.length; i += 2) {
            request.addHeader(headers[i], headers[i + 1]);
        }
        return ApiKeyAuthFilter.isCrossSite(request, LOCAL::isAllowed);
    }

    @Test
    void programsAndTheDashboardAreNotCrossSite() {
        assertFalse(crossSite(), "the SDK, curl and the demo send neither header");
        assertFalse(crossSite("Sec-Fetch-Site", "same-origin", "Origin", "http://127.0.0.1:4173"), "dashboard");
        assertFalse(crossSite("Sec-Fetch-Site", "same-origin", "Origin", "http://localhost:8080"), "Swagger UI");
        assertFalse(crossSite("Sec-Fetch-Site", "none"), "typed into the address bar");
        assertFalse(crossSite("Sec-Fetch-Site", "Same-Origin"));
        assertFalse(crossSite("Origin", "HTTP://LOCALHOST:5173"), "an older browser on the dashboard");
    }

    @Test
    void otherSitesAreCrossSite() {
        assertTrue(crossSite("Sec-Fetch-Site", "cross-site"), "an image on a hostile page");
        assertTrue(crossSite("Sec-Fetch-Site", "same-site"), "another port on this computer");
        assertTrue(crossSite("Sec-Fetch-Site", "something-new"), "an unknown value");
        assertTrue(crossSite("Sec-Fetch-Site", "same-origin", "Sec-Fetch-Site", "cross-site"), "a second header");
        assertTrue(crossSite("Origin", "https://evil.example"));
        assertTrue(crossSite("Origin", "http://localhost.evil.example"));
        assertTrue(crossSite("Origin", "null"), "a sandboxed page or a local file");
        assertTrue(crossSite("Origin", "file:///C:/page.html"));
        assertTrue(crossSite("Origin", "chrome-extension://abc"));
        assertTrue(crossSite("Origin", "not a url"));
        assertTrue(crossSite("Origin", ""));
        assertTrue(crossSite("Sec-Fetch-Site", "same-origin", "Origin", "https://evil.example"), "both must agree");
    }

    // ---- Security headers: which paths are exempt from the strict CSP ----

    @Test
    void onlyRealSwaggerUiPathsSkipTheStrictHeaders() {
        assertTrue(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui.html"));
        assertTrue(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui/index.html"));
        assertTrue(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui/swagger-ui-bundle.js"));

        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/api/v1/health"));
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/v3/api-docs"));
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/"));
    }

    @Test
    void pathTricksDoNotCountAsSwaggerUi() {
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui/../api/v1/health"));
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui/.."));
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui/%2e%2e/api/v1/health"));
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui/..;/api/v1/health"));
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui/index.html;x=1"));
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui/a/b"));
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui.html/x"));
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("//swagger-ui/index.html"));
        assertFalse(SecurityHeadersFilter.isSwaggerUiPath("/swagger-ui\\index.html"));
    }

    // ---- Request size limit ----

    @Test
    void bodyUpToTheLimitIsReadCompletely() throws IOException {
        assertEquals(10, new LimitedServletInputStream(new Body(10), 64).readAllBytes().length);
        assertEquals(64, new LimitedServletInputStream(new Body(64), 64).readAllBytes().length);
        assertEquals(0, new LimitedServletInputStream(new Body(0), 64).readAllBytes().length);
    }

    @Test
    void bodyOneByteOverTheLimitIsCutOff() {
        LimitedServletInputStream stream = new LimitedServletInputStream(new Body(65), 64);

        assertThrows(RequestTooLargeException.class, stream::readAllBytes);
    }

    @Test
    void hugeBodyIsCutOffWithoutBeingPulledIntoMemory() {
        Body body = new Body(5_000_000);
        LimitedServletInputStream stream = new LimitedServletInputStream(body, 65_536);

        assertThrows(RequestTooLargeException.class, stream::readAllBytes);
        assertEquals(65_537, body.bytesHandedOut, "at most one byte past the limit may be taken from the connection");
    }

    @Test
    void readingByteByByteIsLimitedToo() throws IOException {
        LimitedServletInputStream stream = new LimitedServletInputStream(new Body(100), 3);

        assertEquals(7, stream.read());
        assertEquals(7, stream.read());
        assertEquals(7, stream.read());
        assertThrows(RequestTooLargeException.class, stream::read);
        // It keeps failing: the caller cannot simply try again to get the rest.
        assertThrows(RequestTooLargeException.class, stream::read);
        assertThrows(RequestTooLargeException.class, () -> stream.read(new byte[8], 0, 8));
    }

    @Test
    void theLimitMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new RequestSizeLimitFilter(0));
        assertThrows(IllegalArgumentException.class, () -> new RequestSizeLimitFilter(-1));
    }

    /** A request body of the given size (every byte is 7) that counts how many bytes were taken from it. */
    private static final class Body extends ServletInputStream {

        private final ByteArrayInputStream content;
        private int bytesHandedOut;

        Body(int size) {
            byte[] bytes = new byte[size];
            java.util.Arrays.fill(bytes, (byte) 7);
            this.content = new ByteArrayInputStream(bytes);
        }

        @Override
        public int read() {
            int value = content.read();
            if (value != -1) {
                bytesHandedOut++;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            int count = content.read(buffer, offset, length);
            if (count > 0) {
                bytesHandedOut += count;
            }
            return count;
        }

        @Override
        public boolean isFinished() {
            return content.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void onlyHealthAndDocsArePublic() {
        for (String path : new String[] {"/api/v1/health", "/v3/api-docs", "/v3/api-docs/swagger-config",
                "/swagger-ui.html", "/swagger-ui/index.html"}) {
            assertTrue(ApiKeyAuthFilter.isPublicPath(path), path);
        }
        for (String path : new String[] {"/api/v1/keys", "/api/v1/health/", "/api/v1/health;x", "/api/v1/HEALTH",
                "/api/v1/health/../keys", "/v3/api-docs/../../api/v1/keys", "/swagger-ui/../api/v1/keys",
                "/v3/api-docs/a/b", "/", "", "/actuator"}) {
            assertFalse(ApiKeyAuthFilter.isPublicPath(path), path);
        }
    }

    // ---- Counting requests (KAN-58) ----

    @Test
    void aRequestThatCannotBeCountedIsRefusedAndRunsNothing() throws Exception {
        // For example the database stops between the key check and the count. Letting the request through would
        // switch the rate limit off exactly when the database is in trouble.
        Caller caller = new Caller(UUID.randomUUID(), UUID.randomUUID());
        ApiKeyService apiKeys = mock(ApiKeyService.class);
        when(apiKeys.authenticate("the-key")).thenReturn(Optional.of(caller));
        TeamLimit broken = team -> {
            throw new IllegalStateException("SELECT ... FROM request_counts failed");
        };
        RateLimiter failedChecks = new RateLimiter(20, Duration.ofMinutes(1), 10, Clock.systemUTC());
        ApiKeyAuthFilter filter = new ApiKeyAuthFilter(apiKeys, failedChecks, broken, LOCAL::isAllowed);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/keys");
        request.addHeader(ApiKeys.HEADER, "the-key");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(503, response.getStatus());
        assertEquals("{\"error\":\"service_unavailable\"}", response.getContentAsString());
        assertNull(chain.getRequest(), "the request must not reach a controller");
        assertNull(request.getAttribute(ApiKeyAuthFilter.CALLER_ATTRIBUTE));
        assertEquals(0, failedChecks.size(), "a valid key is not a failed check");
    }

    @Test
    void aTeamOverItsLimitGetsTheWaitAndRunsNothing() throws Exception {
        Caller caller = new Caller(UUID.randomUUID(), UUID.randomUUID());
        ApiKeyService apiKeys = mock(ApiKeyService.class);
        when(apiKeys.authenticate("the-key")).thenReturn(Optional.of(caller));
        List<UUID> asked = new ArrayList<>();
        TeamLimit overLimit = team -> {
            asked.add(team);
            return 3_600;
        };
        ApiKeyAuthFilter filter = new ApiKeyAuthFilter(apiKeys,
                new RateLimiter(20, Duration.ofMinutes(1), 10, Clock.systemUTC()), overLimit, LOCAL::isAllowed);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/keys");
        request.addHeader(ApiKeys.HEADER, "the-key");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(429, response.getStatus());
        assertEquals("3600", response.getHeader("Retry-After"));
        assertEquals(List.of(caller.accountId()), asked, "counted for the team of the key, once");
        assertNull(chain.getRequest());
    }
}
