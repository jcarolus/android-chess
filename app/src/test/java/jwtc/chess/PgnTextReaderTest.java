package jwtc.chess;

import static org.junit.Assert.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class PgnTextReaderTest {
    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");
    private static final String WESTERN = "Tidskrift för Schack – 1º Premio, “Olé” Müller €\n";
    private static final String WORLD = "Đorđević, 李小龙, Каспаров, 😀 é\n";

    /** Returns at most {@code step} bytes per read, to put characters across two reads. */
    private static String read(byte[] bytes, int step) throws IOException {
        InputStream in =
                new ByteArrayInputStream(bytes) {
                    @Override
                    public synchronized int read(byte[] buffer, int offset, int length) {
                        return super.read(buffer, offset, Math.min(length, step));
                    }
                };
        StringBuilder text = new StringBuilder();
        try (PgnTextReader reader = new PgnTextReader(in)) {
            char[] buffer = new char[7];
            for (int count; (count = reader.read(buffer, 0, buffer.length)) != -1; ) {
                text.append(buffer, 0, count);
            }
        }
        return text.toString();
    }

    private static void assertReads(String expected, byte[] bytes) throws IOException {
        for (int step : new int[] {1, 2, 3, 8192}) {
            assertEquals(expected, read(bytes, step));
        }
    }

    @Test
    public void readsUtf8() throws IOException {
        String text = "\uFEFF" + WORLD + WESTERN;
        assertReads(text, text.getBytes(StandardCharsets.UTF_8));
        assertReads("", new byte[0]);
    }

    @Test
    public void readsWindows1252() throws IOException {
        assertReads(WESTERN, WESTERN.getBytes(WINDOWS_1252));
        assertReads("é", "é".getBytes(WINDOWS_1252));
    }

    @Test
    public void readsBothInOneFile() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(WORLD.getBytes(StandardCharsets.UTF_8));
        bytes.write(WESTERN.getBytes(WINDOWS_1252));
        bytes.write(WORLD.getBytes(StandardCharsets.UTF_8));
        assertReads(WORLD + WESTERN + WORLD, bytes.toByteArray());
    }

    @Test
    public void aUtf8CharacterCutOffAtTheEndDoesNotHideTheText() throws IOException {
        assertReads(
                "1. e4 â‚", new byte[] {'1', '.', ' ', 'e', '4', ' ', (byte) 0xE2, (byte) 0x82});
    }

    @Test
    public void textLongerThanTheBuffersIsReadWhole() throws IOException {
        StringBuilder text = new StringBuilder("x");
        for (int i = 0; i < 3000; i++) {
            text.append("😀é").append(i);
        }
        String all = text.toString();
        assertEquals(all, read(all.getBytes(StandardCharsets.UTF_8), 8192));
        String western = all.replace("😀", "ö");
        assertEquals(western, read(western.getBytes(WINDOWS_1252), 8192));
    }
}
