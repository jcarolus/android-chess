package jwtc.android.chess.study;

import java.util.List;
import jwtc.android.chess.moveintake.BoardFacts;
import jwtc.android.chess.moveintake.DefaultMoveIntake;
import jwtc.android.chess.moveintake.MoveCandidate;
import jwtc.android.chess.moveintake.MoveIntake;
import jwtc.android.chess.moveintake.MoveOutcome;
import jwtc.android.chess.services.GameApi;
import jwtc.chess.GameTree.Node;
import jwtc.chess.LegalMove;
import jwtc.chess.PGNEntry;
import jwtc.chess.board.BoardConstants;

/** Replays recorded continuations and asks before adding a new move to a study. */
public final class StudyMoveIntake implements MoveIntake {
    private final GameApi game;

    public StudyMoveIntake(GameApi game) {
        this.game = game;
    }

    @Override
    public MoveOutcome offer(MoveCandidate candidate) {
        BoardFacts facts = BoardFacts.of(game, candidate);
        MoveOutcome outcome = DefaultMoveIntake.decide(candidate, facts, false);
        if (outcome != MoveOutcome.PLAYED) {
            return outcome;
        }
        int move;
        if (facts.duckPending) {
            // Illegal placements still go through the board's normal rejection notifications.
            if (candidate.to < 0
                    || candidate.to >= 64
                    || candidate.to == facts.duckSquare
                    || game.pieceAt(BoardConstants.WHITE, candidate.to) != BoardConstants.FIELD
                    || game.pieceAt(BoardConstants.BLACK, candidate.to) != BoardConstants.FIELD) {
                return DefaultMoveIntake.play(game, candidate);
            }
            move = game.getMyMove();
        } else {
            LegalMove resolved =
                    game.resolveUserMove(
                            candidate.from,
                            candidate.to,
                            candidate.promotion,
                            candidate.castle == MoveCandidate.Castle.CASTLE);
            if (resolved == null) {
                return DefaultMoveIntake.play(game, candidate);
            }
            move = resolved.packed;
        }
        outcome =
                decide(
                        candidate,
                        move,
                        facts.duckPending,
                        game.getContinuations(game.getCurrentNode()));
        return outcome == MoveOutcome.PLAYED ? DefaultMoveIntake.play(game, candidate) : outcome;
    }

    public static MoveOutcome decide(
            MoveCandidate candidate, int move, boolean duckPending, List<Node> continuations) {
        if (candidate.moveConfirmed) {
            return MoveOutcome.PLAYED;
        }
        for (Node node : continuations) {
            PGNEntry entry = node.getEntry();
            if (entry.move == move && (!duckPending || entry.duckMove == candidate.to)) {
                return MoveOutcome.PLAYED;
            }
        }
        return MoveOutcome.CONFIRM_MOVE;
    }
}
