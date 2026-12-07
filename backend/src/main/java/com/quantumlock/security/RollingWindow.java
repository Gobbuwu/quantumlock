package com.quantumlock.security;

import java.time.Duration;
import java.util.function.LongToIntFunction;

/**
 * The counting rule of both rate limiters (KAN-58): at most {@code limit} events in any window, for example in any
 * 60 seconds, and not in fixed minutes, where a caller could spend one limit at the end of a minute and another at
 * the start of the next.
 *
 * <p>A window is cut into equal slots (60 one-second slots for a minute) and events are counted per slot. Only the
 * slot of an event is known afterwards, not its exact time, so the rule looks at one slot more than the window:
 * every span of one window lies inside {@code slots + 1} slots in a row. It can make a caller wait up to one slot
 * longer than strictly needed, and it never allows one event too many. What is kept per caller does not grow with the
 * limit.
 */
public final class RollingWindow {

    private final long slotMillis;
    private final int slots;

    /** A window of the given length, counted in {@code slots} equal parts. */
    public RollingWindow(Duration window, int slots) {
        if (window.isNegative() || window.isZero() || slots < 1 || window.toMillis() < slots) {
            throw new IllegalArgumentException("window and slots must be positive");
        }
        this.slotMillis = window.toMillis() / slots;
        this.slots = slots;
    }

    /** Length of one slot in whole seconds, the name under which a slot's count is stored. */
    public int slotSeconds() {
        return Math.toIntExact(slotMillis / 1000);
    }

    /** The slot that the moment falls into. */
    public long slotAt(long millis) {
        return Math.floorDiv(millis, slotMillis);
    }

    /** The oldest slot that still counts at {@code nowSlot}. Older ones can be forgotten. */
    public long oldestSlot(long nowSlot) {
        return nowSlot - slots;
    }

    /** Events counted in the slots that still count now. */
    public long total(LongToIntFunction countOfSlot, long nowMillis) {
        long nowSlot = slotAt(nowMillis);
        long total = 0;
        for (long slot = oldestSlot(nowSlot); slot <= nowSlot; slot++) {
            total += countOfSlot.applyAsInt(slot);
        }
        return total;
    }

    /**
     * 0 when fewer than {@code limit} events count now, so one more may go ahead. Otherwise the whole seconds to
     * wait (at least 1) until enough of the oldest slots have stopped counting.
     */
    public long waitSeconds(LongToIntFunction countOfSlot, int limit, long nowMillis) {
        long remaining = total(countOfSlot, nowMillis);
        if (remaining < limit) {
            return 0;
        }
        long nowSlot = slotAt(nowMillis);
        long slot = oldestSlot(nowSlot);
        for (; slot < nowSlot; slot++) {
            remaining -= countOfSlot.applyAsInt(slot);
            if (remaining < limit) {
                break;
            }
        }
        // The slot stops counting once it is older than the oldest slot that counts.
        return seconds((slot + slots + 1) * slotMillis - nowMillis);
    }

    /** The longest wait there can be: until a slot that is counted now has stopped counting. */
    public long longestWaitSeconds() {
        return seconds((slots + 1) * slotMillis);
    }

    private static long seconds(long millis) {
        return Math.max(1, (millis + 999) / 1000);
    }
}
