package jwtc.android.chess.lichess.watch;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import jwtc.chess.Pgn;

/** Lichess separates complete streaming PGNs with blank lines, including unfinished games. */
public final class WatchPgnReader {
    private final BufferedReader reader;

    public WatchPgnReader(Reader reader) {
        this.reader = new BufferedReader(reader);
    }

    public String next() throws IOException {
        StringBuilder pgn = new StringBuilder();
        boolean moves = false;
        int commentDepth = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() && moves && commentDepth == 0) {
                return pgn.toString();
            }
            if (trimmed.isEmpty() && pgn.length() == 0) {
                continue;
            }
            if (!trimmed.isEmpty() && !trimmed.startsWith("[")) {
                moves = true;
            }
            if (moves) {
                for (char c : line.toCharArray()) {
                    if (c == '{') {
                        commentDepth++;
                    } else if (c == '}') {
                        commentDepth = Math.max(0, commentDepth - 1);
                    }
                }
            }
            pgn.append(line).append('\n');
            if (pgn.length() > Pgn.MAX_GAME_SIZE) {
                throw new IOException("Broadcast PGN exceeds the game size limit");
            }
        }
        return pgn.length() == 0 ? null : pgn.toString();
    }
}
