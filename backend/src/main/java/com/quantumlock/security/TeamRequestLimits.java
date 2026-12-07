package com.quantumlock.security;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.quantumlock.account.AccountRepository;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The requests a team may make, all its API keys together: at most {@code perMinute} in any 60 seconds and at most
 * {@code perDay} in any 24 hours (KAN-31, KAN-54, KAN-58).
 *
 * <ul>
 *   <li>The counts are rows of the request_counts table, not memory, so they survive a restart of the backend and
 *       two backends on one database count together.</li>
 *   <li>The counting rule is {@link RollingWindow}: no fixed minutes or days, so there is no moment at which a team
 *       gets a second allowance. The limit per day also bounds how fast a team can add audit rows.</li>
 *   <li>Each decision runs in one transaction with the team's account row locked, the same lock as the limit on API
 *       keys (KAN-46), so requests of a team at the same moment are counted one after the other and cannot both
 *       take the last place.</li>
 *   <li>A team has at most 61 one-second counts and 25 one-hour counts, whatever the limits: older ones are deleted
 *       on its next request. A refused request is not counted, so refusals cannot extend the wait.</li>
 * </ul>
 */
public class TeamRequestLimits implements TeamLimit, InitializingBean {

    private static final String UPGRADE_HINT = "Could not read the request_counts table. A database set up before "
            + "KAN-58 does not have it: run database/upgrades/002-request-counts.sql on it (see database/README.md), "
            + "then start again.";

    private final AccountRepository accounts;
    private final RequestCountRepository counts;
    private final TransactionTemplate transaction;
    private final int perMinute;
    private final int perDay;
    private final Clock clock;
    private final RollingWindow minute = new RollingWindow(Duration.ofMinutes(1), 60);
    private final RollingWindow day = new RollingWindow(Duration.ofDays(1), 24);

    public TeamRequestLimits(AccountRepository accounts, RequestCountRepository counts,
            PlatformTransactionManager transactions, int perMinute, int perDay, Clock clock) {
        if (perMinute < 1 || perDay < 1) {
            throw new IllegalArgumentException("limits must be positive");
        }
        this.accounts = accounts;
        this.counts = counts;
        this.transaction = new TransactionTemplate(transactions);
        this.perMinute = perMinute;
        this.perDay = perDay;
        this.clock = clock;
    }

    /**
     * Refuses to start on a database from before KAN-58, with the way to fix it. Otherwise every request with a
     * valid key would get 503.
     */
    @Override
    public void afterPropertiesSet() {
        try {
            transaction.executeWithoutResult(status -> counts.findByAccountId(new UUID(0, 0)));
        } catch (RuntimeException e) {
            throw new IllegalStateException(UPGRADE_HINT);
        }
    }

    @Override
    public long acquire(UUID accountId) {
        Long wait = transaction.execute(status -> acquireLocked(accountId));
        return wait == null ? 0 : wait;
    }

    private long acquireLocked(UUID accountId) {
        // The caller's key belongs to this account, so it exists; the lookup is for the lock.
        accounts.findForUpdate(accountId).orElseThrow(IllegalStateException::new);
        long now = clock.millis();
        Map<Long, RequestCountEntity> seconds = new HashMap<>();
        Map<Long, RequestCountEntity> hours = new HashMap<>();
        boolean oldSeconds = false;
        boolean oldHours = false;
        List<RequestCountEntity> rows = counts.findByAccountId(accountId);
        for (RequestCountEntity row : rows) {
            if (row.getSlotSeconds() == minute.slotSeconds()) {
                seconds.put(row.getSlot(), row);
                oldSeconds |= row.getSlot() < minute.oldestSlot(minute.slotAt(now));
            } else if (row.getSlotSeconds() == day.slotSeconds()) {
                hours.put(row.getSlot(), row);
                oldHours |= row.getSlot() < day.oldestSlot(day.slotAt(now));
            }
        }
        if (oldSeconds) {
            counts.deleteOlder(accountId, minute.slotSeconds(), minute.oldestSlot(minute.slotAt(now)));
        }
        if (oldHours) {
            counts.deleteOlder(accountId, day.slotSeconds(), day.oldestSlot(day.slotAt(now)));
        }
        long wait = Math.max(
                minute.waitSeconds(slot -> requests(seconds, slot), perMinute, now),
                day.waitSeconds(slot -> requests(hours, slot), perDay, now));
        if (wait == 0) {
            countOne(accountId, seconds, minute, now);
            countOne(accountId, hours, day, now);
        }
        return wait;
    }

    private void countOne(UUID accountId, Map<Long, RequestCountEntity> rows, RollingWindow window, long now) {
        long slot = window.slotAt(now);
        RequestCountEntity row = rows.get(slot);
        if (row == null) {
            counts.save(new RequestCountEntity(accountId, window.slotSeconds(), slot));
        } else {
            row.addOne();
        }
    }

    private static int requests(Map<Long, RequestCountEntity> rows, long slot) {
        RequestCountEntity row = rows.get(slot);
        return row == null ? 0 : row.getRequests();
    }
}
