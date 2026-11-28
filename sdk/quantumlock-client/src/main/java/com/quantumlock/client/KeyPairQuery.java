package com.quantumlock.client;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Which page of the key pair list to read: page size and where to start. Immutable: every method returns a new
 * query. Start with {@link #newest()}, and pass a page's {@link KeyPairPage#nextBefore()} to {@link #before(UUID)}
 * for the next, older page.
 */
public final class KeyPairQuery {

    /** Key pairs per page when no limit is set. */
    public static final int DEFAULT_LIMIT = 50;
    /** Most key pairs the API returns in one page. */
    public static final int MAX_LIMIT = 100;

    private final int limit;
    private final UUID before;

    private KeyPairQuery(int limit, UUID before) {
        this.limit = limit;
        this.before = before;
    }

    /** The newest {@value #DEFAULT_LIMIT} key pairs. */
    public static KeyPairQuery newest() {
        return new KeyPairQuery(DEFAULT_LIMIT, null);
    }

    /** Key pairs per page, 1 to {@value #MAX_LIMIT}. */
    public KeyPairQuery limit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be 1 to " + MAX_LIMIT);
        }
        return new KeyPairQuery(limit, before);
    }

    /** Start after this key pair: the {@link KeyPairPage#nextBefore()} of the previous page. */
    public KeyPairQuery before(UUID cursor) {
        return new KeyPairQuery(limit, Objects.requireNonNull(cursor, "cursor"));
    }

    public int limit() {
        return limit;
    }

    public Optional<UUID> before() {
        return Optional.ofNullable(before);
    }

    /** The query string. A UUID prints in the one spelling the API accepts, so nothing needs escaping. */
    String toQueryString() {
        return "limit=" + limit + (before == null ? "" : "&before=" + before);
    }

    @Override
    public String toString() {
        return "KeyPairQuery[" + toQueryString() + "]";
    }
}
