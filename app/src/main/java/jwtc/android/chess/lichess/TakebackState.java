package jwtc.android.chess.lichess;

import jwtc.android.chess.lichess.models.GameFull;
import jwtc.chess.board.BoardConstants;

/** Takeback controls derived only from server-confirmed game state. */
final class TakebackState {
    final boolean canRequest;
    final boolean ownOffer;
    final boolean opponentOffer;

    private TakebackState(boolean canRequest, boolean ownOffer, boolean opponentOffer) {
        this.canRequest = canRequest;
        this.ownOffer = ownOffer;
        this.opponentOffer = opponentOffer;
    }

    static TakebackState from(GameFull game, int myColor, boolean enabled) {
        if (!enabled
                || game == null
                || game.state == null
                || !"started".equals(game.state.status)) {
            return new TakebackState(false, false, false);
        }
        boolean white = myColor == BoardConstants.WHITE;
        boolean own = white ? game.state.wtakeback : game.state.btakeback;
        boolean opponent = white ? game.state.btakeback : game.state.wtakeback;
        int moves = LichessGameStateSnapshot.from(game).moves.size();
        return new TakebackState(moves >= (white ? 1 : 2) && !own && !opponent, own, opponent);
    }

    boolean visible() {
        return canRequest || ownOffer || opponentOffer;
    }
}
