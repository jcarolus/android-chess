package jwtc.android.chess.lichess;

/**
 * The time to wait before a failed request to Lichess is repeated; it doubles with each failure.
 */
final class RetryDelay {
    static final long MIN_MS = 5000;

    /** Lichess asks clients that send too many requests to wait a minute. */
    static final long MAX_MS = 60000;

    private long next = MIN_MS;

    /**
     * @param httpStatus the answer of Lichess, or 0 if there was none
     */
    long afterFailure(int httpStatus) {
        if (httpStatus == 429) {
            next = MAX_MS;
        }
        long delay = next;
        next = Math.min(next * 2, MAX_MS);
        return delay;
    }

    void reset() {
        next = MIN_MS;
    }
}
