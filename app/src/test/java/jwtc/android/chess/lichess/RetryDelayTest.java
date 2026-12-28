package jwtc.android.chess.lichess;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class RetryDelayTest {
    private final RetryDelay delay = new RetryDelay();

    @Test
    public void delayDoublesUpToAMinute() {
        long[] expected = {5000, 10000, 20000, 40000, 60000, 60000};
        for (long millis : expected) {
            assertEquals(millis, delay.afterFailure(0));
        }
    }

    @Test
    public void resetStartsWithTheShortestDelayAgain() {
        delay.afterFailure(0);
        delay.afterFailure(500);
        delay.reset();
        assertEquals(5000, delay.afterFailure(0));
        assertEquals(10000, delay.afterFailure(0));
    }

    @Test
    public void rateLimitWaitsAMinuteUntilReset() {
        assertEquals(5000, delay.afterFailure(503));
        assertEquals(60000, delay.afterFailure(429));
        assertEquals(60000, delay.afterFailure(0));
        delay.reset();
        assertEquals(5000, delay.afterFailure(0));
    }
}
