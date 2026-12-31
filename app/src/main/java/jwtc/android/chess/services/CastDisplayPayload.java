package jwtc.android.chess.services;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.Locale;
import jwtc.android.chess.constants.PieceSets;
import jwtc.chess.Move;
import jwtc.chess.Pos;
import jwtc.chess.board.BoardConstants;

/** Serializes one complete displayed Position for the Cast receiver's text channel. */
public final class CastDisplayPayload {
    private CastDisplayPayload() {}

    public static String encode(DisplayedPosition.Snapshot position) {
        JsonObject payload = new JsonObject();
        payload.addProperty("FEN", position.fen);
        payload.addProperty("pieceSet", pieceSetName(position.pieceSet));
        if (position.colorScheme != null) {
            JsonObject colors = new JsonObject();
            colors.addProperty("light", cssColor(position.colorScheme.light));
            colors.addProperty("dark", cssColor(position.colorScheme.dark));
            colors.addProperty("highlight", cssColor(position.colorScheme.highlight));
            payload.add("colorScheme", colors);
        } else {
            payload.add("colorScheme", JsonNull.INSTANCE);
        }
        if (position.move != 0 && Move.getFrom(position.move) != Move.getTo(position.move)) {
            JsonObject move = new JsonObject();
            move.addProperty("from", Pos.toString(Move.getFrom(position.move)));
            move.addProperty("to", Pos.toString(Move.getTo(position.move)));
            move.addProperty("text", position.moveText);
            payload.add("lastMove", move);
        } else {
            payload.add("lastMove", JsonNull.INSTANCE);
        }
        payload.add("gameState", gameState(position.state, position.turn));
        return payload.toString();
    }

    private static String cssColor(int argb) {
        int alpha = (argb >>> 24) & 0xff;
        int rgb = argb & 0xffffff;
        return alpha == 0xff
                ? String.format(Locale.ROOT, "#%06x", rgb)
                : String.format(Locale.ROOT, "#%06x%02x", rgb, alpha);
    }

    private static String pieceSetName(int pieceSet) {
        switch (pieceSet) {
            case PieceSets.ALPHA:
                return "alpha";
            case PieceSets.LEIPZIG:
                return "leipzig";
            case PieceSets.CALIFORNIA:
                return "california";
            case PieceSets.COMPANION:
                return "companion";
            case PieceSets.CHESSNUT:
                return "chessnut";
            case PieceSets.KOSAL:
                return "kosal";
            case PieceSets.STAUNTY:
                return "staunty";
            case PieceSets.ELISA:
                return "elisa";
            case PieceSets.SHAPES:
                return "shapes";
            case PieceSets.FIRI:
                return "firi";
            case PieceSets.KIWEN_SUWI:
                return "kiwen-suwi";
            case PieceSets.SPATIAL:
                return "spatial";
            case PieceSets.CELTIC:
                return "celtic";
            default:
                return "merida";
        }
    }

    private static JsonObject gameState(int state, int turn) {
        switch (state) {
            case BoardConstants.CHECK:
                return state("check", "side", turn);
            case BoardConstants.MATE:
                return state("checkmate", "winner", opposite(turn));
            case BoardConstants.HILL_WIN:
                return state("hillWin", "winner", opposite(turn));
            case BoardConstants.DUCK_STALEMATE_WIN:
                return state("duckStalemateWin", "winner", turn);
            case BoardConstants.WHITE_RESIGNED:
                return state("resigned", "winner", BoardConstants.BLACK);
            case BoardConstants.BLACK_RESIGNED:
                return state("resigned", "winner", BoardConstants.WHITE);
            case BoardConstants.WHITE_FORFEIT_TIME:
                return state("timeout", "winner", BoardConstants.BLACK);
            case BoardConstants.BLACK_FORFEIT_TIME:
                return state("timeout", "winner", BoardConstants.WHITE);
            case BoardConstants.DRAW_50:
                return state("draw50", null, turn);
            case BoardConstants.DRAW_MATERIAL:
            case BoardConstants.DRAW_REPEAT:
            case BoardConstants.DRAW_AGREEMENT:
            case BoardConstants.STALEMATE:
                return state("draw", null, turn);
            default:
                return state("ongoing", null, turn);
        }
    }

    private static JsonObject state(String status, String sideProperty, int color) {
        JsonObject state = new JsonObject();
        state.addProperty("status", status);
        if (sideProperty != null) {
            state.addProperty(sideProperty, color == BoardConstants.WHITE ? "white" : "black");
        }
        return state;
    }

    private static int opposite(int color) {
        return color == BoardConstants.WHITE ? BoardConstants.BLACK : BoardConstants.WHITE;
    }
}
