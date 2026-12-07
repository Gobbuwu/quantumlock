package com.quantumlock.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import javax.sql.DataSource;

import com.quantumlock.crypto.CryptoProviders;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

/**
 * The health check asks the database at most once in two seconds, one request at a time (KAN-57), so a flood of
 * public health checks cannot hold every database connection. Plain JUnit with a stand-in database and a clock
 * that moves only when told to.
 */
class HealthCheckReuseTest {

    private final AtomicLong nanos = new AtomicLong(1_000_000_000L);
    private final DataSource dataSource = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);
    private final HealthController health = new HealthController(dataSource, nanos::get);

    @BeforeAll
    static void registerTheCryptoProvider() {
        CryptoProviders.register();
    }

    @Test
    void manyChecksInTwoSecondsTakeOneConnection() throws Exception {
        up();
        String first = health.health().getBody().checkedAt();
        for (int i = 0; i < 500; i++) {
            ResponseEntity<HealthResponse> answer = health.health();
            assertEquals(200, answer.getStatusCode().value());
            assertEquals("UP", answer.getBody().database());
            assertEquals(first, answer.getBody().checkedAt(), "the time shown is the time of the look that was used");
        }
        verify(dataSource, times(1)).getConnection();

        advance(HealthController.REUSE.minusNanos(1));
        health.health();
        verify(dataSource, times(1)).getConnection();
        advance(Duration.ofNanos(1));
        health.health();
        verify(dataSource, times(2)).getConnection();
    }

    @Test
    void aDatabaseThatIsDownIsReportedAndNoticedAgainAfterTwoSeconds() throws Exception {
        when(dataSource.getConnection()).thenThrow(new SQLException("connection refused to db.internal as admin"));
        ResponseEntity<HealthResponse> down = health.health();
        assertEquals(503, down.getStatusCode().value());
        assertEquals("DOWN", down.getBody().database());
        assertEquals("DEGRADED", down.getBody().status());

        // Back up at once, but the answer is reused for two seconds.
        org.mockito.Mockito.reset(dataSource);
        up();
        assertEquals("DOWN", health.health().getBody().database());
        advance(HealthController.REUSE);
        assertEquals("UP", health.health().getBody().database());
        assertEquals(200, health.health().getStatusCode().value());
    }

    @Test
    void whileOneRequestAsksTheDatabaseTheOthersGetTheLastAnswerWithoutWaiting() throws Exception {
        up();
        String first = health.health().getBody().checkedAt();
        advance(HealthController.REUSE);

        // The database has become slow: the next look hangs until released.
        CountDownLatch looking = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        org.mockito.Mockito.reset(dataSource);
        when(dataSource.getConnection()).thenAnswer(call -> {
            looking.countDown();
            release.await();
            return connection;
        });
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ResponseEntity<HealthResponse>> slow = pool.submit(health::health);
            assertTrue(looking.await(10, TimeUnit.SECONDS));

            for (int i = 0; i < 100; i++) {
                assertEquals(first, health.health().getBody().checkedAt(), "the last answer, at once");
            }
            verify(dataSource, times(1)).getConnection();

            release.countDown();
            assertNotEquals(first, slow.get(10, TimeUnit.SECONDS).getBody().checkedAt());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private void up() throws SQLException {
        when(connection.isValid(anyInt())).thenReturn(true);
        when(dataSource.getConnection()).thenReturn(connection);
    }

    private void advance(Duration duration) {
        nanos.addAndGet(duration.toNanos());
    }
}
