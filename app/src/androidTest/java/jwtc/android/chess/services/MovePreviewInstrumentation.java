package jwtc.android.chess.services;

import jwtc.chess.LegalMove;
import jwtc.chess.Pos;
import jwtc.chess.board.BoardConstants;

/** Exercises preview ownership and chess rules through the real Rust board, without an Activity. */
public final class MovePreviewInstrumentation {
    private MovePreviewInstrumentation() {}

    public static void verify() {
        previewIsPresentationOnly();
        specialMoves();
        repetitionHistory();
        streamReplayKeepsOnlyMatchingPreview();
    }

    private static void previewIsPresentationOnly() {
        GameApi game = new GameApi();
        String fen = game.getFEN(), pgn = game.exportFullPGN();
        Object node = game.getCurrentNode();
        int state = game.getState();
        int[] events = new int[4];
        game.addListener(
                new GameListener() {
                    @Override
                    public void onPreviewPositionChanged() {
                        events[0]++;
                    }

                    @Override
                    public void onMoveApplied(int move) {
                        events[1]++;
                    }

                    @Override
                    public void OnState() {
                        events[2]++;
                    }

                    @Override
                    public void onGameTreeChanged() {
                        events[3]++;
                    }
                });
        LocalClockApi clock = new LocalClockApi(game);
        clock.startClock(3000, 60000, 60000, BoardConstants.WHITE, System.currentTimeMillis());
        try {
            check(game.previewMove(move(game, "e2e4").packed), "Preview rejected");
            check(game.hasMovePreview(), "Preview missing");
            check(game.getTurn() == BoardConstants.WHITE, "Preview changed authoritative turn");
            check(
                    game.getDisplayedPosition().getTurn() == BoardConstants.BLACK,
                    "Preview turn incorrect");
            check(clock.getActivePlayer() == BoardConstants.WHITE, "Preview switched clock");
            check(
                    clock.getBlackRemaining() == 60000,
                    "Preview awarded increment or ran opponent clock");
            check(
                    fen.equals(game.getFEN())
                            && pgn.equals(game.exportFullPGN())
                            && node == game.getCurrentNode()
                            && state == game.getState(),
                    "Preview mutated Game");
            check(
                    !game.getDisplayedPosition().hasAnyPieceOnPosition(square("e2")),
                    "Origin occupied");
            piece(game, "e4", BoardConstants.WHITE, BoardConstants.PAWN);
            check(
                    "e4".equals(game.getDisplayedPosition().getMyMoveToString()),
                    "Preview SAN missing");
            check(
                    game.getDisplayedPosition()
                                    .getAttackerPositionsTo(square("d5"), BoardConstants.WHITE)
                                    .length
                            == 1,
                    "Preview attack map describes old board");
            DisplayedPosition.publish(game);
            check(
                    DisplayedPosition.currentFen().equals(game.getDisplayedPosition().getFEN()),
                    "Shared board ignores preview");
            game.clearMovePreview();
            check(
                    !game.hasMovePreview() && fen.equals(game.getDisplayedPosition().getFEN()),
                    "Cancel failed");
            check(
                    events[0] == 2 && events[1] == 0 && events[2] == 0 && events[3] == 0,
                    "Preview emitted gameplay events");
            check(game.requestMove("e4"), "Actual move rejected after cancellation");
            check(
                    clock.getActivePlayer() == BoardConstants.BLACK && events[1] == 1,
                    "Actual move did not switch clock once");
        } finally {
            clock.stopClock();
            game.removeListener(clock);
        }
    }

    private static void specialMoves() {
        GameApi game = position("4k3/8/8/3p4/4P3/8/8/4K3 w - - 0 1", false);
        preview(game, "e4d5");
        piece(game, "d5", BoardConstants.WHITE, BoardConstants.PAWN);
        piece(game, "d5", BoardConstants.BLACK, BoardConstants.FIELD);
        piece(game, "e4", BoardConstants.WHITE, BoardConstants.FIELD);
        game = position("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 2", false);
        preview(game, "e5d6");
        piece(game, "d6", BoardConstants.WHITE, BoardConstants.PAWN);
        piece(game, "d5", BoardConstants.BLACK, BoardConstants.FIELD);
        game = position("4k3/P7/8/8/8/8/8/4K3 w - - 0 1", false);
        preview(game, "a7a8n");
        piece(game, "a8", BoardConstants.WHITE, BoardConstants.KNIGHT);
        for (String[] fixture :
                new String[][] {
                    {"4k3/8/8/8/8/8/8/R3K2R w KQ - 0 1", "e1g1", "false"},
                    {"4k3/8/8/8/8/8/8/1R2KR2 w KQ - 0 1", "e1f1", "true"},
                    {"4k3/8/8/8/8/8/8/6KR w H - 0 1", "g1h1", "true"},
                    {"4k3/8/8/8/8/8/8/5K1R w H - 0 1", "f1h1", "true"}
                }) {
            game = position(fixture[0], Boolean.parseBoolean(fixture[2]));
            preview(game, fixture[1]);
            piece(game, "g1", BoardConstants.WHITE, BoardConstants.KING);
            piece(game, "f1", BoardConstants.WHITE, BoardConstants.ROOK);
        }
        game = position("4k3/8/8/8/8/8/8/5K1R w H - 0 1", true);
        preview(game, "f1g1");
        piece(game, "g1", BoardConstants.WHITE, BoardConstants.KING);
        piece(game, "h1", BoardConstants.WHITE, BoardConstants.ROOK);
        piece(game, "f1", BoardConstants.WHITE, BoardConstants.FIELD);
        game = new GameApi();
        check(game.loadPGN("1. f3 e5 2. g4 *"), "Mate setup failed");
        preview(game, "d8h4");
        check(game.getDisplayedPosition().getState() == BoardConstants.MATE, "Preview missed mate");
        check(!game.isEnded() && game.getFinalState() == -1, "Preview ended authoritative Game");
    }

    private static void repetitionHistory() {
        GameApi game = new GameApi();
        check(game.loadPGN("1. Nf3 Nf6 2. Ng1 Ng8 3. Nf3 Nf6 4. Ng1 *"), "Repetition setup failed");
        preview(game, "f6g8");
        check(
                game.getDisplayedPosition().getState() == BoardConstants.DRAW_REPEAT,
                "Preview lost repetition history");
        check(!game.isEnded(), "Preview draw ended authoritative Game");
        game.clearMovePreview();
        check(
                game.requestMove("Ng8") && game.getState() == BoardConstants.DRAW_REPEAT,
                "Preview affected subsequent repetition");
    }

    private static void streamReplayKeepsOnlyMatchingPreview() {
        GameApi game = new GameApi();
        preview(game, "e2e4");
        // Lichess rebuilds its Game tree even when a stream snapshot has the same move history.
        check(game.loadPGN("*"), "Unchanged snapshot replay failed");
        check(game.hasMovePreview(), "Unchanged replay discarded preview");
        check(game.loadPGN("1. e4 *"), "Accepted snapshot replay failed");
        check(!game.hasMovePreview(), "Changed replay retained stale preview");
        check(
                game.getDisplayedPosition().getFEN().equals(game.getFEN()),
                "Accepted board differs from display");
        preview(game, "e7e5");
        game.setFinalState(BoardConstants.BLACK_RESIGNED);
        check(!game.hasMovePreview(), "Game completion retained preview");
    }

    private static GameApi position(String fen, boolean chess960) {
        GameApi game = new GameApi();
        check(game.initFEN(fen, chess960), "Invalid fixture: " + fen);
        return game;
    }

    private static void preview(GameApi game, String uci) {
        check(game.previewMove(move(game, uci).packed), "Preview rejected: " + uci);
    }

    private static LegalMove move(GameApi game, String uci) {
        for (LegalMove move : game.legalMoves()) {
            if (move.coordinate.equals(uci)) {
                return move;
            }
        }
        throw new AssertionError("Missing legal move: " + uci);
    }

    private static int square(String name) {
        try {
            return Pos.fromString(name);
        } catch (Exception invalid) {
            throw new AssertionError(invalid);
        }
    }

    private static void piece(GameApi game, String square, int color, int expected) {
        check(
                game.getDisplayedPosition().pieceAt(color, square(square)) == expected,
                "Wrong preview piece on " + square);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
