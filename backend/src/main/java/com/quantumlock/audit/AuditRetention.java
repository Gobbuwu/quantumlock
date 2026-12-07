package com.quantumlock.audit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * How long audit entries are kept (KAN-57). Set in backend/.env as AUDIT_RETENTION_DAYS: 0, the default, keeps them
 * for ever; 30 to 3650 deletes entries older than that many days, once an hour. With the limit on requests per day
 * this bounds what a team can make the audit log grow to.
 *
 * <p>Deleting audit entries removes evidence, so it is off unless switched on, cannot be set below 30 days, and
 * every run that deletes something says so in the log. The application refuses to start with another value.
 */
@Component
public class AuditRetention {

    static final int SHORTEST_DAYS = 30;

    /** About ten years. */
    static final int LONGEST_DAYS = 3650;

    private static final Logger log = LoggerFactory.getLogger(AuditRetention.class);

    private final AuditLogRepository auditLogs;
    private final int days;
    private final Clock clock;

    @Autowired
    public AuditRetention(AuditLogRepository auditLogs, @Value("${quantumlock.audit.retention-days:0}") int days) {
        this(auditLogs, days, Clock.systemUTC());
    }

    AuditRetention(AuditLogRepository auditLogs, int days, Clock clock) {
        if (days != 0 && (days < SHORTEST_DAYS || days > LONGEST_DAYS)) {
            throw new IllegalStateException("AUDIT_RETENTION_DAYS must be 0 (keep for ever) or " + SHORTEST_DAYS
                    + " to " + LONGEST_DAYS + " days.");
        }
        this.auditLogs = auditLogs;
        this.days = days;
        this.clock = clock;
    }

    /** Deletes the entries that are older than the setting allows. Returns how many, 0 when nothing is deleted. */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1H")
    public int deleteExpired() {
        if (days == 0) {
            return 0;
        }
        Instant oldestKept = clock.instant().minus(Duration.ofDays(days));
        try {
            int deleted = auditLogs.deleteOlderThan(oldestKept);
            if (deleted > 0) {
                log.info("Deleted {} audit entries older than {} days (AUDIT_RETENTION_DAYS)", deleted, days);
            }
            return deleted;
        } catch (RuntimeException e) {
            // Logged by type only: a message could contain the query. The next run tries again.
            log.error("Deleting old audit entries failed ({})", e.getClass().getSimpleName());
            return 0;
        }
    }
}
