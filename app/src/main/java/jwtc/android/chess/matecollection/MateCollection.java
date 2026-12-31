package jwtc.android.chess.matecollection;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import jwtc.android.chess.engine.EngineListener;
import jwtc.android.chess.engine.EngineSession;
import jwtc.android.chess.engine.SearchLimit;
import jwtc.android.chess.puzzle.MyPuzzleProvider;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.services.GameListener;
import jwtc.chess.GameTree.Node;
import jwtc.chess.PGNEntry;

/**
 * One Mate Collection for one screen: loads Positions from the collection, runs the turn flow (the
 * opponent's reply after each of the user's moves, judged by the Local Engine) and keeps the saved
 * position and, for Practice Positions, the score.
 *
 * <p>The screen owns the {@link GameApi} and its board, and calls {@link #resume} and {@link
 * #pause} from its lifecycle. The user's moves are applied to the GameApi by the screen; the module
 * notices them through the GameApi and answers with a delayed reply. Everything is on the main
 * thread, and the listener hears nothing after {@link #pause}.
 */
public final class MateCollection {
    private static final String TAG = "MateCollection";
    private static final String PREFS = "ChessPlayer";
    private static final long REPLY_DELAY_MILLIS = 1000;

    public enum Outcome {
        /** The Engine's reply kept the mate in reach; it is the user's turn again. */
        CORRECT_REPLY,
        /** The user's last move does not lead to mate; the screen offers a retry. */
        WRONG_REPLY,
        /** The mate is on the board. */
        SOLVED
    }

    public interface Listener {
        /** The starting position for a full Practice Game is being selected. */
        default void onPositionPreparing() {}

        /** A Position was loaded into the GameApi and the board is at its start. */
        void onPositionStarted(int position, int total, int usersColor);

        /** The collection has no Positions; the screen offers to import some. */
        void onEmptyCollection();

        /** Practice Positions only. */
        void onScore(MateScore score);

        /**
         * @param lastMove the move the Engine judged, as the GameApi recorded it; empty if none
         */
        void onOutcome(Outcome outcome, String lastMove);

        /** {@link #next} was asked at the last Position. */
        void onEndOfCollection();
    }

    private final Context context;
    private final MateKind kind;
    private final GameApi gameApi;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable requestReply = this::requestReply;

    private final GameListener gameListener =
            new GameListener() {
                @Override
                public void onMoveApplied(int move) {
                    moveApplied();
                }
            };

    private final EngineListener engineListener =
            new EngineListener() {
                @Override
                public void OnEngineMove(int move, int duckMove, int value) {
                    judgeReply(move, duckMove, value);
                }

                @Override
                public void OnEngineInfo(String message, float value) {}

                @Override
                public void OnEngineStarted() {}

                @Override
                public void OnEngineAborted() {}

                @Override
                public void OnEngineError() {}
            };

    private EngineSession engineSession;
    private Cursor cursor;
    private int position;
    private int total;
    private int usersColor;
    private int numMoved;
    private int startPly;
    private boolean positionReady;
    private ExecutorService practiceWorker;
    private Future<?> preparation;
    private int preparationId;
    private String preparedPgn;
    private int preparedPly;
    private boolean solvedPendingAdvance;
    private MateScore score = MateScore.NONE;
    private boolean scoreTrackingEnabled = true;
    private boolean outcomePending;

    /** Rush keeps index progress while isolating its attempts from ordinary practice scores. */
    public void setScoreTrackingEnabled(boolean enabled) {
        if (scoreTrackingEnabled && !enabled && kind.hasScore() && cursor != null) {
            prefs(context)
                    .edit()
                    .putInt(kind.playedKey, score.played)
                    .putInt(kind.solvedKey, score.solved)
                    .apply();
        }
        scoreTrackingEnabled = enabled;
    }

    /** Cancels work for a finished run without changing the displayed board. */
    public void stopPosition() {
        positionReady = false;
        cancelPreparation();
        handler.removeCallbacks(requestReply);
        if (engineSession != null) {
            engineSession.abort(null);
        }
    }

    /** Captures the exact selected line, including alternatives to the imported solution. */
    public Bundle savePosition() {
        Bundle state = new Bundle();
        state.putInt("position", position);
        state.putBoolean("ready", positionReady);
        state.putBoolean("outcome", outcomePending);
        if (positionReady) {
            state.putString("pgn", gameApi.exportFullPGN());
            Node node = gameApi.getCurrentNode();
            int[] path = new int[node.getPly()];
            for (int i = path.length - 1; i >= 0; i--) {
                path[i] = node.getParent().getChildren().indexOf(node);
                node = node.getParent();
            }
            state.putIntArray("path", path);
            state.putInt("color", usersColor);
            state.putInt("moved", numMoved);
            state.putInt("start", startPly);
        }
        return state;
    }

    private boolean restorePosition(Bundle state) {
        if (!state.getBoolean("ready") || !gameApi.loadPGN(state.getString("pgn"))) {
            return false;
        }
        gameApi.resetForfeitTime();
        Node node = gameApi.getRootNode();
        int[] path = state.getIntArray("path");
        if (path == null) {
            return false;
        }
        for (int child : path) {
            if (child < 0 || child >= node.getChildren().size()) {
                return false;
            }
            node = node.getChildren().get(child);
        }
        gameApi.goTo(node);
        usersColor = state.getInt("color");
        numMoved = state.getInt("moved");
        startPly = state.getInt("start");
        outcomePending = state.getBoolean("outcome");
        positionReady = true;
        listener.onPositionStarted(position, total, usersColor);
        listener.onScore(score);
        if (!outcomePending && !gameApi.isEnded() && !isUsersTurn()) {
            handler.postDelayed(requestReply, REPLY_DELAY_MILLIS);
        }
        return true;
    }

    public MateCollection(Context context, MateKind kind, GameApi gameApi, Listener listener) {
        this.context = context.getApplicationContext();
        this.kind = kind;
        this.gameApi = gameApi;
        this.listener = listener;
    }

    /** Opens the Engine session and the collection, and starts the saved Position. */
    public void resume() {
        resume(null);
    }

    /** Reopens resources, optionally restoring an in-progress rush instead of restarting it. */
    public void resume(Bundle state) {
        engineSession = EngineSession.forPuzzles(gameApi, engineListener);
        gameApi.addListener(gameListener);

        SharedPreferences prefs = prefs(context);
        position = state == null ? prefs.getInt(kind.positionKey, 0) : state.getInt("position");
        if (kind.hasScore()) {
            score = new MateScore(prefs.getInt(kind.playedKey, 0), prefs.getInt(kind.solvedKey, 0));
        }

        cursor =
                context.getContentResolver()
                        .query(kind.uri(), MyPuzzleProvider.COLUMNS, null, null, "");
        total = cursor == null ? 0 : cursor.getCount();
        if (total == 0) {
            listener.onEmptyCollection();
            return;
        }
        MateCollectionDefaults.positionsAvailable(context, kind);
        position = MateRules.restore(position, total);
        if (state == null || !restorePosition(state)) {
            startPosition();
        }
    }

    /** Cancels the pending reply, saves progress and releases the Engine session and cursor. */
    public void pause() {
        cancelPreparation();
        if (practiceWorker != null) {
            practiceWorker.shutdownNow();
            practiceWorker = null;
        }
        positionReady = false;
        handler.removeCallbacks(requestReply);
        gameApi.removeListener(gameListener);
        if (engineSession != null) {
            engineSession.close();
            engineSession = null;
        }
        if (cursor != null) {
            cursor.close();
            cursor = null;
        }
        if (total == 0) {
            return;
        }

        // A solved Practice Position is left behind when the screen goes away
        if (solvedPendingAdvance && scoreTrackingEnabled) {
            position++;
            solvedPendingAdvance = false;
        }
        SharedPreferences.Editor editor = prefs(context).edit();
        editor.putInt(kind.positionKey, position);
        if (kind.hasScore() && scoreTrackingEnabled) {
            editor.putInt(kind.playedKey, score.played);
            editor.putInt(kind.solvedKey, score.solved);
        }
        editor.apply();
    }

    public boolean isPositionReady() {
        return positionReady;
    }

    /** Whether the side to move is the user's, the only time the board takes a move. */
    public boolean isUsersTurn() {
        return positionReady && gameApi.getTurn() == usersColor;
    }

    public void next() {
        if (total == 0) {
            return;
        }
        if (MateRules.hasNext(position, total)) {
            position++;
            startPosition();
        } else if (kind == MateKind.PRACTICE_POSITIONS) {
            listener.onEndOfCollection();
        }
    }

    public void previous() {
        if (total == 0) {
            return;
        }
        position = MateRules.previous(position);
        startPosition();
    }

    /** Starts a Position by its zero-based index in the open collection. */
    public void selectPosition(int target) {
        if (cursor == null || !MateRules.contains(target, total) || target == position) {
            return;
        }
        position = target;
        startPosition();
    }

    /** Starts the current Position again; a wrong reply already counted in the score. */
    public void retry() {
        if (total == 0) {
            return;
        }
        startPosition();
    }

    /**
     * Plays the Engine's move for the user, one move per call. The opponent's reply then follows
     * like after any move of the user.
     */
    public void showSolution() {
        if (!positionReady) {
            return;
        }
        handler.removeCallbacks(requestReply);
        // Rewind along the line actually played: a wrong move stays on the board's main line.
        Node node = gameApi.getCurrentNode();
        while (node != null && node.getPly() > startPly + numMoved) {
            node = node.getParent();
        }
        gameApi.goTo(node);
        if (!gameApi.isEnded()) {
            requestReply();
        }
    }

    /** The zero-based index of the open Position, or of the saved one while closed. */
    public int currentPosition() {
        return cursor != null
                ? position
                : MateRules.restore(
                        prefs(context).getInt(kind.positionKey, 0), countPositions(context, kind));
    }

    /**
     * Saves the zero-based index that {@link #resume} starts from and keeps the score. The
     * collection must be paused, because {@link #pause} saves its own index. An index outside the
     * collection is ignored.
     */
    public static void setSavedPosition(Context context, MateKind kind, int target) {
        if (MateRules.contains(target, countPositions(context, kind))) {
            prefs(context).edit().putInt(kind.positionKey, target).apply();
        }
    }

    /** Back to the first Position, forgetting the score of Practice Positions. */
    public static void resetProgress(Context context, MateKind kind) {
        SharedPreferences.Editor editor = prefs(context).edit();
        editor.putInt(kind.positionKey, 0);
        if (kind.hasScore()) {
            editor.putInt(kind.playedKey, 0);
            editor.putInt(kind.solvedKey, 0);
        }
        editor.apply();
    }

    public static int countPositions(Context context, MateKind kind) {
        try (Cursor rows =
                context.getContentResolver()
                        .query(
                                kind.uri(),
                                new String[] {MyPuzzleProvider.COL_ID},
                                null,
                                null,
                                null)) {
            return rows == null ? 0 : rows.getCount();
        }
    }

    /** Deletes every Position of the collection and resets the progress through it. */
    public static void clearCollection(Context context, MateKind kind) {
        context.getContentResolver().delete(kind.uri(), "1=1", null);
        resetProgress(context, kind);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private void startPosition() {
        cancelPreparation();
        positionReady = false;
        solvedPendingAdvance = false;
        outcomePending = false;
        handler.removeCallbacks(requestReply);
        // A reply still being searched belongs to the previous attempt.
        if (engineSession != null) {
            engineSession.abort(null);
        }

        String pgn = pgnAt(position);
        if (pgn == null) {
            return;
        }
        boolean fullPracticeGame =
                kind == MateKind.PRACTICE_POSITIONS
                        && cursor.getInt(
                                        cursor.getColumnIndexOrThrow(
                                                MyPuzzleProvider.COL_FULL_GAME))
                                != 0;
        if (!fullPracticeGame) {
            openPosition(pgn, 0);
        } else if (pgn.equals(preparedPgn)) {
            openPosition(pgn, preparedPly);
        } else {
            preparePracticePosition(pgn);
        }
    }

    private void preparePracticePosition(String pgn) {
        if (practiceWorker == null) {
            practiceWorker = Executors.newSingleThreadExecutor();
        }
        int id = preparationId;
        listener.onPositionPreparing();
        preparation =
                practiceWorker.submit(
                        () -> {
                            int ply = PracticePositionSelector.startPly(pgn);
                            handler.post(
                                    () -> {
                                        if (id != preparationId) {
                                            return;
                                        }
                                        preparation = null;
                                        if (ply >= 0) {
                                            preparedPgn = pgn;
                                            preparedPly = ply;
                                            openPosition(pgn, ply);
                                        }
                                    });
                        });
    }

    private void cancelPreparation() {
        preparationId++;
        if (preparation != null) {
            preparation.cancel(true);
            preparation = null;
        }
    }

    private void openPosition(String pgn, int ply) {
        if (!gameApi.loadPGN(pgn)) {
            return;
        }
        // The source game's resignation must not end the position before checkmate.
        gameApi.resetForfeitTime();
        numMoved = 0;
        startPly = ply;
        gameApi.jumpToBoardNum(startPly);
        usersColor = gameApi.getTurn();
        positionReady = true;

        listener.onPositionStarted(position, total, usersColor);
        if (kind.hasScore()) {
            listener.onScore(score);
        }
    }

    private String pgnAt(int pos) {
        if (cursor == null || !cursor.moveToPosition(pos)) {
            return null;
        }
        int index = cursor.getColumnIndex(MyPuzzleProvider.COL_PGN);
        if (index < 0) {
            Log.d(TAG, "Could not start a Position without a PGN column");
            return null;
        }
        return cursor.getString(index);
    }

    private void moveApplied() {
        if (!positionReady) {
            return;
        }
        numMoved++;
        if (MateRules.isSolved(gameApi.getEngineState(), gameApi.getTurn(), usersColor)) {
            solved();
        } else if (gameApi.isEnded()) {
            wrongReply();
        } else if (!isUsersTurn()) {
            handler.removeCallbacks(requestReply);
            handler.postDelayed(requestReply, REPLY_DELAY_MILLIS);
        }
    }

    private void requestReply() {
        if (engineSession != null) {
            engineSession.play(SearchLimit.ply(MateRules.plyBudget(numMoved)));
        }
    }

    private void judgeReply(int move, int duckMove, int value) {
        if (!positionReady) {
            return;
        }
        if (MateRules.isMateReply(value, isUsersTurn())) {
            gameApi.move(move, duckMove);
            // a mate on the board was already reported as solved by the move itself
            if (!gameApi.isEnded()) {
                listener.onOutcome(Outcome.CORRECT_REPLY, "");
            }
            return;
        }

        wrongReply();
    }

    private void wrongReply() {
        PGNEntry entry = gameApi.getCurrentNode().getEntry();
        String lastMove = entry == null ? "" : entry.sMove;
        numMoved--;
        outcomePending = true;
        if (kind.hasScore() && scoreTrackingEnabled) {
            score = score.afterWrong();
            listener.onScore(score);
        }
        listener.onOutcome(Outcome.WRONG_REPLY, lastMove);
    }

    private void solved() {
        handler.removeCallbacks(requestReply);
        outcomePending = true;
        if (kind.hasScore() && scoreTrackingEnabled) {
            score = score.afterSolved();
            solvedPendingAdvance = true;
            listener.onScore(score);
        }
        listener.onOutcome(Outcome.SOLVED, "");
    }
}
