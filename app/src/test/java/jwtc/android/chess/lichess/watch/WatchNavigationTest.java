package jwtc.android.chess.lichess.watch;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class WatchNavigationTest {
    @Test
    public void liveViewerFollowsNewMoves() {
        assertEquals(14, WatchNavigation.afterUpdate(12, 12, 14));
        assertEquals(1, WatchNavigation.afterUpdate(0, 0, 1));
    }

    @Test
    public void reviewingViewerStaysOnTheirPosition() {
        assertEquals(6, WatchNavigation.afterUpdate(6, 12, 14));
        assertEquals(0, WatchNavigation.afterUpdate(0, 12, 14));
    }

    @Test
    public void correctedShorterGameClampsReviewPosition() {
        assertEquals(4, WatchNavigation.afterUpdate(6, 12, 4));
        assertEquals(4, WatchNavigation.afterUpdate(12, 12, 4));
    }
}
