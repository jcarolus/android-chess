package jwtc.android.chess.hotspotboard;

import java.util.EnumSet;
import jwtc.android.chess.services.GameApi;
import jwtc.chess.Pos;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class HotspotVariantInstrumentation {
    private HotspotVariantInstrumentation() {}

    public static void verify() throws Exception {
        JSONObject hello = new JSONObject(GameMessage.supportedVariantsMessage());
        check(!hello.has("FEN"), "A legacy receiver could load a capability message as a position");
        JSONArray supported = hello.getJSONArray("supportedVariants");
        supported.put("FUTURE_VARIANT");
        check(
                GameMessage.supportedVariantsFromJson(supported)
                        .equals(EnumSet.allOf(Variant.class)),
                "Capabilities lost a supported variant");

        GameApi host = new GameApi();
        HotspotBoardApi guest = new HotspotBoardApi();
        guest.setMyName("Guest");

        // Apps without the PGN replay single moves, except in Standard Games.
        repeatPosition(host, guest, Variant.KING_OF_THE_HILL, false);
        check(guest.getState() == BoardConstants.DRAW_REPEAT, "Guest lost repetition history");
        check(
                guest.exportFullPGN().contains("[Variant \"King of the Hill\"]"),
                "Guest lost the Variant tag");
        for (Variant variant :
                new Variant[] {Variant.STANDARD, Variant.KING_OF_THE_HILL, Variant.CHESS_960}) {
            repeatPosition(host, guest, variant, true);
            check(
                    guest.getState() == BoardConstants.DRAW_REPEAT,
                    "Guest lost repetition history in " + variant);
            check(
                    guest.exportFullPGN().equals(host.exportFullPGN()),
                    "Guest has another Game in " + variant);
        }

        // A guest that joins or returns later gets the history with one message.
        HotspotBoardApi late = new HotspotBoardApi();
        sync(host, late, host.getMyMove(), true);
        check(late.getState() == BoardConstants.DRAW_REPEAT, "Late guest lost the history");

        // A PGN that does not lead to the position is ignored.
        host.newGame(Variant.KING_OF_THE_HILL);
        check(host.requestMove("e4"), "Could not apply e4");
        for (String pgn : new String[] {"1. d4 *", "1. e4 *", "no PGN", ""}) {
            guest.onGameUpdate(message(host, host.getMyMove(), pgn), false);
            check(guest.getFEN().equals(host.getFEN()), "Guest followed the wrong PGN " + pgn);
            check(guest.variant() == host.variant(), "Guest lost the variant with PGN " + pgn);
        }

        host.newGame(Variant.DUCK);
        sync(host, guest, 0, true);
        check(
                host.requestMove(Pos.fromString("e2"), Pos.fromString("e4")),
                "Duck piece move failed");
        check(host.hasPendingDuckMove(), "Duck placement did not become pending");
        check(host.requestDuckMove(Pos.fromString("d5")), "Duck placement failed");
        sync(host, guest, host.getMyMove(), true);
        check(guest.getDuckPos() == Pos.fromString("d5"), "Guest lost duck placement");
        check(!guest.hasPendingDuckMove(), "Guest received a partial Duck turn");

        guest.onGameUpdate(
                new GameMessage(
                        GameMessage.TYPE_MOVE,
                        "4k3/8/8/8/8/8/8/R3K3 w - - 0 1",
                        "Host",
                        "Guest",
                        0,
                        "",
                        Variant.CHESS_960,
                        true,
                        null),
                false);
        check(
                guest.variant() == Variant.CHESS_960,
                "Chess 960 without castling rights lost its variant");

        host.newGame();
        GameMessage legacy =
                new GameMessage(GameMessage.TYPE_MOVE, host.getFEN(), "Host", "Guest", 0, "");
        String packet = legacy.toJsonString();
        check(!new JSONObject(packet).has("variant"), "Standard update changed the legacy packet");
        guest.onGameUpdate(GameMessage.fromJson(packet), false);
        check(guest.isStandardVariant(), "Legacy update did not load as Standard");

        JSONObject current = new JSONObject(packet);
        check(
                current.getInt("version") == GameMessage.VERSION,
                "Message does not tell its version");
        current.remove("version");
        GameMessage unversioned = GameMessage.fromJson(current.toString());
        check(unversioned.version == 0, "Message without a version was not recognized");
        check(unversioned.hostIsWhite == null, "Message without a host color got one");
    }

    private static void repeatPosition(
            GameApi host, HotspotBoardApi guest, Variant variant, boolean withPgn)
            throws JSONException {
        if (variant == Variant.CHESS_960) {
            host.newGameRandomFischer(518);
        } else {
            host.newGame(variant);
        }
        sync(host, guest, 0, withPgn);
        for (String san : new String[] {"Nf3", "Nf6", "Ng1", "Ng8", "Nf3", "Nf6", "Ng1", "Ng8"}) {
            check(host.requestMove(san), "Could not apply " + san);
            sync(host, guest, host.getMyMove(), withPgn);
        }
    }

    private static GameMessage message(GameApi host, int move, String pgn) {
        return new GameMessage(
                GameMessage.TYPE_MOVE,
                host.getFEN(),
                "Host",
                "Guest",
                move,
                "",
                host.variant() == Variant.STANDARD ? null : host.variant(),
                true,
                pgn);
    }

    private static void sync(GameApi host, HotspotBoardApi guest, int move, boolean withPgn)
            throws JSONException {
        GameMessage update = message(host, move, withPgn ? host.exportFullPGN() : null);
        guest.onGameUpdate(GameMessage.fromJson(update.toJsonString()), false);
        check(!guest.isPlayingAsWhite(), "Guest has the color of the host");
        check(guest.variant() == host.variant(), "Guest lost the selected variant");
        check(guest.getFEN().equals(host.getFEN()), "Guest position differs from the host");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
