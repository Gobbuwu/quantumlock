package com.quantumlock.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.quantumlock.account.AccountRepository;
import com.quantumlock.security.RateLimiterTest.TestClock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The limits on a team's requests, counted in the database (KAN-58), with a test clock: the exact limits, no second
 * allowance at the turn of a minute or after a restart, the limit per day, what is stored and requests at the same
 * moment. Each test uses a team of its own.
 */
@SpringBootTest
@ActiveProfiles("test")
class TeamRequestLimitsTest {

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private RequestCountRepository counts;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private final TestClock clock = new TestClock();

    @Test
    void theLimitIsInclusiveAndTheWaitRunsUntilEnoughRequestsAreOlderThanAMinute() {
        TeamRequestLimits limits = limits(3, 1000);
        UUID team = newTeam();

        assertEquals(0, limits.acquire(team));
        assertEquals(0, limits.acquire(team));
        clock.advance(Duration.ofSeconds(20));
        assertEquals(0, limits.acquire(team));
        assertEquals(41, limits.acquire(team), "the fourth waits until the first two are over a minute old");
        clock.advance(Duration.ofSeconds(40));
        assertEquals(1, limits.acquire(team));
        clock.advance(Duration.ofSeconds(1));
        assertEquals(0, limits.acquire(team));
        assertEquals(0, limits.acquire(team));
        assertEquals(20, limits.acquire(team));
    }

    @Test
    void thereIsNoMomentAtWhichTheLimitStartsAgain() {
        TeamRequestLimits limits = limits(3, 1000);
        UUID team = newTeam();
        clock.advance(Duration.ofSeconds(59));
        for (int i = 0; i < 3; i++) {
            assertEquals(0, limits.acquire(team));
        }
        clock.advance(Duration.ofSeconds(1));
        assertEquals(60, limits.acquire(team), "the turn of the minute changes nothing");
        clock.advance(Duration.ofSeconds(60));
        assertEquals(0, limits.acquire(team));
    }

    @Test
    void aRestartDoesNotGiveANewAllowance() {
        UUID team = newTeam();
        TeamRequestLimits beforeRestart = limits(2, 1000);
        assertEquals(0, beforeRestart.acquire(team));
        assertEquals(0, beforeRestart.acquire(team));

        // A backend that has just started knows only what is in the database.
        TeamRequestLimits afterRestart = limits(2, 1000);
        assertEquals(61, afterRestart.acquire(team));
        clock.advance(Duration.ofSeconds(61));
        assertEquals(0, afterRestart.acquire(team));
    }

    @Test
    void theLimitPerDayHoldsWhateverThePerMinuteLimitAllows() {
        TeamRequestLimits limits = limits(1000, 5);
        UUID team = newTeam();
        for (int i = 0; i < 5; i++) {
            assertEquals(0, limits.acquire(team));
            clock.advance(Duration.ofMinutes(2));
        }
        // 10:10. The five requests fell in the hour from 10:00, which stops counting 25 hours after it began.
        assertEquals(Duration.ofHours(25).minusMinutes(10).toSeconds(), limits.acquire(team));
        clock.advance(Duration.ofHours(24));
        assertEquals(Duration.ofMinutes(50).toSeconds(), limits.acquire(team), "a day later is still inside the hour");
        clock.advance(Duration.ofMinutes(50));
        assertEquals(0, limits.acquire(team));
    }

    @Test
    void noDayEverHoldsMoreThanTheLimit() {
        // One request every 5 minutes for 3 days, limit 100 a day: every span of 24 hours holds at most 100.
        TeamRequestLimits limits = limits(1000, 100);
        UUID team = newTeam();
        List<Long> allowed = new ArrayList<>();
        for (int i = 0; i < 3 * 24 * 12; i++) {
            if (limits.acquire(team) == 0) {
                allowed.add(clock.millis());
            }
            clock.advance(Duration.ofMinutes(5));
        }
        assertTrue(allowed.size() >= 200, "allowed " + allowed.size());
        for (int from = 0; from < allowed.size(); from++) {
            int inDay = 0;
            for (int i = from; i < allowed.size() && allowed.get(i) < allowed.get(from) + 86_400_000L; i++) {
                inDay++;
            }
            assertTrue(inDay <= 100, inDay + " requests in one day");
        }
    }

    @Test
    void aRefusedRequestIsNotCountedSoItCannotExtendTheWait() {
        TeamRequestLimits limits = limits(1, 1000);
        UUID team = newTeam();
        assertEquals(0, limits.acquire(team));
        for (int i = 0; i < 20; i++) {
            assertEquals(61, limits.acquire(team));
        }
        assertEquals(1, stored(team, 1), "one request counted for the minute");
        assertEquals(1, stored(team, 3600), "one request counted for the day");
        clock.advance(Duration.ofSeconds(61));
        assertEquals(0, limits.acquire(team));
    }

    @Test
    void teamsAreCountedSeparately() {
        TeamRequestLimits limits = limits(1, 1000);
        UUID busy = newTeam();
        UUID other = newTeam();
        assertEquals(0, limits.acquire(busy));
        assertEquals(61, limits.acquire(busy));
        assertEquals(0, limits.acquire(other));
    }

    @Test
    void requestsInTheSameSecondShareOneRowAndOldRowsAreDeleted() {
        TeamRequestLimits limits = limits(1000, 100_000);
        UUID team = newTeam();
        for (int i = 0; i < 3; i++) {
            assertEquals(0, limits.acquire(team));
        }
        assertEquals(1, rows(team, 1));
        assertEquals(1, rows(team, 3600));
        assertEquals(3, stored(team, 1));

        // One request a second for 5 minutes, then one an hour for 3 days: the rows never pile up.
        for (int i = 0; i < 300; i++) {
            clock.advance(Duration.ofSeconds(1));
            assertEquals(0, limits.acquire(team));
            assertTrue(rows(team, 1) <= 61, "one-second rows: " + rows(team, 1));
        }
        for (int i = 0; i < 72; i++) {
            clock.advance(Duration.ofHours(1));
            assertEquals(0, limits.acquire(team));
            assertTrue(rows(team, 3600) <= 25, "one-hour rows: " + rows(team, 3600));
        }
        assertEquals(1, rows(team, 1), "only the newest second is left");
        assertEquals(25, rows(team, 3600));
    }

    @Test
    void requestsAtTheSameMomentNeverGetMoreThanTheLimit() throws Exception {
        TeamRequestLimits limits = limits(50, 1000);
        UUID team = newTeam();
        AtomicInteger allowed = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < 20; i++) {
                        if (limits.acquire(team) == 0) {
                            allowed.incrementAndGet();
                        }
                    }
                }));
            }
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(50, allowed.get());
        assertEquals(50, stored(team, 1));
        assertEquals(50, stored(team, 3600));
    }

    @Test
    void aTeamThatDoesNotExistIsRefused() {
        assertThrows(IllegalStateException.class, () -> limits(5, 5).acquire(UUID.randomUUID()));
    }

    @Test
    void startingOnADatabaseWithoutTheTableStopsWithTheWayToFixIt() {
        limits(5, 5).afterPropertiesSet();

        RequestCountRepository noTable = mock(RequestCountRepository.class);
        when(noTable.findByAccountId(any())).thenThrow(
                new InvalidDataAccessResourceUsageException("relation \"request_counts\" does not exist"));
        TeamRequestLimits limits = new TeamRequestLimits(accounts, noTable, transactions, 5, 5, clock);
        IllegalStateException e = assertThrows(IllegalStateException.class, limits::afterPropertiesSet);
        assertTrue(e.getMessage().contains("database/upgrades/002-request-counts.sql"), e.getMessage());
    }

    @Test
    void limitsBelowOneAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> limits(0, 5));
        assertThrows(IllegalArgumentException.class, () -> limits(5, 0));
    }

    private TeamRequestLimits limits(int perMinute, int perDay) {
        return new TeamRequestLimits(accounts, counts, transactions, perMinute, perDay, clock);
    }

    private UUID newTeam() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                id, "Request count test team", "request-count-test@example.com");
        return id;
    }

    /** Requests counted for the team in slots of the given length. */
    private int stored(UUID team, int slotSeconds) {
        return jdbc.queryForObject(
                "SELECT COALESCE(SUM(requests), 0) FROM request_counts WHERE account_id = ? AND slot_seconds = ?",
                Integer.class, team, slotSeconds);
    }

    private int rows(UUID team, int slotSeconds) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM request_counts WHERE account_id = ? AND slot_seconds = ?",
                Integer.class, team, slotSeconds);
    }
}
