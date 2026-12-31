package jwtc.chess;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;

/**
 * Reads PGN text as UTF-8. A byte that is not valid UTF-8 is read as Windows-1252, which many older
 * PGN files use. The decoding is done here because the platform decoders disagree on where the
 * input continues after an invalid byte.
 */
public final class PgnTextReader extends Reader {
    /** The characters of bytes 0x80 to 0x9F; the other bytes equal their Unicode character. */
    private static final String WINDOWS_1252 =
            "\u20AC\uFFFD\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0160\u2039\u0152\uFFFD"
                    + "\u017D\uFFFD\uFFFD\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u02DC\u2122"
                    + "\u0161\u203A\u0153\uFFFD\u017E\u0178";

    private static final int LONGEST_CHARACTER = 4;

    private final InputStream in;
    private final byte[] bytes = new byte[8192];
    private int next;
    private int end;
    private boolean endOfInput;

    /** The second half of a surrogate pair that did not fit in the previous read, or 0. */
    private char lowSurrogate;

    public PgnTextReader(InputStream in) {
        this.in = in;
    }

    @Override
    public int read(char[] target, int offset, int length) throws IOException {
        int count = 0;
        while (count < length) {
            if (lowSurrogate != 0) {
                target[offset + count++] = lowSurrogate;
                lowSurrogate = 0;
                continue;
            }
            if (end - next < LONGEST_CHARACTER && !endOfInput) {
                if (count > 0) {
                    return count;
                }
                fill();
            }
            if (next == end) {
                return count > 0 ? count : -1;
            }
            int character = take();
            if (Character.isSupplementaryCodePoint(character)) {
                target[offset + count++] = Character.highSurrogate(character);
                lowSurrogate = Character.lowSurrogate(character);
            } else {
                target[offset + count++] = (char) character;
            }
        }
        return count;
    }

    private int take() {
        int first = bytes[next] & 0xFF;
        int size = utf8Size(first);
        if (size == 1) {
            next++;
            return first;
        }
        if (size == 0) {
            next++;
            return first < 0xA0 ? WINDOWS_1252.charAt(first - 0x80) : first;
        }
        int character = first & (0x7F >> size);
        for (int i = 1; i < size; i++) {
            character = character << 6 | bytes[next + i] & 0x3F;
        }
        next += size;
        return character;
    }

    /** The number of bytes of the UTF-8 character that starts here, or 0 when it is not valid. */
    private int utf8Size(int first) {
        if (first < 0x80) {
            return 1;
        }
        int size = first < 0xC2 || first > 0xF4 ? 0 : first < 0xE0 ? 2 : first < 0xF0 ? 3 : 4;
        if (size > end - next) {
            return 0;
        }
        for (int i = 1; i < size; i++) {
            if ((bytes[next + i] & 0xC0) != 0x80) {
                return 0;
            }
        }
        if (size > 2) {
            // Overlong forms, surrogates and values above the last code point are not valid.
            int second = bytes[next + 1] & 0xFF;
            if ((first == 0xE0 && second < 0xA0)
                    || (first == 0xED && second > 0x9F)
                    || (first == 0xF0 && second < 0x90)
                    || (first == 0xF4 && second > 0x8F)) {
                return 0;
            }
        }
        return size;
    }

    /** Reads on until a whole character is available, or the input ends. */
    private void fill() throws IOException {
        System.arraycopy(bytes, next, bytes, 0, end - next);
        end -= next;
        next = 0;
        while (end < LONGEST_CHARACTER && !endOfInput) {
            int count = in.read(bytes, end, bytes.length - end);
            if (count < 0) {
                endOfInput = true;
            } else {
                end += count;
            }
        }
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
