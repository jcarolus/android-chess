package jwtc.android.chess.lichess;

import jwtc.android.chess.lichess.models.GameFull;
import jwtc.android.chess.lichess.models.GameState;
import jwtc.android.chess.moveintake.MoveCandidate;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.services.GameListener;
import jwtc.android.chess.services.LocalClockApi;
import jwtc.chess.LegalMove;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;
import jwtc.chess.board.BoardPosition;

/**
 * Real engine legality and Clock isolation around the pure premove model, without a network double.
 */
public final class PremoveInstrumentation {
    private PremoveInstrumentation() {}

    private static final class DisplayGame extends GameApi {
        void display(String fen, PremoveRules.Intent last) {
            showPremovePosition(fen, last == null ? 0 : last.packed, last == null ? "" : last.san);
        }
    }

    public static void verify() {
        arbitraryPositionsArePresentationOnly();
        acknowledgedPremovesUseRealLegality();
        blockedPremoveIsNotAnActualLegalMove();
    }

    private static void arbitraryPositionsArePresentationOnly() {
        DisplayGame game = new DisplayGame();
        String fen = game.getFEN(), pgn = game.exportFullPGN();
        int[] events = new int[2];
        game.addListener(
                new GameListener() {
                    @Override
                    public void onMoveApplied(int move) {
                        events[0]++;
                    }

                    @Override
                    public void onPreviewPositionChanged() {
                        events[1]++;
                    }
                });
        LocalClockApi clock = new LocalClockApi(game);
        clock.startClock(5000, 60000, 60000, BoardConstants.WHITE, System.currentTimeMillis());
        try {
            // Replacing a friendly king produces a FEN that must never go through legal move
            // application.
            PremoveRules.Intent intent = choose(fen, BoardConstants.WHITE, "a1", "e1");
            String projected = intent.apply(fen);
            game.display(projected, intent);
            check(
                    game.getDisplayedPosition().pieceAt(BoardConstants.WHITE, square("e1"))
                            == BoardConstants.ROOK,
                    "Raw placement missing");
            check(
                    game.getDisplayedPosition().getState() == BoardConstants.PLAY,
                    "Speculation acquired a game result");
            check(
                    game.getDisplayedPosition()
                                    .getAttackerPositionsTo(square("e2"), BoardConstants.WHITE)
                                    .length
                            > 0,
                    "Raw attack descriptions missing");
            check(
                    game.getFEN().equals(fen) && game.exportFullPGN().equals(pgn),
                    "Speculation changed authoritative Game");
            check(
                    clock.getActivePlayer() == BoardConstants.WHITE
                            && clock.getBlackRemaining() == 60000,
                    "Speculation switched clock or awarded increment");
            check(events[0] == 0 && events[1] == 1, "Speculation emitted move events");
            game.display(null, null);
            check(
                    !game.hasPremovePosition() && game.getDisplayedPosition().getFEN().equals(fen),
                    "Cancellation did not restore actual board");
        } finally {
            clock.stopClock();
            game.removeListener(clock);
        }
    }

    private static void acknowledgedPremovesUseRealLegality() {
        DisplayGame game = new DisplayGame();
        PremoveQueue premoves = new PremoveQueue();
        PremoveRules.Intent first = choose(game.getFEN(), BoardConstants.BLACK, "a7", "a6");
        check(premoves.append(state(""), first), "First registration failed");
        PremoveRules.Intent second =
                choose(premoves.project(game.getFEN()), BoardConstants.BLACK, "a6", "a5");
        check(premoves.append(state(""), second), "Second registration failed");
        game.display(premoves.project(game.getFEN()), second);
        check(game.requestMove("e4"), "Opponent move failed");
        check(
                premoves.reconcile(state("e2e4"), game.getTurn()),
                "Opponent update discarded intentions");
        LegalMove actual =
                LichessGameMoveIntake.resolvePreviewMove(
                        game.legalMoves(), Variant.STANDARD, premoves.head().candidate);
        check(actual != null, "Legal head could not execute");
        premoves.submitted(actual.coordinate);
        check(
                premoves.count() == 1 && premoves.inFlight(),
                "Submission consumed unacknowledged head");
        check(game.requestMove("a6"), "Actual first premove failed");
        check(premoves.reconcile(state("e2e4 a7a6"), game.getTurn()), "Acknowledgement failed");
        game.display(premoves.project(game.getFEN()), premoves.last());
        check(
                game.getDisplayedPosition().pieceAt(BoardConstants.BLACK, square("a5"))
                        == BoardConstants.PAWN,
                "Remaining speculation not rebuilt");
        check(game.requestMove("Nf3"), "Second opponent move failed");
        check(premoves.reconcile(state("e2e4 a7a6 g1f3"), game.getTurn()), "Next turn failed");
        check(
                LichessGameMoveIntake.resolvePreviewMove(
                                game.legalMoves(), Variant.STANDARD, premoves.head().candidate)
                        != null,
                "Second premove lost legality");
    }

    private static void blockedPremoveIsNotAnActualLegalMove() {
        GameApi game = new GameApi();
        PremoveRules.Intent intent = choose(game.getFEN(), BoardConstants.WHITE, "c1", "h6");
        check(intent != null, "Blocked premove rejected during registration");
        check(
                LichessGameMoveIntake.resolvePreviewMove(
                                game.legalMoves(), game.variant(), intent.candidate)
                        == null,
                "Blocked premove passed actual legality");
        PremoveRules.Intent castle = choose(game.getFEN(), BoardConstants.WHITE, "e1", "h1");
        check(
                castle != null
                        && LichessGameMoveIntake.resolvePreviewMove(
                                        game.legalMoves(), game.variant(), castle.candidate)
                                == null,
                "Blocked castle passed actual legality");
    }

    private static int square(String name) {
        return BoardPosition.square(name);
    }

    private static PremoveRules.Intent choose(String fen, int side, String from, String to) {
        PremoveRules.Intent intent =
                PremoveRules.choose(
                                fen,
                                Variant.STANDARD,
                                side,
                                MoveCandidate.of(square(from), square(to)))
                        .intent;
        check(intent != null, "Premove rejected: " + from + to);
        return intent;
    }

    private static LichessGameStateSnapshot state(String moves) {
        GameFull game = new GameFull();
        game.id = "game";
        game.state = new GameState();
        game.state.status = "started";
        game.state.moves = moves;
        return LichessGameStateSnapshot.from(game);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
