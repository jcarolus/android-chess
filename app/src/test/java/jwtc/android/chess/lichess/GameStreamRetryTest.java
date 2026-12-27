package jwtc.android.chess.lichess;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class GameStreamRetryTest {
    private final GameStreamRetry retry = new GameStreamRetry();

    @Test
    public void delayStartsShortAndGrowsToTheMaximum() {
        long[] expected = {1000, 2000, 4000, 8000, 10000, 10000};
        for (long delay : expected) {
            assertEquals(delay, retry.delayAfterEnd(0, 0));
        }
    }

    @Test
    public void cleanEndAndServerErrorsAreRetried() {
        assertEquals(1000, retry.delayAfterEnd(200, 0));
        assertEquals(2000, retry.delayAfterEnd(500, 0));
        assertEquals(4000, retry.delayAfterEnd(503, 0));
    }

    @Test
    public void refusalsAreNotRetried() {
        for (int status : new int[] {400, 401, 403, 404, 410}) {
            assertEquals(GameStreamRetry.GIVE_UP, retry.delayAfterEnd(status, 0));
        }
    }

    @Test
    public void temporaryClientErrorsAreRetried() {
        assertEquals(1000, retry.delayAfterEnd(408, 0));
        assertEquals(2000, retry.delayAfterEnd(425, 0));
    }

    @Test
    public void stableConnectionResetsTheDelay() {
        retry.delayAfterEnd(0, 0);
        retry.delayAfterEnd(0, 0);
        retry.connected(5000);
        assertEquals(1000, retry.delayAfterEnd(0, 5000 + GameStreamRetry.STABLE_CONNECTION_MS));
    }

    @Test
    public void connectionThatEndsAtOnceKeepsTheDelayGrowing() {
        assertEquals(1000, retry.delayAfterEnd(0, 0));
        retry.connected(1000);
        assertEquals(2000, retry.delayAfterEnd(200, 1100));
        retry.connected(3100);
        assertEquals(4000, retry.delayAfterEnd(200, 3200));
    }

    @Test
    public void failedAttemptsLongAfterAConnectionKeepTheDelayGrowing() {
        retry.connected(0);
        assertEquals(1000, retry.delayAfterEnd(0, 60000));
        assertEquals(2000, retry.delayAfterEnd(0, 90000));
    }

    @Test
    public void rateLimitWaitsAMinuteAndThenRetriesSlowly() {
        assertEquals(60000, retry.delayAfterEnd(429, 1000));
        assertEquals(60000, retry.remainingRateLimit(1000));
        assertEquals(1, retry.remainingRateLimit(60999));
        assertEquals(0, retry.remainingRateLimit(61000));
        assertEquals(10000, retry.delayAfterEnd(0, 61000));
    }

    @Test
    public void anotherGameResetsTheDelayButNotTheRateLimit() {
        retry.delayAfterEnd(0, 0);
        retry.delayAfterEnd(429, 0);
        retry.startGame();
        assertEquals(50000, retry.remainingRateLimit(10000));
        assertEquals(1000, retry.delayAfterEnd(0, 70000));
    }

    @Test
    public void thereIsNoRateLimitWithoutA429() {
        retry.delayAfterEnd(0, 0);
        assertEquals(0, retry.remainingRateLimit(0));
    }
}
