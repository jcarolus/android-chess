package jwtc.android.chess.lichess;

import jwtc.android.chess.lichess.models.GameFull;

/** Tracks responses to outgoing offers using server-confirmed changes to the move history. */
final class TakebackResponseTracker {
    private LichessGameStateSnapshot previous;
    private boolean ownOffer;
    private boolean declined;
    private boolean accepted;

    void update(GameFull game, int myColor, boolean enabled, boolean baseline) {
        if (!enabled
                || game == null
                || game.state == null
                || !"started".equals(game.state.status)) {
            reset();
            return;
        }
        TakebackState state = TakebackState.from(game, myColor, enabled);
        LichessGameStateSnapshot snapshot = LichessGameStateSnapshot.from(game);
        boolean samePosition = snapshot.samePositionAs(previous);
        boolean outgoingOfferAnswered =
                !baseline && ownOffer && !state.ownOffer && !state.opponentOffer;
        if (!samePosition || state.ownOffer || state.opponentOffer) {
            clearResponse();
        }
        if (outgoingOfferAnswered && snapshot.transitionFrom(previous).historyPositionChanged) {
            accepted = true;
        } else if (outgoingOfferAnswered && samePosition) {
            declined = true;
        }
        previous = snapshot;
        ownOffer = state.ownOffer;
    }

    boolean isDeclined() {
        return declined;
    }

    boolean isAccepted() {
        return accepted;
    }

    void clearResponse() {
        declined = false;
        accepted = false;
    }

    void reset() {
        previous = null;
        ownOffer = false;
        clearResponse();
    }
}
