package jwtc.android.chess.lichess;

import static org.junit.Assert.*;

import jwtc.android.chess.lichess.models.GameFull;
import jwtc.android.chess.lichess.models.GameState;
import jwtc.android.chess.moveintake.MoveCandidate;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;
import jwtc.chess.board.BoardPosition;
import org.junit.Test;

public class PremoveQueueTest {
    private static LichessGameStateSnapshot state(String game, String moves, String status) {
        GameFull full = new GameFull();
        full.id = game;
        full.state = new GameState();
        full.state.moves = moves;
        full.state.status = status;
        return LichessGameStateSnapshot.from(full);
    }

    private static LichessGameStateSnapshot state(String moves) {
        return state("game", moves, "started");
    }

    private static PremoveRules.Intent intent(String fen, String from, String to) {
        return PremoveRules.choose(
                        fen,
                        Variant.STANDARD,
                        BoardConstants.WHITE,
                        MoveCandidate.of(BoardPosition.square(from), BoardPosition.square(to)))
                .intent;
    }

    private static PremoveQueue twoMoves(LichessGameStateSnapshot state, String fen) {
        PremoveQueue queue = new PremoveQueue();
        assertTrue(queue.append(state, intent(fen, "e2", "e4")));
        assertTrue(queue.append(state, intent(queue.project(fen), "e4", "e5")));
        return queue;
    }

    @Test
    public void successiveIntentionsMoveTheSamePieceWithoutOpponentMoves() {
        PremoveQueue queue = twoMoves(state(""), BoardPosition.START_FEN);
        assertEquals(2, queue.count());
        BoardPosition result = new BoardPosition(queue.project(BoardPosition.START_FEN));
        assertEquals('P', result.squares[BoardPosition.square("e5")]);
        assertEquals(0, result.squares[BoardPosition.square("e2")]);
        assertEquals(0, result.squares[BoardPosition.square("e4")]);
        assertEquals('p', result.squares[BoardPosition.square("e7")]);
    }

    @Test
    public void onlyAcknowledgementAtExpectedPlyConsumesTheHead() {
        PremoveQueue queue = twoMoves(state("g1f3"), BoardPosition.START_FEN);
        assertTrue(queue.reconcile(state("g1f3"), BoardConstants.BLACK));
        queue.submitted("e2e4");
        assertEquals(1, queue.count());
        assertTrue(queue.reconcile(state("g1f3"), BoardConstants.WHITE));
        assertTrue(queue.inFlight());
        assertTrue(queue.reconcile(state("g1f3 e2e4"), BoardConstants.BLACK));
        assertFalse(queue.inFlight());
        assertEquals(1, queue.count());
        assertEquals(BoardPosition.square("e4"), queue.head().candidate.from);
        assertTrue(queue.reconcile(state("g1f3 e2e4"), BoardConstants.BLACK));
        assertEquals(1, queue.count());
    }

    @Test
    public void ownAcknowledgementAndOpponentReplyCanArriveTogether() {
        PremoveQueue queue = twoMoves(state(""), BoardPosition.START_FEN);
        queue.submitted("e2e4");
        assertTrue(queue.reconcile(state("e2e4 a7a6"), BoardConstants.WHITE));
        assertEquals(1, queue.count());
        assertFalse(queue.inFlight());
    }

    @Test
    public void opponentUpdatePreservesIntentionsButAnotherClientsOwnMoveDoesNot() {
        PremoveQueue queue = twoMoves(state(""), BoardPosition.START_FEN);
        assertTrue(queue.reconcile(state("a7a6"), BoardConstants.WHITE));
        assertEquals(2, queue.count());
        assertFalse(queue.reconcile(state("a7a6 e2e4"), BoardConstants.BLACK));
        assertEquals(0, queue.count());
    }

    @Test
    public void cancellationDropsAllUnsentMovesButCannotUnsendTheHead() {
        PremoveQueue queue = twoMoves(state(""), BoardPosition.START_FEN);
        queue.cancel();
        assertFalse(queue.hasAny());
        queue = twoMoves(state(""), BoardPosition.START_FEN);
        queue.submitted("e2e4");
        queue.cancel();
        assertEquals(0, queue.count());
        assertTrue(queue.inFlight());
        assertTrue(queue.reconcile(state("e2e4"), BoardConstants.BLACK));
        assertFalse(queue.hasAny());
    }

    @Test
    public void changedGameHistoryAndFinishedGamesInvalidateAllIntentions() {
        for (LichessGameStateSnapshot invalid :
                new LichessGameStateSnapshot[] {
                    state("other", "g1f3", "started"),
                    state(""),
                    state("d2d4"),
                    state("game", "g1f3", "aborted"),
                    state("g1f3 a7a6 e2e4")
                }) {
            PremoveQueue queue = twoMoves(state("g1f3"), BoardPosition.START_FEN);
            assertFalse(queue.reconcile(invalid, BoardConstants.WHITE));
            assertFalse(queue.hasAny());
        }
        PremoveQueue queue = twoMoves(state(""), BoardPosition.START_FEN);
        queue.submitted("e2e4");
        assertFalse(queue.reconcile(state("d2d4"), BoardConstants.BLACK));
        assertFalse(queue.hasAny());
    }

    @Test
    public void lostSourcePieceDoesNotCreateAGhostPieceDuringReprojection() {
        PremoveQueue queue = twoMoves(state(""), BoardPosition.START_FEN);
        BoardPosition changed = new BoardPosition(BoardPosition.START_FEN);
        changed.squares[BoardPosition.square("e2")] = 0;
        assertNull(queue.project(changed.fen()));
        assertFalse(queue.sourceMatches(changed.fen()));
    }

    @Test
    public void appendCannotAttachToAStaleOrDifferentGame() {
        PremoveQueue queue = twoMoves(state(""), BoardPosition.START_FEN);
        assertFalse(queue.append(state("a7a6"), intent(BoardPosition.START_FEN, "d2", "d4")));
        assertFalse(
                queue.append(
                        state("other", "", "started"),
                        intent(BoardPosition.START_FEN, "d2", "d4")));
        assertEquals(2, queue.count());
    }
}
