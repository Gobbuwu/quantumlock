package com.quantumlock.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/** The rate limiter's counting, rolling window, Retry-After values and memory cap, with a test clock (KAN-31, KAN-58). */
class RateLimiterTest {

    /** A clock that moves only when told to. */
    static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-11-23T10:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private final TestClock clock = new TestClock();

    @Test
    void theLimitIsInclusiveAndTheWaitRunsUntilEnoughEventsAreOlderThanTheWindow() {
        RateLimiter limiter = new RateLimiter(3, Duration.ofMinutes(1), 100, clock);

        assertEquals(0, limiter.acquire("a"));
        assertEquals(0, limiter.acquire("a"));
        clock.advance(Duration.ofSeconds(20));
        assertEquals(0, limiter.acquire("a"));
        // Events are counted by the second they fell in, so the wait runs to the end of the oldest one's second
        // plus a minute: one second more than its exact time would need, never less.
        assertEquals(41, limiter.acquire("a"), "the fourth waits until the first two are over a minute old");
        clock.advance(Duration.ofMillis(40_001));
        assertEquals(1, limiter.acquire("a"), "never less than one second");
        clock.advance(Duration.ofMillis(999));
        assertEquals(0, limiter.acquire("a"), "the first two no longer count");
        assertEquals(0, limiter.acquire("a"));
        assertEquals(20, limiter.acquire("a"), "now the one from second 20 has to become a minute old");
    }

    @Test
    void thereIsNoMomentAtWhichTheLimitStartsAgain() {
        // KAN-58. With fixed minutes, 3 events at the end of one minute and 3 at the start of the next all passed:
        // twice the limit within two seconds.
        RateLimiter limiter = new RateLimiter(3, Duration.ofMinutes(1), 100, clock);
        clock.advance(Duration.ofSeconds(59));
        for (int i = 0; i < 3; i++) {
            assertEquals(0, limiter.acquire("a"));
        }
        clock.advance(Duration.ofSeconds(1));
        assertEquals(60, limiter.acquire("a"), "the turn of the minute changes nothing");
        clock.advance(Duration.ofSeconds(59));
        assertEquals(1, limiter.acquire("a"));
        clock.advance(Duration.ofSeconds(1));
        assertEquals(0, limiter.acquire("a"));
    }

    @Test
    void noMinuteEverHoldsMoreThanTheLimitWhateverTheTiming() {
        // Calls at random moments over 20 minutes, for several limits. Afterwards every span of 60 seconds, starting
        // at each allowed call, must hold at most the limit.
        java.util.Random random = new java.util.Random(58);
        for (int limit : new int[] {1, 2, 7, 120}) {
            TestClock ownClock = new TestClock();
            RateLimiter limiter = new RateLimiter(limit, Duration.ofMinutes(1), 100, ownClock);
            List<Long> allowed = new ArrayList<>();
            int allowedEarlierThanSaid = 0;
            int refusedAfterTheWait = 0;
            long notBefore = 0;
            long promised = Long.MAX_VALUE;
            for (int i = 0; i < 20_000; i++) {
                ownClock.advance(Duration.ofMillis(random.nextInt(limit == 120 ? 80 : 4_000)));
                long now = ownClock.millis();
                long wait = limiter.acquire("a");
                if (wait == 0) {
                    allowed.add(now);
                    if (now < notBefore) {
                        allowedEarlierThanSaid++;
                    }
                    promised = Long.MAX_VALUE;
                } else {
                    assertTrue(wait <= 61, "wait " + wait);
                    if (now >= promised) {
                        refusedAfterTheWait++;
                    }
                    // The answer is rounded up to whole seconds, so the true wait is at most a second shorter.
                    notBefore = now + (wait - 1) * 1000;
                    promised = now + wait * 1000;
                }
            }
            assertTrue(allowed.size() > limit * 10, "the test must allow many calls: " + allowed.size());
            assertEquals(0, refusedAfterTheWait, "a caller that waits as long as it was told is let through");
            assertEquals(0, allowedEarlierThanSaid, "the wait is not longer than it has to be");
            for (int from = 0; from < allowed.size(); from++) {
                int inWindow = 0;
                for (int i = from; i < allowed.size() && allowed.get(i) < allowed.get(from) + 60_000; i++) {
                    inWindow++;
                }
                assertTrue(inWindow <= limit, inWindow + " calls in one minute with limit " + limit);
            }
        }
    }

    @Test
    void theWaitIsNeverLongerThanNeededByMoreThanOneSecond() {
        RateLimiter limiter = new RateLimiter(1, Duration.ofMinutes(1), 100, clock);
        clock.advance(Duration.ofMillis(999));
        assertEquals(0, limiter.acquire("a"));
        clock.advance(Duration.ofMillis(1));
        assertEquals(60, limiter.acquire("a"));
        clock.advance(Duration.ofMillis(59_999));
        assertEquals(1, limiter.acquire("a"), "a minute after the event, still within its second's extra");
        clock.advance(Duration.ofMillis(1));
        assertEquals(0, limiter.acquire("a"), "one second later it is allowed");
    }

    @Test
    void refusedEventsAreNotCountedSoTheyCannotExtendTheWait() {
        RateLimiter limiter = new RateLimiter(1, Duration.ofMinutes(1), 100, clock);
        assertEquals(0, limiter.acquire("a"));
        for (int i = 0; i < 50; i++) {
            limiter.acquire("a");
        }
        clock.advance(Duration.ofSeconds(61));
        assertEquals(0, limiter.acquire("a"));
    }

    @Test
    void keysAreCountedSeparately() {
        RateLimiter limiter = new RateLimiter(1, Duration.ofMinutes(1), 100, clock);
        assertEquals(0, limiter.acquire("a"));
        assertEquals(0, limiter.acquire("b"));
        assertTrue(limiter.acquire("a") > 0);
        assertTrue(limiter.acquire("b") > 0);
    }

    @Test
    void failuresAreRecordedAndCheckedSeparately() {
        RateLimiter limiter = new RateLimiter(2, Duration.ofMinutes(1), 100, clock);

        assertEquals(0, limiter.waitSeconds("10.0.0.1"));
        assertFalse(limiter.record("10.0.0.1"));
        assertEquals(0, limiter.waitSeconds("10.0.0.1"), "checking counts nothing");
        assertEquals(0, limiter.waitSeconds("10.0.0.1"));
        assertTrue(limiter.record("10.0.0.1"), "this failure reached the limit");
        assertEquals(61, limiter.waitSeconds("10.0.0.1"));
        assertFalse(limiter.record("10.0.0.1"), "reported once per window");
        clock.advance(Duration.ofSeconds(61));
        assertEquals(0, limiter.waitSeconds("10.0.0.1"));
        assertFalse(limiter.record("10.0.0.1"));
        assertTrue(limiter.record("10.0.0.1"), "reported again once the earlier report is over a minute old");
    }

    @Test
    void memoryIsCappedAndAFullTableRefusesNewKeys() {
        RateLimiter limiter = new RateLimiter(5, Duration.ofMinutes(1), 3, clock);
        for (String key : List.of("a", "b", "c")) {
            assertEquals(0, limiter.acquire(key));
        }

        assertEquals(61, limiter.acquire("d"), "a made-up key cannot push out the ones being counted");
        assertEquals(61, limiter.waitSeconds("e"));
        assertFalse(limiter.record("f"));
        assertEquals(3, limiter.size());
        assertEquals(0, limiter.acquire("a"), "keys already tracked carry on");

        clock.advance(Duration.ofSeconds(60));
        assertEquals(61, limiter.acquire("d"), "their events still count");
        clock.advance(Duration.ofSeconds(1));
        assertEquals(0, limiter.acquire("d"), "keys with nothing left to count make room");
        assertEquals(1, limiter.size());
    }

    @Test
    void manyThreadsNeverGetMoreThanTheLimit() throws Exception {
        RateLimiter limiter = new RateLimiter(100, Duration.ofMinutes(1), 100, clock);
        AtomicInteger allowed = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < 100; i++) {
                        if (limiter.acquire("shared") == 0) {
                            allowed.incrementAndGet();
                        }
                    }
                }));
            }
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(100, allowed.get());
    }

    @Test
    void badSettingsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(0, Duration.ofMinutes(1), 1, clock));
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(1, Duration.ZERO, 1, clock));
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(1, Duration.ofMinutes(1), 0, clock));
    }
}
