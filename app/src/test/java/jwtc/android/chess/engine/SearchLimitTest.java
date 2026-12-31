package jwtc.android.chess.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

public class SearchLimitTest {
    @Test
    public void limitsAreEqualWhenKindAndAmountMatch() {
        assertEquals(SearchLimit.millis(1000), SearchLimit.millis(1000));
        assertEquals(SearchLimit.millis(1000).hashCode(), SearchLimit.millis(1000).hashCode());
        assertEquals(SearchLimit.ply(4), SearchLimit.ply(4));
        assertEquals(SearchLimit.ply(4).hashCode(), SearchLimit.ply(4).hashCode());
    }

    @Test
    public void limitsDifferByKindOrAmount() {
        assertNotEquals(SearchLimit.millis(1000), SearchLimit.millis(2000));
        assertNotEquals(SearchLimit.ply(4), SearchLimit.ply(5));
        assertNotEquals(SearchLimit.ply(4), SearchLimit.millis(4));
    }
}
