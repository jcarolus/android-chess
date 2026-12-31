package jwtc.android.chess.lichess;

import jwtc.android.chess.R;
import jwtc.chess.board.BoardConstants;

/** What to tell the user about the status of a Lichess game. */
final class LichessGameResult {
    /** The string that describes the status, or 0 while the game is in progress. */
    final int message;

    /** The string that names the winning color, or 0 when there is no need to name a winner. */
    final int winner;

    private LichessGameResult(int message, int winner) {
        this.message = message;
        this.winner = winner;
    }

    /**
     * @param winner "white", "black" or null, as the API sends it
     * @param boardState the state of the final Position, which tells why a draw was a draw
     */
    static LichessGameResult of(String status, String winner, int boardState) {
        if (status == null || "started".equals(status)) {
            return new LichessGameResult(0, 0);
        }
        boolean whiteWon = "white".equals(winner);
        boolean blackWon = "black".equals(winner);
        int winningColor =
                whiteWon
                        ? R.string.lichess_create_challenge_color_white
                        : blackWon ? R.string.lichess_create_challenge_color_black : 0;
        switch (status) {
            case "created":
                return new LichessGameResult(R.string.lichess_game_state_created, 0);
            case "aborted":
                return new LichessGameResult(R.string.lichess_game_state_aborted, 0);
            case "mate":
                return new LichessGameResult(R.string.lichess_game_state_mate, winningColor);
            case "resign":
            case "cheat":
            case "noStart":
                // Naming the loser is enough, and is what the board announces as well.
                return whiteWon || blackWon
                        ? new LichessGameResult(
                                whiteWon
                                        ? R.string.black_player_resigned
                                        : R.string.white_player_resigned,
                                0)
                        : new LichessGameResult(R.string.lichess_game_state_resigned, 0);
            case "timeout":
            case "outoftime":
                return whiteWon || blackWon
                        ? new LichessGameResult(
                                whiteWon
                                        ? R.string.black_player_forfeits_on_time
                                        : R.string.white_player_forfeits_on_time,
                                0)
                        : new LichessGameResult(R.string.hotspot_result_draw, 0);
            case "stalemate":
                return new LichessGameResult(R.string.hotspot_result_stalemate, 0);
            case "insufficientMaterialClaim":
                return new LichessGameResult(R.string.hotspot_result_insufficient_material, 0);
            case "draw":
                return new LichessGameResult(draw(boardState), 0);
            default:
                // Includes unknownFinish and variantEnd.
                return new LichessGameResult(R.string.hotspot_result_game_over, winningColor);
        }
    }

    private static int draw(int boardState) {
        switch (boardState) {
            case BoardConstants.DRAW_REPEAT:
                return R.string.hotspot_result_repetition;
            case BoardConstants.DRAW_50:
                return R.string.hotspot_result_fifty_moves;
            case BoardConstants.DRAW_MATERIAL:
                return R.string.hotspot_result_insufficient_material;
            case BoardConstants.STALEMATE:
                return R.string.hotspot_result_stalemate;
            default:
                return R.string.players_agreed_draw;
        }
    }
}
