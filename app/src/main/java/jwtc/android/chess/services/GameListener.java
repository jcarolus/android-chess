package jwtc.android.chess.services;

import jwtc.chess.Variant;

/**
 * Observes changes made by {@link GameApi}.
 *
 * <p>Callbacks are invoked after the corresponding operation has completed. Implementations may
 * inspect {@link GameApi} or the underlying game state to determine the resulting position. They
 * are notifications only and do not request or authorize game changes.
 */
public interface GameListener {
    default void onPositionChanged(jwtc.chess.GameTree.Node node) {}

    default void onGameTreeChanged() {}

    default void onMoveApplied(int move) {}

    /** Only the inspected board changed; no move, Clock or game-result event occurred. */
    default void onPreviewPositionChanged() {}

    default void onDuckMoveApplied(int duckMove) {}

    default void OnState() {}

    default void onIllegalMoveAttempted() {}

    default void onHistoryPositionChanged(int boardNumber) {}

    default void onNewGameStarted(Variant variant) {}

    default void onGameLoaded() {}

    default void onGameResumed() {}

    default void onPlayerResigned(int color) {}

    default void onDrawAgreed() {}

    default void onPlayerForfeitedOnTime(int color) {}
}
