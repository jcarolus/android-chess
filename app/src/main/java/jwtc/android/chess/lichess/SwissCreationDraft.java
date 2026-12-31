package jwtc.android.chess.lichess;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import jwtc.android.chess.lichess.models.SwissTournament;

/** A creation draft kept only for the lifetime of the creation screen. */
final class SwissCreationDraft {
    // Values accepted by both the documented API and the Swiss form on Lichess.
    static final int[] CLOCK_LIMITS = {
        0, 15, 30, 45, 60, 90, 120, 180, 240, 300, 360, 420, 480, 600, 900, 1200, 1500, 1800, 2400,
        3000, 3600, 4200, 4800, 5400, 6000, 6600, 7200, 7800, 8400, 9000, 9600, 10200, 10800
    };
    String name = "";
    String description = "";
    String password = "";
    String variant = "standard";
    int limit = 600;
    int increment = 5;
    String rounds = "7";
    boolean rated = true;
    long startsAt;
    private final long initialStartsAt;

    SwissCreationDraft(long now) {
        startsAt = (now / 60000 + 10) * 60000;
        initialStartsAt = startsAt;
    }

    boolean isEdited() {
        return !name.isEmpty()
                || !description.isEmpty()
                || !password.isEmpty()
                || !"standard".equals(variant)
                || limit != 600
                || increment != 5
                || !"7".equals(rounds)
                || !rated
                || startsAt != initialStartsAt;
    }

    boolean validName() {
        String trimmed = name.trim();
        int length = trimmed.codePointCount(0, trimmed.length());
        return trimmed.isEmpty() || (length >= 2 && length <= 30);
    }

    boolean validRounds() {
        try {
            int value = Integer.parseInt(rounds.trim());
            return value >= 3 && value <= 100;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    boolean validClock() {
        if (Arrays.binarySearch(CLOCK_LIMITS, limit) < 0 || increment < 0 || increment > 120) {
            return false;
        }
        SwissTournament tournament = new SwissTournament();
        tournament.clock = new SwissTournament.Clock();
        tournament.clock.limit = limit;
        tournament.clock.increment = increment;
        return tournament.isBoardTimeControl();
    }

    boolean isValid(long now) {
        return validName()
                && validRounds()
                && validClock()
                && startsAt > now
                && ("standard".equals(variant) || "chess960".equals(variant));
    }

    Map<String, Object> fields(long now) {
        if (!isValid(now)) {
            throw new IllegalStateException("Invalid Swiss creation draft");
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("clock.limit", limit);
        fields.put("clock.increment", increment);
        fields.put("nbRounds", Integer.parseInt(rounds.trim()));
        fields.put("variant", variant);
        fields.put("rated", rated);
        fields.put("startsAt", startsAt);
        fields.put("roundInterval", -1);
        if (!name.trim().isEmpty()) {
            fields.put("name", name.trim());
        }
        if (!description.trim().isEmpty()) {
            fields.put("description", description.trim());
        }
        if (!password.trim().isEmpty()) {
            fields.put("password", password.trim());
        }
        return fields;
    }
}
