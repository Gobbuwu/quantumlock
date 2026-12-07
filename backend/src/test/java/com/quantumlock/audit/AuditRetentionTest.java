package com.quantumlock.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * How long audit entries are kept (KAN-57): nothing is deleted unless AUDIT_RETENTION_DAYS is set, then only
 * entries older than that, and the setting cannot be below 30 days.
 */
@SpringBootTest
@ActiveProfiles("test")
class AuditRetentionTest {

    @Autowired
    private AuditLogRepository auditLogs;

    @Autowired
    private AuditRetention configured;

    @Autowired
    private JdbcTemplate jdbc;

    private final Instant now = Instant.now();
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    @Test
    void byDefaultNothingIsEverDeleted() {
        UUID team = newTeam();
        entry(team, now.minus(Duration.ofDays(4000)));

        assertEquals(0, configured.deleteExpired());
        assertEquals(0, new AuditRetention(auditLogs, 0, clock).deleteExpired());
        assertEquals(1, entries(team));

        AuditLogRepository untouched = mock(AuditLogRepository.class);
        new AuditRetention(untouched, 0, clock).deleteExpired();
        verify(untouched, never()).deleteOlderThan(any());
    }

    @Test
    void onlyEntriesOlderThanTheSettingAreDeleted() {
        UUID team = newTeam();
        entry(team, now.minus(Duration.ofDays(31)));
        entry(team, now.minus(Duration.ofDays(30)).minusSeconds(1));
        entry(team, now.minus(Duration.ofDays(30)).plusSeconds(1));
        entry(team, now.minus(Duration.ofDays(1)));
        entry(team, now);
        int others = jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE account_id <> ?", Integer.class, team);

        assertEquals(2, new AuditRetention(auditLogs, 30, clock).deleteExpired());

        assertEquals(3, entries(team));
        assertEquals(others,
                jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE account_id <> ?", Integer.class, team),
                "entries made by other tests just now are untouched");
        assertEquals(0, new AuditRetention(auditLogs, 30, clock).deleteExpired(), "a second run finds nothing");
        assertEquals(0, new AuditRetention(auditLogs, 3650, clock).deleteExpired());
    }

    @Test
    void aFailedRunIsNotFatal() {
        AuditLogRepository broken = mock(AuditLogRepository.class);
        when(broken.deleteOlderThan(any())).thenThrow(new QueryTimeoutException("DELETE FROM audit_logs ..."));
        assertEquals(0, new AuditRetention(broken, 30, clock).deleteExpired());
    }

    @ParameterizedTest(name = "refuses {0}")
    @ValueSource(ints = {-1, 1, 7, 29, 3651, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void theSettingRefusesAValueThatWouldDeleteTooSoonOrMakesNoSense(int days) {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> new AuditRetention(auditLogs, days, clock));
        assertEquals("AUDIT_RETENTION_DAYS must be 0 (keep for ever) or 30 to 3650 days.", e.getMessage());
    }

    private UUID newTeam() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, team_name, contact_email) VALUES (?, ?, ?)",
                id, "Audit Retention Test Team", "audit-retention-test@example.com");
        return id;
    }

    private void entry(UUID team, Instant createdAt) {
        jdbc.update("INSERT INTO audit_logs (account_id, action, status, created_at) VALUES (?, 'generate', 'success', ?)",
                team, Timestamp.from(createdAt));
    }

    private int entries(UUID team) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE account_id = ?", Integer.class, team);
    }
}
