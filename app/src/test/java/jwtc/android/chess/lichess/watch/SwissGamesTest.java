package jwtc.android.chess.lichess.watch;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.junit.Test;

public class SwissGamesTest {
    private WatchGame game(String id, String status, String white, String black) {
        JsonObject json = new JsonObject();
        json.addProperty("id", id);
        json.addProperty("status", status);
        json.addProperty("variant", "standard");
        json.addProperty("moves", "e4 e5");
        JsonObject players = new JsonObject();
        players.add("white", player(white));
        players.add("black", player(black));
        json.add("players", players);
        return WatchGame.swiss(json);
    }

    private JsonObject player(String name) {
        JsonObject user = new JsonObject();
        user.addProperty("id", name.toLowerCase(Locale.ROOT));
        user.addProperty("name", name);
        JsonObject player = new JsonObject();
        player.add("user", user);
        return player;
    }

    private List<String> ids(List<WatchGame> games) {
        return games.stream().map(game -> game.id).collect(Collectors.toList());
    }

    @Test
    public void runningTournamentKeepsCompletedGamesAndPutsOngoingGamesFirst() {
        List<WatchGame> chronological =
                Arrays.asList(
                        game("old", "mate", "Alice", "Bob"),
                        game("live1", "started", "Carol", "Dan"),
                        game("middle", "draw", "Eve", "Frank"),
                        game("live2", "started", "Grace", "Henry"),
                        game("new", "resign", "Ivy", "Jack"));
        assertEquals(
                Arrays.asList("live2", "live1", "new", "middle", "old"),
                ids(SwissGames.select(chronological, null)));
        assertEquals(Arrays.asList("old", "live1", "middle", "live2", "new"), ids(chronological));
    }

    @Test
    public void finishedTournamentShowsAllGamesMostRecentFirst() {
        List<WatchGame> chronological =
                Arrays.asList(
                        game("round1", "mate", "Alice", "Bob"),
                        game("round2", "draw", "Carol", "Dan"),
                        game("round3", "resign", "Eve", "Frank"));
        List<WatchGame> selected = SwissGames.select(chronological, null);
        assertEquals(Arrays.asList("round3", "round2", "round1"), ids(selected));
        assertTrue(selected.stream().allMatch(game -> game.canOpenAnalysis("spectator")));
        assertTrue(selected.stream().noneMatch(game -> game.canEvaluateInWatcher("spectator")));
    }

    @Test
    public void selectedPlayerSeesBothColorsAndOngoingGameBeforeCompletedHistory() {
        List<WatchGame> chronological =
                Arrays.asList(
                        game("old", "mate", "Alice", "Bob"),
                        game("other", "draw", "Carol", "Dan"),
                        game("live", "started", "Eve", "Alice"),
                        game("recent", "resign", "Alice", "Frank"));
        assertEquals(
                Arrays.asList("live", "recent", "old"),
                ids(SwissGames.select(chronological, "ALICE")));
    }

    @Test
    public void playerWithoutAnOngoingGameStillHasCompletedGamesToChooseFrom() {
        List<WatchGame> chronological =
                Arrays.asList(
                        game("old", "mate", "Alice", "Bob"),
                        game("other", "started", "Carol", "Dan"),
                        game("recent", "draw", "Eve", "Alice"));
        assertEquals(
                Arrays.asList("recent", "old"), ids(SwissGames.select(chronological, "alice")));
    }

    @Test
    public void emptyTournamentOrUnmatchedPlayerProducesAnEmptyList() {
        assertTrue(SwissGames.select(Collections.emptyList(), null).isEmpty());
        assertTrue(
                SwissGames.select(
                                Collections.singletonList(game("one", "mate", "Alice", "Bob")),
                                "someone-else")
                        .isEmpty());
    }
}
