package jwtc.android.chess.hotspotboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GameMessageTest {
    private static GameMessage message(String white, String black, Boolean hostIsWhite) {
        return new GameMessage(
                GameMessage.TYPE_MOVE, "", white, black, 0, "", null, hostIsWhite, null);
    }

    @Test
    public void playersWithTheSameNameGetOppositeColors() {
        GameMessage hostWhite = message("Jan", "Jan", true);
        assertTrue(hostWhite.isPlayingAsWhite(true, "Jan"));
        assertFalse(hostWhite.isPlayingAsWhite(false, "Jan"));

        GameMessage hostBlack = message("Jan", "Jan", false);
        assertFalse(hostBlack.isPlayingAsWhite(true, "Jan"));
        assertTrue(hostBlack.isPlayingAsWhite(false, "Jan"));
    }

    @Test
    public void theHostColorDecidesWhenTheNamesAreUnknownOrOutdated() {
        assertTrue(message("", "Host", false).isPlayingAsWhite(false, "Bob"));
        assertTrue(message("Anna", "Host", false).isPlayingAsWhite(false, "Bob"));
        assertFalse(message("Host", "", true).isPlayingAsWhite(false, "Bob"));
    }

    @Test
    public void namesDecideForAppsThatDoNotSendTheHostColor() {
        assertTrue(message("Bob", "Host", null).isPlayingAsWhite(false, "Bob"));
        assertFalse(message("Bob", "Host", null).isPlayingAsWhite(true, "Host"));
        assertFalse(message("Host", "", null).isPlayingAsWhite(false, "Bob"));
        assertTrue(message("", "Host", null).isPlayingAsWhite(false, "Bob"));
    }

    @Test
    public void newMessagesCarryTheCurrentVersion() {
        assertEquals(1, message("Host", "Bob", true).version);
    }
}
