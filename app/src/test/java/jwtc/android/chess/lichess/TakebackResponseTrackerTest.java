package jwtc.android.chess.lichess;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import jwtc.android.chess.lichess.models.GameFull;
import jwtc.android.chess.lichess.models.GameState;
import jwtc.chess.board.BoardConstants;
import org.junit.Test;

public class TakebackResponseTrackerTest {
    private final TakebackResponseTracker tracker = new TakebackResponseTracker();
    private final GameFull game = new GameFull();

    public TakebackResponseTrackerTest() {
        game.id = "game";
        game.state = new GameState();
        game.state.moves = "e2e4 e7e5";
        game.state.status = "started";
    }

    private void update() {
        tracker.update(game, BoardConstants.WHITE, true, false);
    }

    private void decline() {
        game.state.wtakeback = true;
        update();
        game.state.wtakeback = false;
        update();
    }

    private void accept() {
        game.state.moves = "e2e4 e7e5";
        game.state.wtakeback = true;
        update();
        game.state.wtakeback = false;
        game.state.moves = "";
        update();
    }

    @Test
    public void declinePersistsAcrossClockUpdatesUntilNextMove() {
        decline();
        assertTrue(tracker.isDeclined());
        update();
        assertTrue(tracker.isDeclined());
        game.state.moves += " g1f3";
        update();
        assertFalse(tracker.isDeclined());
    }

    @Test
    public void acceptedTakebackIsNotADecline() {
        game.state.wtakeback = true;
        update();
        game.state.wtakeback = false;
        game.state.moves = "e2e4";
        update();
        assertFalse(tracker.isDeclined());
        assertTrue(tracker.isAccepted());
    }

    @Test
    public void acceptanceAtStartingPositionPersistsUntilNextMove() {
        accept();
        assertTrue(tracker.isAccepted());
        assertFalse(tracker.isDeclined());
        update();
        assertTrue(tracker.isAccepted());
        game.state.moves = "d2d4";
        update();
        assertFalse(tracker.isAccepted());
    }

    @Test
    public void blackPlayersAcceptedOfferIsTracked() {
        game.state.btakeback = true;
        tracker.update(game, BoardConstants.BLACK, true, false);
        game.state.btakeback = false;
        game.state.moves = "e2e4";
        tracker.update(game, BoardConstants.BLACK, true, false);
        assertTrue(tracker.isAccepted());
    }

    @Test
    public void acceptingIncomingOfferDoesNotAnnounceOpponentAcceptance() {
        game.state.btakeback = true;
        update();
        game.state.btakeback = false;
        game.state.moves = "";
        update();
        assertFalse(tracker.isAccepted());
    }

    @Test
    public void reconnectAndAnotherGameDoNotInferAcceptance() {
        game.state.wtakeback = true;
        update();
        game.state.wtakeback = false;
        game.state.moves = "e2e4";
        tracker.update(game, BoardConstants.WHITE, true, true);
        assertFalse(tracker.isAccepted());
        game.state.wtakeback = true;
        update();
        game.state.wtakeback = false;
        game.state.moves = "";
        game.id = "another";
        update();
        assertFalse(tracker.isAccepted());
    }

    @Test
    public void newRequestsClearAcceptance() {
        accept();
        tracker.clearResponse();
        update();
        assertFalse(tracker.isAccepted());
        accept();
        game.state.wtakeback = true;
        update();
        assertFalse(tracker.isAccepted());
    }

    @Test
    public void disablingTakebacksAndFinishingGameClearAcceptance() {
        accept();
        tracker.update(game, BoardConstants.WHITE, false, false);
        assertFalse(tracker.isAccepted());
        accept();
        game.state.status = "resign";
        update();
        assertFalse(tracker.isAccepted());
    }

    @Test
    public void reconnectDoesNotInferADeclineFromAMissingOffer() {
        game.state.wtakeback = true;
        update();
        game.state.wtakeback = false;
        tracker.update(game, BoardConstants.WHITE, true, true);
        update();
        assertFalse(tracker.isDeclined());
    }

    @Test
    public void blackPlayersOutgoingOfferIsTracked() {
        game.state.btakeback = true;
        tracker.update(game, BoardConstants.BLACK, true, false);
        game.state.btakeback = false;
        tracker.update(game, BoardConstants.BLACK, true, false);
        assertTrue(tracker.isDeclined());
    }

    @Test
    public void decliningIncomingOfferIsNotAnOutgoingDecline() {
        game.state.btakeback = true;
        update();
        game.state.btakeback = false;
        update();
        assertFalse(tracker.isDeclined());
    }

    @Test
    public void newRequestsClearPreviousDecline() {
        decline();
        tracker.clearResponse();
        update();
        assertFalse(tracker.isDeclined());
        decline();
        game.state.wtakeback = true;
        update();
        assertFalse(tracker.isDeclined());
        game.state.wtakeback = false;
        update();
        game.state.btakeback = true;
        update();
        assertFalse(tracker.isDeclined());
    }

    @Test
    public void finishingGameDoesNotAnnounceADecline() {
        game.state.wtakeback = true;
        update();
        game.state.wtakeback = false;
        game.state.status = "resign";
        update();
        assertFalse(tracker.isDeclined());
    }

    @Test
    public void anotherGameWithSameMovesDoesNotInheritDecline() {
        decline();
        game.id = "another";
        update();
        assertFalse(tracker.isDeclined());
    }

    @Test
    public void disablingTakebacksAndResettingClearDecline() {
        decline();
        tracker.update(game, BoardConstants.WHITE, false, false);
        update();
        assertFalse(tracker.isDeclined());
        decline();
        tracker.reset();
        update();
        assertFalse(tracker.isDeclined());
    }
}
