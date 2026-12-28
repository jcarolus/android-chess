package jwtc.android.chess.services;

import android.content.res.Resources;
import android.icu.text.MeasureFormat;
import android.icu.util.Measure;
import android.icu.util.MeasureUnit;
import java.util.ArrayList;
import java.util.List;
import jwtc.android.chess.R;
import jwtc.chess.board.BoardConstants;

public final class ClockSpeech {
    private ClockSpeech() {}

    public static String describe(Resources resources, LocalClockApi clock, Integer myColor) {
        if (clock == null) {
            return resources.getString(R.string.clock_unavailable);
        }
        String white = duration(resources, clock.getWhiteRemaining());
        String black = duration(resources, clock.getBlackRemaining());
        if (myColor == null) {
            return resources.getString(R.string.clock_colors, white, black);
        }
        return resources.getString(
                R.string.clock_players,
                myColor == BoardConstants.WHITE ? white : black,
                myColor == BoardConstants.WHITE ? black : white);
    }

    /** The remaining time of one player in words. */
    public static String describeRemaining(Resources resources, LocalClockApi clock, int color) {
        if (clock == null) {
            return resources.getString(R.string.clock_unavailable);
        }
        return duration(
                resources,
                color == BoardConstants.WHITE
                        ? clock.getWhiteRemaining()
                        : clock.getBlackRemaining());
    }

    static long[] durationParts(long millis) {
        long seconds = Math.max(0, millis) / 1000 + (millis > 0 && millis % 1000 != 0 ? 1 : 0);
        return new long[] {seconds / 3600, seconds / 60 % 60, seconds % 60};
    }

    private static String duration(Resources resources, long millis) {
        long[] parts = durationParts(millis);
        MeasureUnit[] units = {MeasureUnit.HOUR, MeasureUnit.MINUTE, MeasureUnit.SECOND};
        List<Measure> measures = new ArrayList<>();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] != 0) {
                measures.add(new Measure(parts[i], units[i]));
            }
        }
        if (measures.isEmpty()) {
            measures.add(new Measure(0, MeasureUnit.SECOND));
        }
        return MeasureFormat.getInstance(
                        resources.getConfiguration().getLocales().get(0),
                        MeasureFormat.FormatWidth.WIDE)
                .formatMeasures(measures.toArray(new Measure[0]));
    }
}
