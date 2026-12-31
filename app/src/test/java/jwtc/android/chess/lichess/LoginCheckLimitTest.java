package jwtc.android.chess.lichess;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LoginCheckLimitTest {
    private final LoginCheckLimit limit = new LoginCheckLimit();

    @Test
    public void loginIsCheckedAtMostOnceAMinute() {
        assertTrue(limit.tryStart(1000));
        assertFalse(limit.tryStart(1000));
        assertFalse(limit.tryStart(60999));
        assertTrue(limit.tryStart(61000));
        assertFalse(limit.tryStart(61001));
    }

    @Test
    public void newLoginMayBeCheckedAtOnce() {
        assertTrue(limit.tryStart(0));
        limit.reset();
        assertTrue(limit.tryStart(1));
    }
}
