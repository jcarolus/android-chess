package jwtc.android.chess.lichess.watch;

import static org.junit.Assert.*;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import org.junit.Test;

public class WatchPgnReaderTest {
    @Test
    public void separatesHeadersFromMovesAndSkipsHeartbeats() throws Exception {
        WatchPgnReader reader =
                new WatchPgnReader(
                        new StringReader(
                                "\n\n[White \"A\"]\n[Black \"B\"]\n\n1. e4 *\n\n\n"
                                        + "[White \"C\"]\n[Black \"D\"]\n\n1. d4 d5 *\n"));
        assertEquals("A", WatchGame.broadcast(reader.next()).document.tags.get("White"));
        assertEquals("C", WatchGame.broadcast(reader.next()).document.tags.get("White"));
        assertNull(reader.next());
    }

    @Test
    public void emitsAnUnfinishedGameWithoutWaitingForTheNextUpdateOrEof() throws Exception {
        String chunk = "[White \"A\"]\n[Black \"B\"]\n\n1. e4 *\n\n";
        Reader input =
                new Reader() {
                    private int index;

                    @Override
                    public int read(char[] chars, int start, int count) throws IOException {
                        if (index == chunk.length()) {
                            throw new IOException("Would block waiting for the next update");
                        }
                        chars[start] = chunk.charAt(index++);
                        return 1;
                    }

                    @Override
                    public void close() {}
                };
        assertEquals(
                1, WatchGame.broadcast(new WatchPgnReader(input).next()).document.mainLine.size());
    }

    @Test
    public void doesNotSplitInsideMultilineComment() throws Exception {
        WatchPgnReader reader =
                new WatchPgnReader(
                        new StringReader(
                                "[White \"A\"]\n[Black \"B\"]\n\n1. e4 { first\n\nsecond } e5 *\n\n"));
        assertEquals(2, WatchGame.broadcast(reader.next()).document.mainLine.size());
        assertNull(reader.next());
    }
}
