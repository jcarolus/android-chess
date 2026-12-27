package jwtc.android.chess.lichess.watch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import jwtc.chess.Pgn;
import jwtc.chess.PgnDocument;

/** A spectator snapshot with account IDs for Swiss games and source names for broadcasts. */
public final class WatchGame {
    public final String id;
    public final String pgn;
    public final PgnDocument document;
    public final String whiteIdentity;
    public final String blackIdentity;
    public final WatchAccess access;

    private WatchGame(String id, String pgn, String whiteIdentity, String blackIdentity) {
        this.id = id;
        this.pgn = pgn;
        this.document = Pgn.parse(pgn);
        this.whiteIdentity = whiteIdentity;
        this.blackIdentity = blackIdentity;
        this.access = WatchAccess.fromTags(document.tags);
    }

    public static WatchGame broadcast(String pgn) {
        PgnDocument doc = Pgn.parse(pgn);
        String url = doc.tags.getOrDefault("GameURL", doc.tags.getOrDefault("Site", ""));
        String id = url.substring(url.lastIndexOf('/') + 1);
        if (id.isEmpty()) {
            id =
                    doc.tags.getOrDefault("Board", "")
                            + ":"
                            + doc.tags.get("White")
                            + ":"
                            + doc.tags.get("Black");
        }
        boolean ongoing = doc.result == null || "*".equals(doc.result);
        pgn =
                markSource(
                        pgn,
                        new WatchAccess(
                                WatchAccess.Source.BROADCAST,
                                ongoing
                                        ? WatchAccess.Completion.ONGOING
                                        : WatchAccess.Completion.FINISHED));
        return new WatchGame(
                id,
                pgn,
                doc.tags.getOrDefault("LichessWhiteId", doc.tags.get("White")),
                doc.tags.getOrDefault("LichessBlackId", doc.tags.get("Black")));
    }

    public static WatchGame swiss(JsonObject json) {
        JsonObject players = json.getAsJsonObject("players");
        String white = playerId(players, "white");
        String black = playerId(players, "black");
        String id = string(json, "id");
        String status = string(json, "status");
        boolean ongoing = !isFinishedStatus(status);
        String pgn = string(json, "pgn");
        if (pgn.isEmpty()) {
            Map<String, String> tags = new LinkedHashMap<>();
            tags.put("White", playerName(players, "white"));
            tags.put("Black", playerName(players, "black"));
            tags.put("Site", "https://lichess.org/" + id);
            tags.put("Result", ongoing ? "*" : result(json));
            String variant = string(json, "variant");
            if ("chess960".equals(variant)) {
                tags.put("Variant", "Chess960");
            } else if (!variant.isEmpty() && !"standard".equals(variant)) {
                tags.put("Variant", variant);
            }
            String fen = string(json, "initialFen");
            if (!fen.isEmpty() && !"startpos".equals(fen)) {
                tags.put("SetUp", "1");
                tags.put("FEN", fen);
            }
            pgn = Pgn.writeTags(tags) + "\n" + string(json, "moves") + " " + tags.get("Result");
        }
        pgn =
                markSource(
                        pgn,
                        new WatchAccess(
                                WatchAccess.Source.SWISS,
                                ongoing
                                        ? WatchAccess.Completion.ONGOING
                                        : WatchAccess.Completion.FINISHED));
        return new WatchGame(id, pgn, white, black);
    }

    private static String markSource(String pgn, WatchAccess access) {
        Map<String, String> metadata = new LinkedHashMap<>();
        access.writeTo(metadata);
        for (Map.Entry<String, String> tag : metadata.entrySet()) {
            pgn = Pgn.withTag(pgn, tag.getKey(), tag.getValue());
        }
        return pgn;
    }

    public boolean isOngoing() {
        return access.completion != WatchAccess.Completion.FINISHED;
    }

    private static boolean isFinishedStatus(String status) {
        return java.util.Arrays.asList(
                        "aborted",
                        "mate",
                        "resign",
                        "stalemate",
                        "timeout",
                        "draw",
                        "outoftime",
                        "cheat",
                        "noStart",
                        "unknownFinish",
                        "variantEnd",
                        "insufficientMaterialClaim")
                .contains(status);
    }

    private static String result(JsonObject json) {
        String winner = string(json, "winner");
        return "white".equals(winner) ? "1-0" : "black".equals(winner) ? "0-1" : "1/2-1/2";
    }

    public boolean supported() {
        String variant = document.tags.getOrDefault("Variant", "Standard");
        return "standard".equalsIgnoreCase(variant)
                || "from position".equalsIgnoreCase(variant)
                || jwtc.chess.Variant.fromPgnTag(variant) == jwtc.chess.Variant.CHESS_960;
    }

    public boolean isOwnGame(String account) {
        return matches(account, whiteIdentity) || matches(account, blackIdentity);
    }

    public boolean canEvaluateInWatcher(String account) {
        return access.canEvaluateInWatcher() && ownershipAllowsAnalysis(account);
    }

    public boolean canOpenAnalysis(String account) {
        return access.canAnalyze() && ownershipAllowsAnalysis(account);
    }

    public boolean saveAllowed() {
        return access.canPersist();
    }

    private boolean ownershipAllowsAnalysis(String account) {
        if (account == null || account.isEmpty()) {
            return false;
        }
        if (isOngoing()
                && (whiteIdentity == null
                        || whiteIdentity.isEmpty()
                        || blackIdentity == null
                        || blackIdentity.isEmpty())) {
            return false;
        }
        return !isOngoing() || !isOwnGame(account);
    }

    private static boolean matches(String account, String player) {
        if (account == null || player == null) {
            return false;
        }
        // Broadcast names sometimes have a title prefix; online IDs never do.
        return account.equalsIgnoreCase(player)
                || player.matches(
                        "(?i)(GM|IM|FM|CM|WGM|WIM|WFM|WCM|LM) "
                                + java.util.regex.Pattern.quote(account));
    }

    public String player(String color) {
        String prefix = "white".equals(color) ? "White" : "Black";
        String name = document.tags.getOrDefault(prefix, "?");
        String title = document.tags.getOrDefault(prefix + "Title", "");
        String elo = document.tags.getOrDefault(prefix + "Elo", "");
        return (title.isEmpty() ? "" : title + " ")
                + name
                + (elo.isEmpty() || "?".equals(elo) ? "" : " (" + elo + ")");
    }

    public Long clock(boolean white) {
        Long clock = null;
        boolean whiteMove = !document.tags.getOrDefault("FEN", " w ").contains(" b ");
        for (PgnDocument.Move move : document.mainLine) {
            if (whiteMove == white && move.getClockMillis() != null) {
                clock = move.getClockMillis();
            }
            whiteMove = !whiteMove;
        }
        return clock;
    }

    private static String playerId(JsonObject players, String color) {
        if (players == null || !players.has(color)) {
            return "";
        }
        JsonObject user = players.getAsJsonObject(color).getAsJsonObject("user");
        return user == null ? "" : string(user, "id");
    }

    private static String playerName(JsonObject players, String color) {
        if (players == null || !players.has(color)) {
            return "?";
        }
        JsonObject player = players.getAsJsonObject(color);
        JsonObject user = player.getAsJsonObject("user");
        return user == null ? string(player, "name") : string(user, "name");
    }

    public static String string(JsonObject json, String key) {
        JsonElement element = json == null ? null : json.get(key);
        return element == null || !element.isJsonPrimitive() ? "" : element.getAsString();
    }
}
