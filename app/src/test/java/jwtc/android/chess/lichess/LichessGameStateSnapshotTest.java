package jwtc.android.chess.lichess;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import jwtc.android.chess.lichess.models.GameFull;
import jwtc.android.chess.lichess.models.GameState;
import jwtc.chess.board.BoardConstants;
import org.junit.Test;

public class LichessGameStateSnapshotTest {
    private static int finalState(String status, String winner) {
        GameFull game = new GameFull();
        game.id = "game";
        game.state = new GameState();
        game.state.status = status;
        game.state.winner = winner;
        return LichessGameStateSnapshot.from(game).finalState();
    }

    @Test
    public void resignationRecordsTheLoser() {
        assertEquals(BoardConstants.BLACK_RESIGNED, finalState("resign", "white"));
        assertEquals(BoardConstants.WHITE_RESIGNED, finalState("resign", "black"));
    }

    @Test
    public void cheatingAndNotStartingRecordResignationOfTheLoser() {
        for (String status : new String[] {"cheat", "noStart"}) {
            assertEquals(BoardConstants.BLACK_RESIGNED, finalState(status, "white"));
            assertEquals(BoardConstants.WHITE_RESIGNED, finalState(status, "black"));
        }
    }

    @Test
    public void cheatingAndNotStartingNeedAKnownWinnerToRecordResignation() {
        for (String status : new String[] {"cheat", "noStart"}) {
            assertEquals(-1, finalState(status, null));
            assertEquals(-1, finalState(status, "unknown"));
        }
    }

    @Test
    public void cheatingAndNotStartingAnnounceTheLoserOnlyOnce() {
        LichessGameStateSnapshot previous =
                LichessGameStateSnapshot.from(game("a", "e2e4", "started"));
        for (String status : new String[] {"cheat", "noStart"}) {
            for (String winner : new String[] {"white", "black"}) {
                GameFull finished = game("a", "e2e4", status);
                finished.state.winner = winner;
                LichessGameStateSnapshot current = LichessGameStateSnapshot.from(finished);
                int loser = "white".equals(winner) ? BoardConstants.BLACK : BoardConstants.WHITE;
                assertEquals(loser, current.transitionFrom(previous).resignedColor);
                assertEquals(-1, current.transitionFrom(current).resignedColor);
                assertEquals(-1, current.transitionFrom(null).resignedColor);
            }
        }
    }

    @Test
    public void timeForfeitRecordsTheLoser() {
        for (String status : new String[] {"outoftime", "timeout"}) {
            assertEquals(BoardConstants.BLACK_FORFEIT_TIME, finalState(status, "white"));
            assertEquals(BoardConstants.WHITE_FORFEIT_TIME, finalState(status, "black"));
        }
    }

    @Test
    public void serverDrawRecordsADrawIncludingFlagFallWithoutWinner() {
        assertEquals(BoardConstants.DRAW_AGREEMENT, finalState("draw", null));
        assertEquals(BoardConstants.DRAW_AGREEMENT, finalState("outoftime", null));
    }

    @Test
    public void inProgressOrBoardDecidedGamesHaveNoExternalFinalState() {
        assertEquals(-1, finalState("started", null));
        assertEquals(-1, finalState("mate", "white"));
        assertEquals(-1, finalState("stalemate", null));
        assertEquals(-1, finalState("aborted", null));
        assertEquals(-1, finalState("resign", null));
    }

    private static GameFull game(String id, String moves, String status) {
        GameFull game = new GameFull();
        game.id = id;
        game.state = new GameState();
        game.state.moves = moves;
        game.state.status = status;
        return game;
    }

    @Test
    public void confirmationSurvivesClockAndDrawOfferUpdatesToTheSamePosition() {
        GameFull original = game("a", "e2e4 e7e5", "started");
        LichessGameStateSnapshot baseline = LichessGameStateSnapshot.from(original);
        GameFull update = game("a", "  e2e4   e7e5  ", "started");
        update.state.wtime = 1234;
        update.state.bdraw = true;
        assertTrue(LichessGameStateSnapshot.from(update).samePositionAs(baseline));
        assertTrue(LichessGameStateSnapshot.from(update).isStarted());
    }

    @Test
    public void acceptedTakebackIsAHistoryChangeRatherThanANewMove() {
        LichessGameStateSnapshot previous =
                LichessGameStateSnapshot.from(game("a", "e2e4 e7e5", "started"));
        LichessGameStateSnapshot current =
                LichessGameStateSnapshot.from(game("a", "e2e4", "started"));
        LichessGameStateSnapshot.Transition transition = current.transitionFrom(previous);
        assertTrue(transition.historyPositionChanged);
        assertFalse(transition.moveApplied);
        assertFalse(transition.gameLoaded);
    }

    @Test
    public void replayingAMoveAfterTakebackIsANewMove() {
        for (String remainingMoves : new String[] {"", "e2e4"}) {
            LichessGameStateSnapshot beforeTakeback =
                    LichessGameStateSnapshot.from(game("a", "e2e4 e7e5", "started"));
            LichessGameStateSnapshot afterTakeback =
                    LichessGameStateSnapshot.from(game("a", remainingMoves, "started"));
            LichessGameStateSnapshot.Transition takeback =
                    afterTakeback.transitionFrom(beforeTakeback);
            assertTrue(takeback.historyPositionChanged);
            assertFalse(takeback.moveApplied);

            String nextMoves = remainingMoves.isEmpty() ? "e2e4" : "e2e4 e7e5";
            LichessGameStateSnapshot nextMove =
                    LichessGameStateSnapshot.from(game("a", nextMoves, "started"));
            LichessGameStateSnapshot.Transition played = nextMove.transitionFrom(afterTakeback);
            assertTrue(played.moveApplied);
            assertFalse(played.historyPositionChanged);
            assertFalse(played.gameLoaded);
        }
    }

    @Test
    public void confirmationIsBoundToTheGameAndEntireMoveHistory() {
        LichessGameStateSnapshot baseline =
                LichessGameStateSnapshot.from(game("a", "e2e4 e7e5", "started"));
        for (GameFull update :
                new GameFull[] {
                    game("b", "e2e4 e7e5", "started"),
                    game("a", "e2e4 e7e5 g1f3", "started"),
                    game("a", "e2e4", "started"),
                    game("a", "d2d4 d7d5", "started")
                }) {
            assertFalse(LichessGameStateSnapshot.from(update).samePositionAs(baseline));
        }
        assertFalse(baseline.samePositionAs(null));
        GameFull finished = game("a", "e2e4 e7e5", "aborted");
        assertTrue(LichessGameStateSnapshot.from(finished).samePositionAs(baseline));
        assertFalse(LichessGameStateSnapshot.from(finished).isStarted());
    }
}
