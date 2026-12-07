package com.quantumlock.security;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Counts events per key (a client address) in memory and allows at most {@code limit} of them in any window, by
 * default any 60 seconds (KAN-31, KAN-58). The counting rule is {@link RollingWindow}: there are no fixed minutes,
 * so a caller cannot get twice the limit across the turn of a minute.
 *
 * <p>Memory is capped: at most {@code maxEntries} keys are tracked, each with a fixed number of counters whatever the
 * limit. When the table is full even after dropping keys with nothing left to count, a key it does not know yet is
 * treated as over the limit, so a flood of made-up keys can neither use up memory nor slip past the limit.
 * Thread-safe.
 *
 * <p>Requests of a team are counted in the database instead, by {@link TeamRequestLimits}, so that count survives a
 * restart. This one counts failed API-key checks, which must never cause a database write.
 */
public final class RateLimiter {

    /** Most keys tracked at once. */
    public static final int DEFAULT_MAX_ENTRIES = 10_000;

    /** Parts a window is counted in. */
    private static final int SLOTS = 60;

    private final int limit;
    private final RollingWindow window;
    private final int maxEntries;
    private final Clock clock;
    private final Map<String, Counts> entries = new HashMap<>();

    /** The counts of one key: a ring with one place per slot that can still count. */
    private static final class Counts {
        final long[] slots = new long[SLOTS + 1];
        final int[] counts = new int[SLOTS + 1];
        long newest;
        long reported = Long.MIN_VALUE;

        Counts() {
            Arrays.fill(slots, Long.MIN_VALUE);
        }

        int at(long slot) {
            int place = (int) Math.floorMod(slot, (long) slots.length);
            return slots[place] == slot ? counts[place] : 0;
        }

        void add(long slot) {
            int place = (int) Math.floorMod(slot, (long) slots.length);
            if (slots[place] != slot) {
                slots[place] = slot;
                counts[place] = 0;
            }
            counts[place]++;
            newest = slot;
        }
    }

    public RateLimiter(int limit, Duration window, int maxEntries, Clock clock) {
        if (limit < 1 || window.isNegative() || window.isZero() || maxEntries < 1) {
            throw new IllegalArgumentException("limit, window and maxEntries must be positive");
        }
        this.limit = limit;
        this.window = new RollingWindow(window, SLOTS);
        this.maxEntries = maxEntries;
        this.clock = clock;
    }

    /**
     * Counts one event for the key unless it is already at the limit. Returns 0 when the event may go ahead,
     * otherwise the whole seconds to wait (at least 1), for a Retry-After header.
     */
    public synchronized long acquire(String key) {
        long now = clock.millis();
        Counts counts = current(key, now);
        if (counts == null) {
            return window.longestWaitSeconds();
        }
        long wait = window.waitSeconds(counts::at, limit, now);
        if (wait == 0) {
            counts.add(window.slotAt(now));
        }
        return wait;
    }

    /** Seconds to wait before the key may go ahead, or 0. Counts nothing. */
    public synchronized long waitSeconds(String key) {
        long now = clock.millis();
        Counts counts = entries.get(key);
        if (counts != null && finished(counts, now)) {
            entries.remove(key);
            counts = null;
        }
        if (counts == null) {
            return roomFor(now) ? 0 : window.longestWaitSeconds();
        }
        return window.waitSeconds(counts::at, limit, now);
    }

    /**
     * Counts one event for the key, whatever the count. True when this event reached the limit and that was not
     * reported for the key within the last window, so a caller that logs it does so once, not for every event.
     */
    public synchronized boolean record(String key) {
        long now = clock.millis();
        Counts counts = current(key, now);
        if (counts == null) {
            return false;
        }
        long slot = window.slotAt(now);
        counts.add(slot);
        if (window.total(counts::at, now) < limit || counts.reported >= window.oldestSlot(slot)) {
            return false;
        }
        counts.reported = slot;
        return true;
    }

    /** Number of keys tracked right now, for tests. */
    synchronized int size() {
        return entries.size();
    }

    /** The key's counts, started if needed. Null when the table is full. */
    private Counts current(String key, long now) {
        Counts counts = entries.get(key);
        if (counts != null) {
            return counts;
        }
        if (!roomFor(now)) {
            return null;
        }
        counts = new Counts();
        entries.put(key, counts);
        return counts;
    }

    /** True when one more key fits, after dropping the keys with nothing left to count. */
    private boolean roomFor(long now) {
        if (entries.size() < maxEntries) {
            return true;
        }
        for (Iterator<Counts> it = entries.values().iterator(); it.hasNext(); ) {
            if (finished(it.next(), now)) {
                it.remove();
            }
        }
        return entries.size() < maxEntries;
    }

    /** True when none of the key's events counts any more. */
    private boolean finished(Counts counts, long now) {
        return counts.newest < window.oldestSlot(window.slotAt(now));
    }
}
