package jwtc.android.chess.lichess.watch;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.Test;

public class BroadcastSearchTest {
    private static final long HOUR = TimeUnit.HOURS.toMillis(1);
    private static final long START = 1_798_300_000_000L;
    private static final long LAST_ROUND = START + 48 * HOUR;

    private JsonObject event(String dates, String round) {
        return JsonParser.parseString("{\"tour\":{\"name\":\"Event\"" + dates + "}" + round + "}")
                .getAsJsonObject();
    }

    private JsonObject twoDays(String round) {
        return event(",\"dates\":[" + START + "," + LAST_ROUND + "]", round);
    }

    private WatchGame game(String white, String black) {
        return WatchGame.broadcast(
                "[White \"" + white + "\"]\n[Black \"" + black + "\"]\n[Result \"*\"]\n\n1. e4 *");
    }

    private List<String> whites(List<WatchGame> games) {
        return games.stream()
                .map(game -> game.document.tags.get("White"))
                .collect(Collectors.toList());
    }

    @Test
    public void eventIsUpcomingUntilItsFirstRoundStarts() {
        JsonObject event = twoDays(",\"round\":{\"name\":\"Round 1\"}");
        assertEquals(BroadcastSearch.Status.UPCOMING, BroadcastSearch.status(event, START - 1));
        assertEquals(BroadcastSearch.Status.ONGOING, BroadcastSearch.status(event, START));
    }

    @Test
    public void finishedRoundBeforeTheLastDateDoesNotFinishTheEvent() {
        JsonObject event = twoDays(",\"round\":{\"finished\":true}");
        assertEquals(
                BroadcastSearch.Status.ONGOING, BroadcastSearch.status(event, LAST_ROUND - HOUR));
        assertEquals(
                BroadcastSearch.Status.FINISHED, BroadcastSearch.status(event, LAST_ROUND + HOUR));
    }

    @Test
    public void lastRoundKeepsTheEventOngoingForAtMostADay() {
        JsonObject event = twoDays(",\"round\":{\"name\":\"Round 9\"}");
        assertEquals(
                BroadcastSearch.Status.ONGOING, BroadcastSearch.status(event, LAST_ROUND + HOUR));
        assertEquals(
                BroadcastSearch.Status.FINISHED,
                BroadcastSearch.status(event, LAST_ROUND + 24 * HOUR));
    }

    @Test
    public void singleDateIsBothStartAndEnd() {
        JsonObject event = event(",\"dates\":[" + START + "]", "");
        assertArrayEquals(
                new long[] {START, START}, BroadcastSearch.dates(event.getAsJsonObject("tour")));
        assertEquals(BroadcastSearch.Status.ONGOING, BroadcastSearch.status(event, START + HOUR));
    }

    @Test
    public void eventWithoutDatesHasNoStatus() {
        assertEquals(BroadcastSearch.Status.UNKNOWN, BroadcastSearch.status(event("", ""), START));
        assertEquals(
                BroadcastSearch.Status.UNKNOWN,
                BroadcastSearch.status(event(",\"dates\":[]", ""), START));
    }

    @Test
    public void matchingPlayersOfEitherColorComeFirstInReceivedOrder() {
        List<WatchGame> games =
                Arrays.asList(
                        game("So, Wesley", "Caruana, Fabiano"),
                        game("Aronian, Levon", "Giri, Anish"),
                        game("Keymer, Vincent", "Firouzja, Alireza"),
                        game("Giri, Anish", "Nakamura, Hikaru"));
        assertEquals(
                Arrays.asList("Aronian, Levon", "Giri, Anish", "So, Wesley", "Keymer, Vincent"),
                whites(BroadcastSearch.matchesFirst(games, " GIRI ")));
    }

    @Test
    public void namesMatchInAnyOrderAndWithoutAccents() {
        List<WatchGame> games =
                Arrays.asList(
                        game("Carlsen, Henrik", "Magnusson, Jon"),
                        game("Šarić, Ivan", "Van Foreest, Jorden"),
                        game("Carlsen, Magnus", "Duda, Jan-Krzysztof"));
        assertEquals(
                "Carlsen, Magnus",
                whites(BroadcastSearch.matchesFirst(games, "Magnus Carlsen")).get(0));
        assertEquals("Šarić, Ivan", whites(BroadcastSearch.matchesFirst(games, "saric")).get(0));
        assertEquals(
                "Šarić, Ivan", whites(BroadcastSearch.matchesFirst(games, "van foreest")).get(0));
    }

    @Test
    public void eventNameOrNoQueryKeepsTheReceivedOrder() {
        List<WatchGame> games = Arrays.asList(game("One", "Two"), game("Three", "Four"));
        for (String query : new String[] {"London Chess Classic", "", " - ", null}) {
            assertEquals(
                    Arrays.asList("One", "Three"),
                    whites(BroadcastSearch.matchesFirst(games, query)));
        }
    }
}
