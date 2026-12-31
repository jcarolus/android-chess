package jwtc.android.chess.play;

import android.content.SharedPreferences;

/**
 * The stored Clock of the Game in Play. It continues when Play resumes, so whoever makes another
 * Game the current one decides here what happens to it.
 */
public final class ClockPrefs {
    private ClockPrefs() {}

    /** For a Game that is opened: it has no Clock until the user sets one. */
    public static void clear(SharedPreferences.Editor editor) {
        store(editor, 0, 0);
    }

    /** For a Game that starts now: both sides get the time the user last chose, if any. */
    public static void restart(SharedPreferences prefs, SharedPreferences.Editor editor) {
        store(editor, prefs.getLong("clockInitialMillies", 0), System.currentTimeMillis());
    }

    private static void store(SharedPreferences.Editor editor, long remaining, long startTime) {
        editor.putLong("clockWhiteMillies", remaining);
        editor.putLong("clockBlackMillies", remaining);
        editor.putLong("clockStartTime", startTime);
    }
}
