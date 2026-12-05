package jwtc.android.chess.study;

import static org.junit.Assert.assertSame;

import java.util.Collections;
import jwtc.android.chess.moveintake.MoveCandidate;
import jwtc.android.chess.moveintake.MoveOutcome;
import jwtc.chess.GameTree;
import jwtc.chess.Move;
import jwtc.chess.PGNEntry;
import jwtc.chess.board.BoardConstants;
import jwtc.chess.board.BoardPosition;
import org.junit.Test;

public class StudyMoveIntakeTest {
    private final GameTree tree = new GameTree(BoardPosition.START_FEN, 0, BoardConstants.WHITE);
    private final int e4 = Move.makeMoveFirstPawn(52, 36);
    private final int d4 = Move.makeMoveFirstPawn(51, 35);

    @Test
    public void acceptsMainLineAndExistingVariations() {
        append(e4, -1);
        append(d4, -1);
        assertSame(MoveOutcome.PLAYED, decide(e4, false, -1));
        assertSame(MoveOutcome.PLAYED, decide(d4, false, -1));
    }

    @Test
    public void newMovesAndMovesAtTheEndOfALineNeedConfirmation() {
        assertSame(MoveOutcome.CONFIRM_MOVE, decide(e4, false, -1));
        append(e4, -1);
        assertSame(MoveOutcome.CONFIRM_MOVE, decide(d4, false, -1));
        assertSame(
                MoveOutcome.PLAYED,
                StudyMoveIntake.decide(
                        MoveCandidate.resolved(d4).withMoveConfirmed(),
                        d4,
                        false,
                        Collections.emptyList()));
    }

    @Test
    public void promotionPieceAndCastlingMustMatchTheRecordedMove() {
        int queen = Move.makeMovePromotion(8, 0, BoardConstants.QUEEN, false);
        int knight = Move.makeMovePromotion(8, 0, BoardConstants.KNIGHT, false);
        append(queen, -1);
        assertSame(MoveOutcome.PLAYED, decide(queen, false, -1));
        assertSame(MoveOutcome.CONFIRM_MOVE, decide(knight, false, -1));
        int castle = Move.makeMoveOO(60, 62);
        append(castle, -1);
        assertSame(MoveOutcome.PLAYED, decide(castle, false, -1));
        assertSame(MoveOutcome.CONFIRM_MOVE, decide(Move.makeMove(60, 62), false, -1));
    }

    @Test
    public void duckPlacementMustMatchTheWholeRecordedTurn() {
        append(e4, 27);
        append(e4, 28);
        assertSame(MoveOutcome.PLAYED, decide(e4, false, -1));
        assertSame(MoveOutcome.PLAYED, decide(e4, true, 27));
        assertSame(MoveOutcome.PLAYED, decide(e4, true, 28));
        assertSame(MoveOutcome.CONFIRM_MOVE, decide(e4, true, 29));
        assertSame(MoveOutcome.CONFIRM_MOVE, decide(d4, true, 27));
    }

    private void append(int move, int duck) {
        tree.append(
                tree.getRoot(),
                new PGNEntry("move", "", move, duck),
                0,
                BoardConstants.BLACK,
                true);
    }

    private MoveOutcome decide(int move, boolean duckPending, int duck) {
        MoveCandidate candidate =
                duckPending ? MoveCandidate.of(27, duck) : MoveCandidate.resolved(move);
        return StudyMoveIntake.decide(candidate, move, duckPending, tree.getRoot().getChildren());
    }
}
