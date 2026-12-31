package jwtc.android.chess.lichess.watch;

/** Keeps a viewer on the live edge unless they deliberately stepped back. */
public final class WatchNavigation {
    private WatchNavigation() {}

    public static int afterUpdate(int viewedPly, int oldLastPly, int newLastPly) {
        return viewedPly >= oldLastPly ? newLastPly : Math.min(viewedPly, newLastPly);
    }
}
