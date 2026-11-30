package jwtc.android.chess.services;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class ClockSpeechTest {
    @Test
    public void roundsUpWithoutLosingMinuteAndHourBoundaries() {
        assertArrayEquals(new long[] {0, 0, 1}, ClockSpeech.durationParts(1));
        assertArrayEquals(new long[] {0, 1, 0}, ClockSpeech.durationParts(59999));
        assertArrayEquals(new long[] {0, 1, 1}, ClockSpeech.durationParts(60001));
        assertArrayEquals(new long[] {1, 0, 0}, ClockSpeech.durationParts(3599999));
        assertArrayEquals(new long[] {1, 2, 3}, ClockSpeech.durationParts(3723000));
    }

    @Test
    public void clampsExpiredClocksAndHandlesLargeDurations() {
        assertArrayEquals(new long[] {0, 0, 0}, ClockSpeech.durationParts(0));
        assertArrayEquals(new long[] {0, 0, 0}, ClockSpeech.durationParts(-1));
        long seconds = Long.MAX_VALUE / 1000 + 1;
        assertArrayEquals(
                new long[] {seconds / 3600, seconds / 60 % 60, seconds % 60},
                ClockSpeech.durationParts(Long.MAX_VALUE));
    }
}
