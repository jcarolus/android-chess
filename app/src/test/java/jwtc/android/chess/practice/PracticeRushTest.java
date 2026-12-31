package jwtc.android.chess.practice;

import static org.junit.Assert.*;

import org.junit.Test;

public class PracticeRushTest {
    @Test
    public void countdownStartsOnlyWhenFirstPositionIsReady() {
        PracticeRush rush = new PracticeRush();
        assertEquals(300000, rush.remaining(50000));
        assertFalse(rush.expire(50000));
        rush.start(60000);
        rush.start(90000);
        assertEquals(360000, rush.deadline());
        assertEquals(270000, rush.remaining(90000));
    }

    @Test
    public void thirdMistakeEndsRunAndStopsFurtherScoring() {
        PracticeRush rush = new PracticeRush();
        rush.start(1000);
        rush.solved(2000);
        rush.mistake(3000);
        rush.mistake(4000);
        assertNull(rush.finish());
        rush.mistake(5000);
        rush.solved(6000);
        rush.mistake(7000);
        assertEquals(PracticeRush.Finish.MISTAKES, rush.finish());
        assertEquals(1, rush.solved());
        assertEquals(3, rush.mistakes());
    }

    @Test
    public void deadlineWinsOverMoveJudgedAtOrAfterExpiry() {
        PracticeRush rush = new PracticeRush();
        rush.start(1000);
        rush.solved(300999);
        rush.solved(301000);
        rush.mistake(301001);
        rush.collectionCompleted(301001);
        assertEquals(PracticeRush.Finish.TIME, rush.finish());
        assertEquals(1, rush.solved());
        assertEquals(0, rush.mistakes());
        assertEquals(0, rush.remaining(400000));
    }

    @Test
    public void restoredRunKeepsDeadlineAndCountsBackgroundTime() {
        PracticeRush rush = new PracticeRush(301000, 12, 2, null);
        rush.start(200000);
        assertEquals(101000, rush.remaining(200000));
        assertTrue(rush.expire(301001));
        assertEquals(12, rush.solved());
        assertEquals(2, rush.mistakes());
    }

    @Test
    public void collectionCanFinishEarlyAndRestoredResultStaysFinished() {
        PracticeRush rush = new PracticeRush();
        rush.start(1000);
        rush.solved(2000);
        rush.collectionCompleted(3000);
        PracticeRush restored =
                new PracticeRush(rush.deadline(), rush.solved(), rush.mistakes(), rush.finish());
        restored.solved(4000);
        restored.expire(400000);
        assertEquals(PracticeRush.Finish.COLLECTION, restored.finish());
        assertEquals(1, restored.solved());
    }
}
