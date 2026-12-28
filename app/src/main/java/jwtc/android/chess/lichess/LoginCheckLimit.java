package jwtc.android.chess.lichess;

/**
 * Keeps requests that Lichess refuses again and again from checking the login each time. Times are
 * in milliseconds, on any clock that never goes back.
 */
final class LoginCheckLimit {
    static final long INTERVAL_MS = 60000;

    private boolean checked;
    private long checkedAt;

    /** Returns whether the login may be checked now, and if so counts it as checked. */
    boolean tryStart(long now) {
        if (checked && now - checkedAt < INTERVAL_MS) {
            return false;
        }
        checked = true;
        checkedAt = now;
        return true;
    }

    void reset() {
        checked = false;
    }
}
