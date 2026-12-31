package jwtc.android.chess.lichess.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Interprets broadcast search results, whose round is not necessarily the current one. */
public final class BroadcastSearch {
    public enum Status {
        UNKNOWN,
        UPCOMING,
        ONGOING,
        FINISHED
    }

    private BroadcastSearch() {}

    /** The first and last round start in epoch millis, or null when the event has no dates. */
    public static long[] dates(JsonObject tour) {
        JsonElement dates = tour == null ? null : tour.get("dates");
        if (dates == null || !dates.isJsonArray() || dates.getAsJsonArray().size() == 0) {
            return null;
        }
        JsonArray array = dates.getAsJsonArray();
        return new long[] {array.get(0).getAsLong(), array.get(array.size() - 1).getAsLong()};
    }

    /**
     * Whether the event is under way, which does not imply that a game is live now. The last date
     * is when the last round starts, so the event lasts until that round is finished, or a day
     * later when Lichess never marks it as finished.
     */
    public static Status status(JsonObject event, long now) {
        long[] dates = dates(event.getAsJsonObject("tour"));
        if (dates == null) {
            return Status.UNKNOWN;
        }
        if (now < dates[0]) {
            return Status.UPCOMING;
        }
        boolean roundFinished =
                "true".equals(WatchGame.string(event.getAsJsonObject("round"), "finished"));
        boolean finished =
                now >= dates[1] && roundFinished || now >= dates[1] + TimeUnit.DAYS.toMillis(1);
        return finished ? Status.FINISHED : Status.ONGOING;
    }

    /** Games of a player matching the query first, otherwise keeping the received order. */
    public static List<WatchGame> matchesFirst(List<WatchGame> games, String query) {
        List<WatchGame> sorted = new ArrayList<>(games);
        List<String> terms = words(query);
        if (!terms.isEmpty()) {
            sorted.sort((one, two) -> Boolean.compare(matches(two, terms), matches(one, terms)));
        }
        return sorted;
    }

    private static boolean matches(WatchGame game, List<String> terms) {
        return matches(game.document.tags.get("White"), terms)
                || matches(game.document.tags.get("Black"), terms);
    }

    /** Every term starts a word of the name, in any order, as names are "Surname, First name". */
    private static boolean matches(String name, List<String> terms) {
        List<String> words = words(name);
        return terms.stream().allMatch(term -> words.stream().anyMatch(w -> w.startsWith(term)));
    }

    private static List<String> words(String text) {
        if (text == null) {
            return Collections.emptyList();
        }
        String plain =
                Normalizer.normalize(text, Normalizer.Form.NFD)
                        .replaceAll("\\p{M}+", "")
                        .toLowerCase(Locale.ROOT)
                        .replaceAll("[^\\p{L}\\p{N}]+", " ")
                        .trim();
        return plain.isEmpty() ? Collections.emptyList() : Arrays.asList(plain.split(" "));
    }
}
