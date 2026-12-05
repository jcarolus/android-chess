package jwtc.android.chess.lichess;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import jwtc.android.chess.lichess.models.GameFull;
import jwtc.android.chess.lichess.models.GameState;
import jwtc.chess.board.BoardConstants;
import org.junit.Test;

public class TakebackStateTest {
    private GameFull game(String moves) {
        GameFull game = new GameFull();
        game.id = "game";
        game.state = new GameState();
        game.state.moves = moves;
        game.state.status = "started";
        return game;
    }

    @Test
    public void requestRequiresAtLeastOneConfirmedMoveByThePlayer() {
        GameFull game = game("");
        assertFalse(TakebackState.from(game, BoardConstants.WHITE, true).visible());
        assertFalse(TakebackState.from(game, BoardConstants.BLACK, true).visible());
        game.state.moves = "e2e4";
        assertTrue(TakebackState.from(game, BoardConstants.WHITE, true).canRequest);
        assertFalse(TakebackState.from(game, BoardConstants.BLACK, true).visible());
        game.state.moves = "e2e4 e7e5";
        assertTrue(TakebackState.from(game, BoardConstants.WHITE, true).canRequest);
        assertTrue(TakebackState.from(game, BoardConstants.BLACK, true).canRequest);
    }

    @Test
    public void incomingOfferTakesPrecedenceAndIsRelativeToPlayerColor() {
        GameFull game = game("e2e4");
        game.state.wtakeback = true;
        TakebackState white = TakebackState.from(game, BoardConstants.WHITE, true);
        assertTrue(white.ownOffer);
        assertFalse(white.canRequest);
        TakebackState black = TakebackState.from(game, BoardConstants.BLACK, true);
        assertTrue(black.opponentOffer);
        assertTrue(black.visible());
        assertFalse(black.canRequest);
        game.state.btakeback = true;
        assertTrue(TakebackState.from(game, BoardConstants.WHITE, true).opponentOffer);
    }

    @Test
    public void disabledAndFinishedGamesHideEvenPendingOffers() {
        GameFull game = game("e2e4 e7e5");
        game.state.wtakeback = true;
        assertFalse(TakebackState.from(game, BoardConstants.BLACK, false).visible());
        game.state.status = "mate";
        assertFalse(TakebackState.from(game, BoardConstants.BLACK, true).visible());
        assertFalse(TakebackState.from(null, BoardConstants.WHITE, true).visible());
    }

    @Test
    public void rollbackRecomputesEligibilityFromRemainingHistory() {
        GameFull game = game("e2e4 e7e5");
        assertTrue(TakebackState.from(game, BoardConstants.BLACK, true).canRequest);
        game.state.moves = "e2e4";
        assertFalse(TakebackState.from(game, BoardConstants.BLACK, true).visible());
        game.state.moves = "";
        assertFalse(TakebackState.from(game, BoardConstants.WHITE, true).visible());
    }
}
