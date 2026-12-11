package jwtc.android.chess.services;

import jwtc.android.chess.constants.ColorSchemes;
import jwtc.android.chess.constants.PieceSets;
import jwtc.android.chess.engine.RustBoard;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;

/** The last board Position rendered on screen, shared with Cast and Hotspot. */
public final class DisplayedPosition {
    /** Resolved square colors after custom settings and saturation have been applied. */
    public static final class BoardColors {
        public final int light;
        public final int dark;
        public final int highlight;

        BoardColors(int light, int dark, int highlight) {
            this.light = light;
            this.dark = dark;
            this.highlight = highlight;
        }
    }

    public static final class Snapshot {
        public final String fen;
        public final Variant variant;

        public final int state;
        public final int turn;
        public final int move;
        public final String moveText;
        public final int pieceSet;
        public final BoardColors colorScheme;

        Snapshot(
                String fen,
                Variant variant,
                int state,
                int turn,
                int move,
                String moveText,
                int pieceSet,
                BoardColors colorScheme) {
            this.fen = fen;
            this.variant = variant;
            this.state = state;
            this.turn = turn;
            this.move = move;
            this.moveText = moveText == null ? "" : moveText;
            this.pieceSet = pieceSet;
            this.colorScheme = colorScheme;
        }
    }

    private static volatile Snapshot current =
            new Snapshot(
                    RustBoard.START,
                    Variant.STANDARD,
                    BoardConstants.PLAY,
                    BoardConstants.WHITE,
                    0,
                    "",
                    PieceSets.MERIDA,
                    null);

    private DisplayedPosition() {}

    public static void publish(GameApi game) {
        GameApi.DisplayPosition position = game.getDisplayedPosition();
        int state = position.getState();
        if (game.hasMovePreview() && state != BoardConstants.CHECK) {
            state = BoardConstants.PLAY;
        }
        current =
                new Snapshot(
                        position.getFEN(),
                        position.variant(),
                        state,
                        position.getTurn(),
                        position.getMyMove(),
                        position.getMyMoveToString(),
                        PieceSets.selectedSet,
                        new BoardColors(
                                ColorSchemes.getLight(),
                                ColorSchemes.getDark(),
                                ColorSchemes.getHightlightColor()));
    }

    public static String currentFen() {
        return current.fen;
    }

    public static Snapshot current() {
        return current;
    }
}
