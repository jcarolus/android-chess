package jwtc.android.chess.engine;

import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Chess 960 setting an engine offers during the UCI handshake. Only with the setting on, an
 * engine reads and writes castling as the king moving onto its own rook.
 */
final class UciChess960 {
    private static final Pattern OPTION =
            Pattern.compile("option name UCI_Chess960 type check default (true|false)");

    /** The value in use, or null when the engine does not offer the setting. */
    private Boolean value;

    void accept(String line) {
        Matcher option = OPTION.matcher(line.trim().replaceAll("\\s+", " "));
        if (option.matches()) {
            value = Boolean.valueOf(option.group(1));
        }
    }

    boolean supported() {
        return value != null;
    }

    /** Commands needed before the next search. */
    List<String> configure(boolean chess960) {
        if (value == null || value == chess960) {
            return Collections.emptyList();
        }
        value = chess960;
        return Collections.singletonList("setoption name UCI_Chess960 value " + chess960);
    }

    /**
     * An engine without the setting stops reading at the first castling move and would search an
     * earlier position, so it only gets the current one.
     */
    String positionCommand(boolean chess960, String fen, String commandWithMoves) {
        return chess960 && !supported() ? "position fen " + fen : commandWithMoves;
    }
}
