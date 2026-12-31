package jwtc.android.chess.lichess;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import jwtc.android.chess.R;
import jwtc.chess.board.BoardConstants;
import org.junit.Test;

public class LichessGameResultTest {
    private static void assertResult(String status, String winner, int message, int winningColor) {
        LichessGameResult result = LichessGameResult.of(status, winner, BoardConstants.PLAY);
        assertEquals(status, message, result.message);
        assertEquals(status, winningColor, result.winner);
    }

    @Test
    public void aGameInProgressHasNoMessage() {
        assertResult("started", null, 0, 0);
        assertResult(null, null, 0, 0);
    }

    @Test
    public void everyFinishedStatusHasAMessage() {
        for (String status :
                new String[] {
                    "aborted",
                    "mate",
                    "resign",
                    "stalemate",
                    "timeout",
                    "draw",
                    "outoftime",
                    "cheat",
                    "noStart",
                    "unknownFinish",
                    "insufficientMaterialClaim",
                    "variantEnd",
                    "aStatusAddedLater"
                }) {
            for (String winner : new String[] {null, "white", "black"}) {
                assertNotEquals(
                        status,
                        0,
                        LichessGameResult.of(status, winner, BoardConstants.PLAY).message);
            }
        }
    }

    @Test
    public void lossesNameTheLoser() {
        for (String status : new String[] {"resign", "cheat", "noStart"}) {
            assertResult(status, "white", R.string.black_player_resigned, 0);
            assertResult(status, "black", R.string.white_player_resigned, 0);
        }
        for (String status : new String[] {"timeout", "outoftime"}) {
            assertResult(status, "white", R.string.black_player_forfeits_on_time, 0);
            assertResult(status, "black", R.string.white_player_forfeits_on_time, 0);
        }
    }

    @Test
    public void otherWinsNameTheWinner() {
        int white = R.string.lichess_create_challenge_color_white;
        int black = R.string.lichess_create_challenge_color_black;
        assertResult("mate", "white", R.string.lichess_game_state_mate, white);
        assertResult("mate", "black", R.string.lichess_game_state_mate, black);
        assertResult("unknownFinish", "white", R.string.hotspot_result_game_over, white);
        assertResult("unknownFinish", "black", R.string.hotspot_result_game_over, black);
    }

    @Test
    public void forfeitsWithoutAKnownWinnerUseAGenericResignationMessage() {
        for (String status : new String[] {"cheat", "noStart"}) {
            assertResult(status, null, R.string.lichess_game_state_resigned, 0);
        }
    }

    @Test
    public void runningOutOfTimeAgainstTooLittleMaterialIsADraw() {
        assertResult("outoftime", null, R.string.hotspot_result_draw, 0);
    }

    @Test
    public void aDrawIsExplainedByTheFinalPosition() {
        assertDraw(BoardConstants.PLAY, R.string.players_agreed_draw);
        assertDraw(BoardConstants.CHECK, R.string.players_agreed_draw);
        assertDraw(BoardConstants.DRAW_REPEAT, R.string.hotspot_result_repetition);
        assertDraw(BoardConstants.DRAW_50, R.string.hotspot_result_fifty_moves);
        assertDraw(BoardConstants.DRAW_MATERIAL, R.string.hotspot_result_insufficient_material);
    }

    private static void assertDraw(int boardState, int message) {
        assertEquals(message, LichessGameResult.of("draw", null, boardState).message);
    }
}
