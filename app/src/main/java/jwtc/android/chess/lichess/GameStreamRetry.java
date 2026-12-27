package jwtc.android.chess.lichess;

/**
 * Decides whether and when the stream of an unfinished Game is opened again after it has ended.
 * Times are in milliseconds, on any clock that never goes back.
 */
final class GameStreamRetry {
    /** Lichess refuses the Game, and asking again will not change that. */
    static final long GIVE_UP = -1;

    /** Short, because the user's Clock keeps running on Lichess. */
    static final long MIN_DELAY_MS = 1000;

    static final long MAX_DELAY_MS = 10000;

    /** Lichess asks clients that send too many requests to wait a minute. */
    static final long RATE_LIMIT_DELAY_MS = 60000;

    /**
     * A connection that ends sooner does not reset the delay, so that a stream that opens and ends
     * over and over is not requested every second.
     */
    static final long STABLE_CONNECTION_MS = 3000;

    private long nextDelay = MIN_DELAY_MS;
    private boolean connected;
    private long connectedAt;
    private boolean rateLimited;
    private long rateLimitedUntil;

    /** Another Game starts with a short delay, but a rate limit covers every Game. */
    void startGame() {
        nextDelay = MIN_DELAY_MS;
        connected = false;
    }

    void connected(long now) {
        connected = true;
        connectedAt = now;
    }

    /**
     * Returns the time to wait before the next attempt, or {@link #GIVE_UP}.
     *
     * @param httpStatus the answer of Lichess, or 0 if there was none
     */
    long delayAfterEnd(int httpStatus, long now) {
        if (isRefusal(httpStatus)) {
            return GIVE_UP;
        }
        if (connected && now - connectedAt >= STABLE_CONNECTION_MS) {
            nextDelay = MIN_DELAY_MS;
        }
        connected = false;
        if (httpStatus == 429) {
            rateLimited = true;
            rateLimitedUntil = now + RATE_LIMIT_DELAY_MS;
            nextDelay = MAX_DELAY_MS;
            return RATE_LIMIT_DELAY_MS;
        }
        long delay = nextDelay;
        nextDelay = Math.min(nextDelay * 2, MAX_DELAY_MS);
        return delay;
    }

    /** The part of a rate limit that still has to pass before any attempt, or 0. */
    long remainingRateLimit(long now) {
        if (rateLimited && now >= rateLimitedUntil) {
            rateLimited = false;
        }
        return rateLimited ? rateLimitedUntil - now : 0;
    }

    private static boolean isRefusal(int httpStatus) {
        return httpStatus >= 400
                && httpStatus < 500
                && httpStatus != 408 // Request Timeout
                && httpStatus != 425 // Too Early
                && httpStatus != 429; // Too Many Requests
    }
}
