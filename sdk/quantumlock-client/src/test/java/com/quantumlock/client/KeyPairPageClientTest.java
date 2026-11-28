package com.quantumlock.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Pages of the key pair list (KAN-45) against a fake API: the query sent, the pages read and every refused answer. */
class KeyPairPageClientTest {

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
    void oneDefaultPageAsksForTheNewest50() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        api.respond(200, page(null, a, b));

        KeyPairPage page = client.listKeyPairs(KeyPairQuery.newest());

        FakeApi.Request request = api.onlyRequest();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/api/v1/keys");
        assertThat(request.rawQuery()).isEqualTo("limit=50");
        assertThat(request.header("X-api-key")).isEqualTo(API_KEY);
        assertThat(page.keyPairs()).extracting(KeyPairInfo::keyPairId).containsExactly(a, b);
        assertThat(page.nextBefore()).isEmpty();
    }

    @Test
    void theLimitAndCursorAreSent() {
        UUID cursor = UUID.randomUUID();
        UUID last = UUID.randomUUID();
        api.respond(200, page(last, UUID.randomUUID(), last));

        KeyPairPage page = client.listKeyPairs(KeyPairQuery.newest().limit(2).before(cursor));

        assertThat(api.onlyRequest().rawQuery()).isEqualTo("limit=2&before=" + cursor);
        assertThat(page.nextBefore()).hasValue(last);
    }

    @Test
    void listingAllFollowsEveryPageInOrder() {
        List<UUID> all = IntStream.range(0, 250).mapToObj(i -> UUID.randomUUID()).toList();
        api.respond(request -> FakeApi.Answer.json(200, serve(all, request.rawQuery())));

        List<KeyPairInfo> listed = client.listKeyPairs();

        assertThat(listed).extracting(KeyPairInfo::keyPairId).containsExactlyElementsOf(all);
        assertThat(api.requests()).extracting(FakeApi.Request::rawQuery).containsExactly(
                "limit=100", "limit=100&before=" + all.get(99), "limit=100&before=" + all.get(199));
    }

    @Test
    void listingAllStopsAfter10000KeyPairsSoABrokenApiCannotKeepItPaging() {
        // Always a full page with a cursor, forever.
        api.respond(request -> {
            UUID[] ids = IntStream.range(0, 100).mapToObj(i -> UUID.randomUUID()).toArray(UUID[]::new);
            return FakeApi.Answer.json(200, page(ids[99], ids));
        });

        assertThatThrownBy(() -> client.listKeyPairs())
                .isInstanceOf(QuantumLockResponseException.class)
                .hasMessageContaining("more than 10000 key pairs");
        assertThat(api.requests()).hasSize(100);
    }

    @Test
    void moreKeyPairsThanAskedForAreRefused() {
        api.respond(200, page(null, UUID.randomUUID(), UUID.randomUUID()));
        assertThatThrownBy(() -> client.listKeyPairs(KeyPairQuery.newest().limit(1)))
                .isInstanceOf(QuantumLockResponseException.class);
    }

    @Test
    void aCursorThatIsNotTheLastKeyPairIsRefused() {
        UUID first = UUID.randomUUID();
        api.respond(200, page(first, first, UUID.randomUUID()));
        assertThatThrownBy(() -> client.listKeyPairs(KeyPairQuery.newest().limit(2)))
                .isInstanceOf(QuantumLockResponseException.class)
                .hasMessage("response field nextBefore is not the last key pair");
    }

    @Test
    void aCursorOnAPageThatIsNotFullIsRefused() {
        UUID only = UUID.randomUUID();
        api.respond(200, page(only, only));
        assertThatThrownBy(() -> client.listKeyPairs(KeyPairQuery.newest().limit(5)))
                .isInstanceOf(QuantumLockResponseException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 101})
    void aLimitOutsideTheApisRangeIsRefusedBeforeAnyCall(int limit) {
        assertThatThrownBy(() -> KeyPairQuery.newest().limit(limit)).isInstanceOf(IllegalArgumentException.class);
        assertThat(api.requests()).isEmpty();
    }

    @Test
    void queriesAreImmutable() {
        KeyPairQuery base = KeyPairQuery.newest();
        KeyPairQuery narrowed = base.limit(5).before(UUID.randomUUID());
        assertThat(base.limit()).isEqualTo(50);
        assertThat(base.before()).isEmpty();
        assertThat(narrowed.limit()).isEqualTo(5);
        assertThatThrownBy(() -> base.before(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> client.listKeyPairs(null)).isInstanceOf(NullPointerException.class);
    }

    // ---- Helpers ----------------------------------------------------------------------------------

    /** Answers like the API: the page after the cursor in the query, newest first. */
    private static String serve(List<UUID> all, String query) {
        int limit = Integer.parseInt(query.replaceAll("limit=(\\d+).*", "$1"));
        int start = 0;
        if (query.contains("before=")) {
            start = all.indexOf(UUID.fromString(query.replaceAll(".*before=", ""))) + 1;
        }
        List<UUID> slice = new ArrayList<>(all.subList(start, Math.min(all.size(), start + limit)));
        boolean more = start + limit < all.size();
        return page(more ? slice.get(slice.size() - 1) : null, slice.toArray(UUID[]::new));
    }

    static String page(UUID nextBefore, UUID... ids) {
        String items = java.util.Arrays.stream(ids)
                .map(id -> QuantumLockClientTest.keyPairJson(id, "ML-KEM-1024", "active"))
                .collect(Collectors.joining(","));
        return "{\"keyPairs\":[" + items + "],\"nextBefore\":" + (nextBefore == null ? "null" : "\"" + nextBefore + "\"") + "}";
    }
}
