package jwtc.android.chess.lichess.watch;

import java.util.ArrayList;
import java.util.List;

/** Selects from Lichess's chronological export: ongoing first, then most recently finished. */
public final class SwissGames {
    private SwissGames() {}

    public static List<WatchGame> select(List<WatchGame> chronological, String player) {
        List<WatchGame> selected = new ArrayList<>();
        for (int index = chronological.size() - 1; index >= 0; index--) {
            WatchGame game = chronological.get(index);
            if (player == null || player.isEmpty() || game.isOwnGame(player)) {
                selected.add(game);
            }
        }
        selected.sort((one, two) -> Boolean.compare(two.isOngoing(), one.isOngoing()));
        return selected;
    }
}
