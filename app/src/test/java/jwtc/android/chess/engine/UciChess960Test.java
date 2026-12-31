package jwtc.android.chess.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import org.junit.Test;

public class UciChess960Test {
    private static final String FEN = "4k3/8/8/8/8/8/8/R4RK1 b - - 1 1";
    private static final String WITH_MOVES =
            "position fen 4k3/8/8/8/8/8/8/R4K1R w HA - 0 1 moves f1h1";

    @Test
    public void theSettingFollowsTheVariantAndIsSentOnlyWhenItChanges() {
        UciChess960 option = new UciChess960();
        option.accept("option name UCI_Chess960 type check default false");

        assertTrue(option.configure(false).isEmpty());
        assertEquals(
                Collections.singletonList("setoption name UCI_Chess960 value true"),
                option.configure(true));
        assertTrue(option.configure(true).isEmpty());
        assertEquals(
                Collections.singletonList("setoption name UCI_Chess960 value false"),
                option.configure(false));
        assertEquals(WITH_MOVES, option.positionCommand(true, FEN, WITH_MOVES));
    }

    @Test
    public void aDefaultOfTrueIsTurnedOffForOtherVariants() {
        UciChess960 option = new UciChess960();
        option.accept("  option  name UCI_Chess960 type check default true ");
        assertEquals(
                Collections.singletonList("setoption name UCI_Chess960 value false"),
                option.configure(false));
    }

    @Test
    public void anEngineWithoutTheSettingGetsOnlyTheCurrentPosition() {
        UciChess960 option = new UciChess960();
        option.accept("option name UCI_Elo type spin default 1500 min 1320 max 3190");

        assertFalse(option.supported());
        assertTrue(option.configure(true).isEmpty());
        assertEquals("position fen " + FEN, option.positionCommand(true, FEN, WITH_MOVES));
        assertEquals(WITH_MOVES, option.positionCommand(false, FEN, WITH_MOVES));
    }
}
