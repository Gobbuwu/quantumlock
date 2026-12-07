package com.quantumlock.health;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import javax.sql.DataSource;

import com.quantumlock.crypto.CryptoProviders;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Simple readiness check: is the API running, can it reach PostgreSQL,
 * and is the Bouncy Castle crypto provider loaded? Public on purpose (no login),
 * so it answers only UP or DOWN.
 *
 * <p>The database is asked at most once in two seconds, by one request at a time (KAN-57). The check is public and
 * not rate limited, and each look takes a database connection: without this, a flood of health checks could hold
 * every connection of the pool and starve the real requests. Requests in between get the last answer.
 */
@RestController
@RequestMapping("/api/v1/health")
@Tag(name = "Health", description = "Checks that the API, database and crypto provider are ready")
public class HealthController {

    /** How long one look at the database is reused. */
    static final Duration REUSE = Duration.ofSeconds(2);

    /** One look at the database: the answer, and when it was taken (for reuse, and as shown to the caller). */
    private record DatabaseCheck(boolean up, long atNanos, Instant at) {
    }

    private final DataSource dataSource;
    private final LongSupplier nanoTime;
    private final ReentrantLock checking = new ReentrantLock();
    private volatile DatabaseCheck last;

    @Autowired
    public HealthController(DataSource dataSource) {
        this(dataSource, System::nanoTime);
    }

    /** For tests, with a clock that moves only when told to. */
    HealthController(DataSource dataSource, LongSupplier nanoTime) {
        this.dataSource = dataSource;
        this.nanoTime = nanoTime;
    }

    @GetMapping
    @Operation(summary = "Report whether the API, database and crypto provider are ready")
    @SecurityRequirements // none: public, so Swagger UI shows no lock (KAN-41)
    public ResponseEntity<HealthResponse> health() {
        DatabaseCheck database = databaseCheck();
        boolean databaseUp = database.up();
        boolean cryptoUp = CryptoProviders.isRegistered();
        boolean ready = databaseUp && cryptoUp;

        HealthResponse body = new HealthResponse(
                ready ? "UP" : "DEGRADED",
                databaseUp ? "UP" : "DOWN",
                cryptoUp ? "UP" : "DOWN",
                database.at().toString());

        return ResponseEntity.status(ready ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    /**
     * The last look at the database if it is fresh enough, otherwise a new one. While one request is looking, the
     * others take the last answer and do not wait, so a slow database holds one connection and one thread for this,
     * not one per caller. Only before the very first answer is there nothing to give, and they wait for it.
     */
    private DatabaseCheck databaseCheck() {
        DatabaseCheck current = last;
        if (isFresh(current)) {
            return current;
        }
        if (current == null) {
            checking.lock();
        } else if (!checking.tryLock()) {
            return current;
        }
        try {
            current = last;
            if (!isFresh(current)) {
                boolean up = isDatabaseUp();
                current = new DatabaseCheck(up, nanoTime.getAsLong(), Instant.now());
                last = current;
            }
            return current;
        } finally {
            checking.unlock();
        }
    }

    private boolean isFresh(DatabaseCheck check) {
        return check != null && nanoTime.getAsLong() - check.atNanos() < REUSE.toNanos();
    }

    private boolean isDatabaseUp() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.isValid(2);
        } catch (SQLException e) {
            // Deliberately not returned to the caller: driver messages can contain host names and user names.
            return false;
        }
    }
}
