package jwtc.android.chess.lichess;

import java.util.ArrayList;
import java.util.List;
import jwtc.chess.board.BoardConstants;
import jwtc.chess.board.BoardPosition;

/**
 * Intentions bound to a Server history, with at most one submitted head awaiting acknowledgement.
 */
final class PremoveQueue {
    private final List<PremoveRules.Intent> intentions = new ArrayList<>();
    private LichessGameStateSnapshot baseline;
    private String submitted;

    int count() {
        return intentions.size() - (submitted == null ? 0 : 1);
    }

    boolean hasAny() {
        return !intentions.isEmpty();
    }

    boolean inFlight() {
        return submitted != null;
    }

    PremoveRules.Intent head() {
        return intentions.isEmpty() ? null : intentions.get(0);
    }

    PremoveRules.Intent last() {
        return intentions.isEmpty() ? null : intentions.get(intentions.size() - 1);
    }

    boolean append(LichessGameStateSnapshot state, PremoveRules.Intent intent) {
        if (state == null
                || !state.isStarted()
                || intent == null
                || (baseline != null && !state.samePositionAs(baseline))) {
            return false;
        }
        baseline = state;
        intentions.add(intent);
        return true;
    }

    void submitted(String coordinate) {
        if (submitted != null || intentions.isEmpty()) {
            throw new IllegalStateException("No ready premove");
        }
        submitted = coordinate;
    }

    /** Cancel only intentions that have not already been sent to the Server. */
    void cancel() {
        if (submitted == null) {
            clear();
        } else {
            intentions.subList(1, intentions.size()).clear();
        }
    }

    void clear() {
        intentions.clear();
        baseline = null;
        submitted = null;
    }

    /** Returns false when history or game completion invalidates the intentions. */
    boolean reconcile(LichessGameStateSnapshot state, int sideToMove) {
        if (!hasAny()) {
            return true;
        }
        if (!state.isStarted()
                || !state.gameId.equals(baseline.gameId)
                || state.moves.size() < baseline.moves.size()
                || !state.moves.subList(0, baseline.moves.size()).equals(baseline.moves)) {
            clear();
            return false;
        }
        int added = state.moves.size() - baseline.moves.size();
        if (added == 0) {
            return true;
        }
        int ownSide =
                Character.isUpperCase(head().piece) ? BoardConstants.WHITE : BoardConstants.BLACK;
        if (submitted != null) {
            if ((added == 1 && sideToMove == ownSide)
                    || (added == 2 && sideToMove != ownSide)
                    || added > 2
                    || !submitted.equals(state.moves.get(baseline.moves.size()))) {
                clear();
                return false;
            }
            intentions.remove(0);
            submitted = null;
        } else if (added != 1 || sideToMove != ownSide) {
            clear();
            return false;
        }
        baseline = intentions.isEmpty() ? null : state;
        return true;
    }

    String project(String fen) {
        for (PremoveRules.Intent intent : intentions) {
            fen = intent.apply(fen);
            if (fen == null) {
                return null;
            }
        }
        return fen;
    }

    boolean sourceMatches(String fen) {
        return head() != null && head().matches(new BoardPosition(fen));
    }
}
