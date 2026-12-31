package jwtc.android.chess.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jwtc.android.chess.constants.PieceSets;
import jwtc.chess.Move;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;
import org.junit.Test;

public class CastDisplayPayloadTest {
    private static final String FEN = "4k3/8/8/8/4P3/8/8/4K3 b - - 0 1";

    private DisplayedPosition.Snapshot snapshot(
            int state, int turn, int move, String text, int pieceSet) {
        return new DisplayedPosition.Snapshot(
                FEN, Variant.STANDARD, state, turn, move, text, pieceSet, null);
    }

    private JsonObject payload(DisplayedPosition.Snapshot snapshot) {
        return JsonParser.parseString(CastDisplayPayload.encode(snapshot)).getAsJsonObject();
    }

    @Test
    public void emitsTheCompleteSnapshotUsingAlgebraicCoordinatesAndVerbatimNotation() {
        String text = "1. e4 \"quoted\"\n<move> 🜲";
        JsonObject payload =
                payload(
                        snapshot(
                                BoardConstants.PLAY,
                                BoardConstants.BLACK,
                                Move.makeMove(BoardConstants.e2, BoardConstants.e4),
                                text,
                                PieceSets.ALPHA));
        assertEquals(5, payload.size());
        assertTrue(payload.get("colorScheme").isJsonNull());
        assertEquals(FEN, payload.get("FEN").getAsString());
        assertEquals("alpha", payload.get("pieceSet").getAsString());
        JsonObject move = payload.getAsJsonObject("lastMove");
        assertEquals("e2", move.get("from").getAsString());
        assertEquals("e4", move.get("to").getAsString());
        assertEquals(text, move.get("text").getAsString());
        assertEquals("ongoing", payload.getAsJsonObject("gameState").get("status").getAsString());
    }

    @Test
    public void preservesDuckFenAndClearsPreviousMoveAndStateAtAStartingPosition() {
        String fen = "4k3/8/8/8/3$4/8/8/4K3 w - - 0 1";
        DisplayedPosition.Snapshot start =
                new DisplayedPosition.Snapshot(
                        fen,
                        Variant.DUCK,
                        BoardConstants.PLAY,
                        BoardConstants.WHITE,
                        0,
                        "",
                        PieceSets.MERIDA,
                        null);
        JsonObject payload = payload(start);
        assertEquals(fen, payload.get("FEN").getAsString());
        assertTrue(payload.get("lastMove").isJsonNull());
        assertEquals(1, payload.getAsJsonObject("gameState").size());
        assertEquals("ongoing", payload.getAsJsonObject("gameState").get("status").getAsString());
    }

    @Test
    public void supportsCastlingPromotionsAndBoardCornersWithoutParsingNotation() {
        int[] moves = {
            Move.makeMoveOO(BoardConstants.e1, BoardConstants.g1),
            Move.makeMovePromotion(
                    BoardConstants.a7, BoardConstants.a8, BoardConstants.QUEEN, false),
            Move.makeMove(BoardConstants.a8, BoardConstants.h1)
        };
        String[][] expected = {{"e1", "g1", "O-O"}, {"a7", "a8", "a8=Q+"}, {"a8", "h1", "Qh1#"}};
        for (int i = 0; i < moves.length; i++) {
            JsonObject move =
                    payload(
                                    snapshot(
                                            BoardConstants.PLAY,
                                            BoardConstants.BLACK,
                                            moves[i],
                                            expected[i][2],
                                            PieceSets.MERIDA))
                            .getAsJsonObject("lastMove");
            assertEquals(expected[i][0], move.get("from").getAsString());
            assertEquals(expected[i][1], move.get("to").getAsString());
            assertEquals(expected[i][2], move.get("text").getAsString());
        }
    }

    @Test
    public void omitsUnsupportedSameSquareMovesAndNormalizesMissingNotation() {
        JsonObject stationary =
                payload(
                        snapshot(
                                BoardConstants.PLAY,
                                BoardConstants.WHITE,
                                Move.makeMoveOO(BoardConstants.g1, BoardConstants.g1),
                                "O-O",
                                PieceSets.MERIDA));
        assertTrue(stationary.get("lastMove").isJsonNull());
        JsonObject move =
                payload(
                                snapshot(
                                        BoardConstants.PLAY,
                                        BoardConstants.BLACK,
                                        Move.makeMove(BoardConstants.e2, BoardConstants.e4),
                                        null,
                                        PieceSets.MERIDA))
                        .getAsJsonObject("lastMove");
        assertEquals("", move.get("text").getAsString());
    }

    @Test
    public void usesEveryAndroidPieceSetAndFallsBackForUnknownValues() {
        int[] sets = {
            PieceSets.ALPHA,
            PieceSets.MERIDA,
            PieceSets.LEIPZIG,
            PieceSets.CALIFORNIA,
            PieceSets.COMPANION,
            PieceSets.CHESSNUT,
            PieceSets.KOSAL,
            PieceSets.STAUNTY,
            PieceSets.ELISA,
            PieceSets.SHAPES,
            PieceSets.FIRI,
            PieceSets.KIWEN_SUWI,
            PieceSets.SPATIAL,
            PieceSets.CELTIC,
            -1,
            100
        };
        String[] expected = {
            "alpha",
            "merida",
            "leipzig",
            "california",
            "companion",
            "chessnut",
            "kosal",
            "staunty",
            "elisa",
            "shapes",
            "firi",
            "kiwen-suwi",
            "spatial",
            "celtic",
            "merida",
            "merida"
        };
        for (int i = 0; i < sets.length; i++) {
            assertEquals(
                    expected[i],
                    payload(snapshot(BoardConstants.PLAY, BoardConstants.WHITE, 0, "", sets[i]))
                            .get("pieceSet")
                            .getAsString());
        }
    }

    @Test
    public void mapsBothSidesForChecksAndVariantWinsUsingTheDisplayedTurn() {
        for (int turn : new int[] {BoardConstants.WHITE, BoardConstants.BLACK}) {
            String side = turn == BoardConstants.WHITE ? "white" : "black";
            String opponent = turn == BoardConstants.WHITE ? "black" : "white";
            assertState(BoardConstants.CHECK, turn, "check", "side", side);
            assertState(BoardConstants.MATE, turn, "checkmate", "winner", opponent);
            assertState(BoardConstants.HILL_WIN, turn, "hillWin", "winner", opponent);
            assertState(
                    BoardConstants.DUCK_STALEMATE_WIN, turn, "duckStalemateWin", "winner", side);
        }
    }

    @Test
    public void resignationAndTimeoutResultsDoNotDependOnWhoseTurnItIs() {
        for (int turn : new int[] {BoardConstants.WHITE, BoardConstants.BLACK}) {
            assertState(BoardConstants.WHITE_RESIGNED, turn, "resigned", "winner", "black");
            assertState(BoardConstants.BLACK_RESIGNED, turn, "resigned", "winner", "white");
            assertState(BoardConstants.WHITE_FORFEIT_TIME, turn, "timeout", "winner", "black");
            assertState(BoardConstants.BLACK_FORFEIT_TIME, turn, "timeout", "winner", "white");
        }
    }

    @Test
    public void drawsHaveNoWinnerAndUnlabelledStatesClearPreviousBadges() {
        int[] draws = {
            BoardConstants.DRAW_MATERIAL,
            BoardConstants.DRAW_REPEAT,
            BoardConstants.DRAW_AGREEMENT,
            BoardConstants.STALEMATE
        };
        for (int state : draws) {
            assertState(state, BoardConstants.WHITE, "draw", null, null);
        }
        assertState(BoardConstants.DRAW_50, BoardConstants.WHITE, "draw50", null, null);
        for (int state : new int[] {BoardConstants.PLAY, BoardConstants.INVALID, -1}) {
            assertState(state, BoardConstants.BLACK, "ongoing", null, null);
        }
    }

    @Test
    public void metadataOnlyChangesProduceNewMessagesWithoutChangingTheFen() {
        DisplayedPosition.Snapshot before =
                snapshot(BoardConstants.PLAY, BoardConstants.WHITE, 0, "", PieceSets.MERIDA);
        String original = CastDisplayPayload.encode(before);
        assertEquals(original, CastDisplayPayload.encode(before));
        String resigned =
                CastDisplayPayload.encode(
                        snapshot(
                                BoardConstants.WHITE_RESIGNED,
                                BoardConstants.WHITE,
                                0,
                                "",
                                PieceSets.MERIDA));
        assertNotEquals(original, resigned);
        String themed =
                CastDisplayPayload.encode(
                        snapshot(
                                BoardConstants.PLAY, BoardConstants.WHITE, 0, "", PieceSets.ALPHA));
        assertNotEquals(original, themed);
        assertEquals(
                FEN, JsonParser.parseString(resigned).getAsJsonObject().get("FEN").getAsString());
        assertEquals(original, CastDisplayPayload.encode(before));
    }

    @Test
    public void serializesResolvedColorsAsCssHexWithAlphaLast() {
        DisplayedPosition.BoardColors colors =
                new DisplayedPosition.BoardColors(0xffffcc78, 0xfffaae2f, 0x66ffff00);
        DisplayedPosition.Snapshot snapshot =
                new DisplayedPosition.Snapshot(
                        FEN,
                        Variant.STANDARD,
                        BoardConstants.PLAY,
                        BoardConstants.WHITE,
                        0,
                        "",
                        PieceSets.MERIDA,
                        colors);
        JsonObject scheme = payload(snapshot).getAsJsonObject("colorScheme");
        assertEquals(3, scheme.size());
        assertEquals("#ffcc78", scheme.get("light").getAsString());
        assertEquals("#faae2f", scheme.get("dark").getAsString());
        assertEquals("#ffff0066", scheme.get("highlight").getAsString());
    }

    @Test
    public void preservesCustomColorsTransparencyAndEinkPalette() {
        DisplayedPosition.Snapshot custom =
                new DisplayedPosition.Snapshot(
                        FEN,
                        Variant.STANDARD,
                        BoardConstants.PLAY,
                        BoardConstants.WHITE,
                        0,
                        "",
                        PieceSets.MERIDA,
                        new DisplayedPosition.BoardColors(0x80aabbcc, 0x00010203, 0xff010203));
        JsonObject scheme = payload(custom).getAsJsonObject("colorScheme");
        assertEquals("#aabbcc80", scheme.get("light").getAsString());
        assertEquals("#01020300", scheme.get("dark").getAsString());
        assertEquals("#010203", scheme.get("highlight").getAsString());
        DisplayedPosition.Snapshot eink =
                new DisplayedPosition.Snapshot(
                        FEN,
                        Variant.STANDARD,
                        BoardConstants.PLAY,
                        BoardConstants.WHITE,
                        0,
                        "",
                        PieceSets.MERIDA,
                        new DisplayedPosition.BoardColors(0xffffffff, 0xffbbbbbb, 0xff666666));
        JsonObject grey = payload(eink).getAsJsonObject("colorScheme");
        assertEquals("#ffffff", grey.get("light").getAsString());
        assertEquals("#bbbbbb", grey.get("dark").getAsString());
        assertEquals("#666666", grey.get("highlight").getAsString());
        assertNotEquals(CastDisplayPayload.encode(custom), CastDisplayPayload.encode(eink));
        assertEquals(custom.fen, eink.fen);
        assertEquals(
                "#aabbcc80",
                payload(custom).getAsJsonObject("colorScheme").get("light").getAsString());
    }

    private void assertState(
            int state, int turn, String status, String sideProperty, String color) {
        JsonObject gameState =
                payload(snapshot(state, turn, 0, "", PieceSets.MERIDA))
                        .getAsJsonObject("gameState");
        assertEquals(status, gameState.get("status").getAsString());
        if (sideProperty == null) {
            assertEquals(1, gameState.size());
            assertFalse(gameState.has("winner"));
            assertFalse(gameState.has("side"));
        } else {
            assertEquals(2, gameState.size());
            assertEquals(color, gameState.get(sideProperty).getAsString());
        }
    }
}
