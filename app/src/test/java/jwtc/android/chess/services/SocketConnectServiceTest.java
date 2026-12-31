package jwtc.android.chess.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import java.io.IOException;
import java.io.StringReader;
import org.junit.Test;

public class SocketConnectServiceTest {
    private static final String LONGEST = "x".repeat(SocketConnectService.MAX_LINE_LENGTH);

    @Test
    public void linesAreReadOneByOne() throws Exception {
        StringReader reader = new StringReader("first\n\nJos\u00e9\nunfinished");
        assertEquals("first", SocketConnectService.readLine(reader));
        assertEquals("", SocketConnectService.readLine(reader));
        assertEquals("Jos\u00e9", SocketConnectService.readLine(reader));
        assertEquals("unfinished", SocketConnectService.readLine(reader));
        assertNull(SocketConnectService.readLine(reader));
    }

    @Test
    public void aLineOfTheMaximumLengthIsAccepted() throws Exception {
        StringReader reader = new StringReader(LONGEST + "\nnext");
        assertEquals(LONGEST, SocketConnectService.readLine(reader));
        assertEquals("next", SocketConnectService.readLine(reader));
    }

    @Test
    public void aLongerLineIsRefusedWithoutReadingItsEnd() {
        assertThrows(
                IOException.class,
                () -> SocketConnectService.readLine(new StringReader(LONGEST + "x")));
    }
}
