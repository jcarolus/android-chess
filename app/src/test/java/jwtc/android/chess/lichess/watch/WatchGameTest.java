package jwtc.android.chess.lichess.watch;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jwtc.android.chess.lichess.watch.WatchAccess.Source;
import org.junit.Test;

public class WatchGameTest {
    private WatchGame swiss(String status) {
        JsonObject json =
                JsonParser.parseString(
                                "{\"id\":\"abcdefgh\",\"status\":\""
                                        + status
                                        + "\",\"variant\":\"standard\",\"moves\":\"e4 e5\",\"players\":{"
                                        + "\"white\":{\"user\":{\"id\":\"alice\",\"name\":\"Alice\"}},"
                                        + "\"black\":{\"user\":{\"id\":\"bob\",\"name\":\"Bob\"}}}}")
                        .getAsJsonObject();
        return WatchGame.swiss(json);
    }

    private WatchGame broadcast(String white, String black, String result) {
        return WatchGame.broadcast(
                "[White \""
                        + white
                        + "\"]\n[Black \""
                        + black
                        + "\"]\n[Result \""
                        + result
                        + "\"]\n\n1. e4 e5 "
                        + result);
    }

    @Test
    public void swissNeverOffersWatcherEngineRegardlessOfStatusOrAccount() {
        for (String status :
                new String[] {"created", "started", "mate", "draw", "", "unrecognized"}) {
            WatchGame game = swiss(status);
            for (String account : new String[] {"alice", "bob", "spectator", null}) {
                assertFalse(game.engineAllowed(account));
            }
            assertEquals(Source.SWISS, game.access.source);
        }
    }

    @Test
    public void swissOwnershipStillRoutesEitherPlayerToTheirPlayingScreen() {
        WatchGame game = swiss("started");
        assertTrue(game.isOwnGame("ALICE"));
        assertTrue(game.isOwnGame("Bob"));
        assertFalse(game.isOwnGame("spectator"));
    }

    @Test
    public void swissSavingRequiresAFinishedServerStatus() {
        for (String status : new String[] {"created", "started", "", "unrecognized"}) {
            assertFalse(swiss(status).saveAllowed());
        }
        for (String status : new String[] {"mate", "resign", "draw"}) {
            WatchGame game = swiss(status);
            assertTrue(game.saveAllowed());
            assertTrue(game.access.canAnalyze());
        }
    }

    @Test
    public void broadcastEngineChecksOwnershipAndAccountButSavingChecksCompletion() {
        WatchGame game = broadcast("GM Alice", "Bob", "*");
        assertFalse(game.engineAllowed("alice"));
        assertFalse(game.engineAllowed("BOB"));
        assertFalse(game.engineAllowed(null));
        assertFalse(game.engineAllowed(""));
        assertTrue(game.engineAllowed("spectator"));
        assertFalse(game.saveAllowed());
        assertFalse(WatchGame.broadcast("[Black \"Bob\"]\n\n1. e4 *").engineAllowed("spectator"));
    }

    @Test
    public void completedBroadcastCanBeSavedForEveryResult() {
        for (String result : new String[] {"1-0", "0-1", "1/2-1/2"}) {
            assertTrue(broadcast("Alice", "Bob", result).saveAllowed());
        }
        assertFalse(
                WatchGame.broadcast("[White \"Alice\"]\n[Black \"Bob\"]\n\n1. e4 e5")
                        .saveAllowed());
    }

    @Test
    public void broadcastUsesChapterIdAndRecordedClocks() {
        WatchGame game =
                WatchGame.broadcast(
                        "[Event \"Test\"]\n"
                                + "[Site \"https://lichess.org/broadcast/event/round/round123/game1234\"]\n"
                                + "[White \"Alice\"]\n[Black \"Bob\"]\n[Result \"*\"]\n\n"
                                + "1. e4 { [%clk 0:05:00] } e5 { [%clk 0:04:59] } 2. Nf3 { [%clk 0:04:58] } *\n");
        assertEquals("game1234", game.id);
        assertEquals(Long.valueOf(298000), game.clock(true));
        assertEquals(Long.valueOf(299000), game.clock(false));
        assertEquals(Source.BROADCAST, game.access.source);
    }

    @Test
    public void swissPreservesReceivedPgnAndKeepsPlayerIdsInTheModel() {
        JsonObject json =
                JsonParser.parseString(
                                "{\"id\":\"abcdefgh\",\"status\":\"started\","
                                        + "\"players\":{\"white\":{\"user\":{\"id\":\"alice\"}},\"black\":{\"user\":{\"id\":\"bob\"}}}}")
                        .getAsJsonObject();
        json.addProperty(
                "pgn", "[White \"Alice\"]\n[Black \"Bob\"]\n[Result \"*\"]\r\n\r\n1. e4 *");
        WatchGame game = WatchGame.swiss(json);
        assertEquals("e4", game.document.mainLine.get(0).san);
        assertEquals("alice", game.whiteIdentity);
        assertEquals("bob", game.blackIdentity);
        assertEquals("abcdefgh", game.id);
        assertFalse(game.access.canAnalyze());
        assertFalse(game.document.tags.containsKey("LichessWhiteId"));
    }
}
