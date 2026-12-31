package jwtc.android.chess.lichess;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.gson.JsonObject;
import jwtc.android.chess.R;
import jwtc.android.chess.activities.ChessBoardActivity;
import jwtc.android.chess.analyze.AnalyzeActivity;
import jwtc.android.chess.analyze.WatchEvaluation;
import jwtc.android.chess.constants.Piece;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.lichess.watch.WatchAccess;
import jwtc.android.chess.lichess.watch.WatchClient;
import jwtc.android.chess.lichess.watch.WatchGame;
import jwtc.android.chess.lichess.watch.WatchNavigation;
import jwtc.android.chess.moveintake.MoveIntake;
import jwtc.android.chess.moveintake.MoveOutcome;
import jwtc.android.chess.play.SaveGameDialog;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.views.EngineEvaluationView;
import jwtc.chess.GameTree.Node;
import jwtc.chess.Pos;

/** A screen-owned spectator board; no spectator operation changes the playing LichessApi. */
public class LichessWatchGameActivity extends ChessBoardActivity
        implements LichessSession.Callbacks, LichessApi.LichessApiListener {
    private static final String PREF_ENGINE = "watchEngineEnabled";
    private final LichessSession session = new LichessSession(this);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LichessRetryDialog retryDialog = new LichessRetryDialog();
    private LichessApi accountApi;
    private WatchClient client;
    private WatchEvaluation evaluation;
    private EngineEvaluationView evaluationView;
    private SwitchMaterial switchEngine;
    private TextView players, status, lastMove;
    private String gameId, roundId, swissId, account, latestPgn;
    private WatchGame received;
    private boolean resumed,
            updating,
            verified,
            connected,
            engineEnabled,
            bindingEngine,
            streamCaughtUp,
            unreadable;
    private int retryMillis = 2000;
    private Long whiteClock, blackClock;
    private long clockReceived;
    private boolean whiteToMove;
    private final Runnable reconnect = () -> connect(true);
    private final Runnable tick =
            new Runnable() {
                @Override
                public void run() {
                    updatePlayers();
                    if (resumed) {
                        handler.postDelayed(this, 1000);
                    }
                }
            };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.lichess_watch_game);
        ActivityHelper.fixPaddings(this, findViewById(R.id.WatchGameRoot));
        gameId = getIntent().getStringExtra("watchGameId");
        roundId = getIntent().getStringExtra("watchRoundId");
        swissId = getIntent().getStringExtra(LichessWatchActivity.EXTRA_SWISS_ID);
        players = findViewById(R.id.WatchPlayers);
        status = findViewById(R.id.WatchStatus);
        lastMove = findViewById(R.id.TextViewLastMove);
        evaluationView = findViewById(R.id.engine_evaluation);
        switchEngine = findViewById(R.id.SwitchEngine);
        engineEnabled = swissId == null && getPrefs().getBoolean(PREF_ENGINE, false);
        switchEngine.setVisibility(swissId == null ? View.VISIBLE : View.GONE);
        evaluationView.setVisibility(swissId == null ? View.INVISIBLE : View.GONE);
        findViewById(R.id.ButtonAnalyseGame)
                .setVisibility(swissId == null ? View.VISIBLE : View.GONE);
        switchEngine.setChecked(false);
        switchEngine.setEnabled(false);
        switchEngine.setOnCheckedChangeListener(
                (button, checked) -> {
                    if (bindingEngine) {
                        return;
                    }
                    if (checked && !canEvaluateInWatcher()) {
                        switchEngine.setChecked(false);
                        return;
                    }
                    engineEnabled = checked;
                    getPrefs().edit().putBoolean(PREF_ENGINE, checked).apply();
                    updateEvaluation();
                });
        gameApi = GameApi.forAnalysis();
        evaluation =
                swissId != null
                        ? null
                        : new WatchEvaluation(
                                this,
                                gameApi,
                                value -> {
                                    if (!resumed || !engineEnabled || !canEvaluateInWatcher()) {
                                        evaluationView.clearEvaluation();
                                    } else if (value == null) {
                                        evaluationView.clearEvaluation();
                                    } else {
                                        evaluationView.setEvaluation(value);
                                    }
                                });
        switchSound = findViewById(R.id.SwitchSound);
        switchMoveToSpeech = findViewById(R.id.SwitchSpeech);
        switchAccessibilityDrag = findViewById(R.id.SwitchAccessibilityDrag);
        textViewWhitePieces = findViewById(R.id.TextViewWhitePieces);
        textViewBlackPieces = findViewById(R.id.TextViewBlackPieces);
        afterCreate();
        boolean landscape =
                getResources().getConfiguration().orientation
                        == Configuration.ORIENTATION_LANDSCAPE;
        initBoardLayoutSizing(
                findViewById(R.id.WatchGameRoot),
                findViewById(R.id.board_area),
                findViewById(R.id.watch_controls),
                null,
                landscape || swissId != null ? null : evaluationView,
                landscape && swissId == null ? 24 : 0);
        findViewById(R.id.ButtonPrevious).setOnClickListener(v -> gameApi.undoMove());
        findViewById(R.id.ButtonPrevious)
                .setOnLongClickListener(
                        v -> {
                            gameApi.goTo(gameApi.getRootNode());
                            return true;
                        });
        findViewById(R.id.ButtonNext).setOnClickListener(v -> gameApi.stepForward());
        findViewById(R.id.WatchGoLive).setOnClickListener(v -> goLive());
        findViewById(R.id.ButtonSaveToDatabase).setOnClickListener(v -> saveSnapshot());
        findViewById(R.id.ButtonAnalyseGame)
                .setOnClickListener(
                        v -> {
                            if (canOpenAnalysis()) {
                                startActivity(
                                        new Intent(this, AnalyzeActivity.class)
                                                .putExtra(
                                                        AnalyzeActivity.EXTRA_PGN,
                                                        gameApi.exportFullPGN()));
                            }
                        });
        String pgn =
                state == null ? getIntent().getStringExtra("watchPgn") : state.getString("pgn");
        int restoredPly = state == null ? -1 : state.getInt("ply", -1);
        if (pgn != null) {
            updating = true;
            if (gameApi.loadPGN(pgn)) {
                latestPgn = pgn;
            }
            if (restoredPly >= 0) {
                gameApi.jumpToBoardNum(restoredPly);
            }
            updating = false;
        }
        rebuildBoard();
    }

    @Override
    protected MoveIntake moveIntake() {
        return candidate -> MoveOutcome.rejected(MoveOutcome.Reason.NOT_YOUR_TURN);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!session.bind(this)) {
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        handler.post(tick);
        if (accountApi != null) {
            onLichessApiReady(accountApi);
        }
        rebuildBoard();
    }

    @Override
    protected void onPause() {
        resumed = false;
        verified = connected = false;
        retryDialog.dismiss();
        handler.removeCallbacksAndMessages(null);
        closeClient();
        if (evaluation != null) {
            evaluation.pause();
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        session.unbind(this);
        if (accountApi != null) {
            accountApi.clearApiListener(this);
        }
        accountApi = null;
        super.onStop();
    }

    @Override
    public void onLichessApiReady(LichessApi api) {
        accountApi = api;
        account = api.getUser();
        if (account == null) {
            api.setApiListener(this);
            api.resume();
            return;
        }
        if (resumed) {
            connect(false);
        }
    }

    @Override
    public void onAuthenticate(String user) {
        if (accountApi != null) {
            accountApi.clearApiListener(this);
        }
        account = user;
        if (user == null) {
            finish();
        } else if (resumed) {
            connect(false);
        }
    }

    @Override
    public void onAccountUnreachable() {
        if (accountApi != null) {
            accountApi.clearApiListener(this);
        }
        if (!resumed) {
            return;
        }
        retryDialog.show(
                this,
                getString(R.string.lichess_unreachable),
                () -> {
                    if (accountApi != null) {
                        onLichessApiReady(accountApi);
                    }
                },
                this::finish);
    }

    @Override
    public void onLichessApiLost() {
        accountApi = null;
        verified = connected = false;
        closeClient();
        updateEvaluation();
        showStatus(getString(R.string.lichess_service_unavailable));
    }

    /** The status announces itself, so it is only set when it changes. */
    private void showStatus(String message) {
        if (!message.contentEquals(status.getText())) {
            status.setText(message);
        }
    }

    private void closeClient() {
        if (client != null) {
            client.close();
            client = null;
        }
    }

    private void connect(boolean reconnecting) {
        if (!resumed || accountApi == null) {
            return;
        }
        handler.removeCallbacks(reconnect);
        closeClient();
        account = accountApi.getUser();
        if (account == null) {
            finish();
            return;
        }
        client = accountApi.watchClient();
        streamCaughtUp = false;
        verified = connected = false;
        updateEvaluation();
        if (!unreadable) {
            showStatus(
                    getString(
                            reconnecting
                                    ? R.string.watch_reconnecting
                                    : R.string.watch_connecting));
        }
        if (swissId == null) {
            client.streamRound(
                    roundId,
                    new WatchClient.StreamListener<WatchGame>() {
                        @Override
                        public void onItem(WatchGame game) {
                            if (game.id.equals(gameId)) {
                                accept(game);
                            }
                        }

                        @Override
                        public void onClosed(int code) {
                            disconnected(code);
                        }
                    });
        } else {
            client.json(
                    "/game/export/" + gameId + "?pgnInJson=true&clocks=true&evals=false",
                    json -> {
                        WatchGame game;
                        try {
                            game = WatchGame.swiss(json);
                        } catch (RuntimeException e) {
                            disconnected(0);
                            return;
                        }
                        if (game.isOngoing() && game.isOwnGame(account)) {
                            openOwnGame();
                            return;
                        }
                        if (accept(game) && game.isOngoing()) {
                            streamOnline();
                        }
                    },
                    this::disconnected);
        }
    }

    /** Returns whether the Game is on the board and can be followed. */
    private boolean accept(WatchGame game) {
        if (!resumed) {
            return false;
        }
        received = game;
        verified = connected = true;
        if (game.isOngoing() && game.isOwnGame(account)) {
            if (evaluation != null) {
                evaluation.pause();
            }
            if (game.access.source == WatchAccess.Source.SWISS) {
                openOwnGame();
                return false;
            }
        }
        int before = gameApi.getCurrentNode().getPly();
        int oldEnd = gameApi.getPGNSize();
        boolean changed = !game.pgn.equals(latestPgn);
        if (changed) {
            updating = true;
            if (!gameApi.loadPGN(game.pgn)) {
                updating = false;
                loadFailed();
                return false;
            }
            int selected = WatchNavigation.afterUpdate(before, oldEnd, gameApi.getPGNSize());
            gameApi.jumpToBoardNum(selected);
            latestPgn = game.pgn;
            updating = false;
        }
        unreadable = false;
        retryMillis = 2000;
        whiteClock = game.clock(true);
        blackClock = game.clock(false);
        clockReceived = SystemClock.elapsedRealtime();
        Node end = endNode();
        whiteToMove = end.getPly() % 2 == 0;
        if (game.document.tags.getOrDefault("FEN", "").contains(" b ")) {
            whiteToMove = !whiteToMove;
        }
        if (changed && before >= oldEnd) {
            announceLastMove();
        }
        rebuildBoard();
        updatePieceDescriptions();
        if (!game.isOngoing()) {
            closeClient();
        }
        return true;
    }

    /** Only an ongoing Game is requested again, because its next update may be readable. */
    private void loadFailed() {
        disconnected(0);
        verified = connected = false;
        closeClient();
        updateEvaluation();
        unreadable = true;
        showStatus(getString(R.string.gameslist_load_failed));
    }

    private void streamOnline() {
        client.streamGame(
                gameId,
                new WatchClient.StreamListener<JsonObject>() {
                    @Override
                    public void onItem(JsonObject frame) {
                        if (frame.has("id")) {
                            // A final game description closes the spectator feed. Fetch its
                            // authoritative PGN.
                            if (frame.has("status")
                                    && frame.get("status").isJsonObject()
                                    && frame.getAsJsonObject("status").has("id")
                                    && frame.getAsJsonObject("status").get("id").getAsInt() >= 25) {
                                connect(false);
                            }
                            return;
                        }
                        applyFrame(frame);
                    }

                    @Override
                    public void onClosed(int code) {
                        disconnected(code);
                    }
                });
    }

    private void applyFrame(JsonObject frame) {
        if (!frame.has("fen") || received == null) {
            return;
        }
        String fen = WatchGame.string(frame, "fen");
        String[] parts = fen.split(" ");
        if (parts.length < 6) {
            return;
        }
        int framePly;
        try {
            framePly = (Integer.parseInt(parts[5]) - 1) * 2 + ("b".equals(parts[1]) ? 1 : 0);
        } catch (NumberFormatException e) {
            return;
        }
        int startingPly = 0;
        String initial = received.document.tags.get("FEN");
        if (initial != null) {
            String[] start = initial.split(" ");
            if (start.length == 6) {
                startingPly = (Integer.parseInt(start[5]) - 1) * 2 + ("b".equals(start[1]) ? 1 : 0);
            }
        }
        framePly -= startingPly;
        int oldEnd = gameApi.getPGNSize();
        if (framePly < oldEnd) {
            if (streamCaughtUp) {
                disconnected(0);
            }
            return;
        }
        if (framePly == oldEnd) {
            GameApi.PositionSnapshot end = gameApi.getPositionSnapshot(endNode());
            if (end == null || !samePosition(end.fen, fen)) {
                disconnected(0);
                return;
            }
            streamCaughtUp = true;
        }
        if (framePly > oldEnd + 1) {
            disconnected(0);
            return;
        }
        int before = gameApi.getCurrentNode().getPly();
        if (framePly == oldEnd + 1) {
            String move = WatchGame.string(frame, "lm");
            if (move.length() < 4 || move.length() > 5) {
                disconnected(0);
                return;
            }
            updating = true;
            gameApi.goTo(endNode());
            int applied;
            try {
                applied =
                        gameApi.applyServerMove(
                                Pos.fromString(move.substring(0, 2)),
                                Pos.fromString(move.substring(2, 4)),
                                move.length() == 5 ? Piece.fromUCIPromo(move.substring(4)) : null);
            } catch (Exception e) {
                applied = 0;
            }
            if (applied == 0 || !samePosition(gameApi.getFEN(), fen)) {
                if (latestPgn != null) {
                    gameApi.loadPGN(latestPgn);
                }
                gameApi.jumpToBoardNum(before);
                updating = false;
                disconnected(0);
                return;
            }
            gameApi.jumpToBoardNum(
                    WatchNavigation.afterUpdate(before, oldEnd, gameApi.getPGNSize()));
            latestPgn = gameApi.exportFullPGN();
            streamCaughtUp = true;
            updating = false;
            if (before >= oldEnd) {
                feedbackMove();
                announceLastMove();
            }
        }
        if (frame.has("wc") && !frame.get("wc").isJsonNull()) {
            whiteClock = frame.get("wc").getAsLong() * 1000;
        }
        if (frame.has("bc") && !frame.get("bc").isJsonNull()) {
            blackClock = frame.get("bc").getAsLong() * 1000;
        }
        whiteToMove = "w".equals(parts[1]);
        clockReceived = SystemClock.elapsedRealtime();
        connected = true;
        rebuildBoard();
        updatePieceDescriptions();
    }

    private static boolean samePosition(String one, String two) {
        String[] a = one.split(" "), b = two.split(" ");
        return a.length >= 2 && b.length >= 2 && a[0].equals(b[0]) && a[1].equals(b[1]);
    }

    private void disconnected(int code) {
        if (!resumed || received != null && !received.isOngoing()) {
            return;
        }
        connected = false;
        verified = false;
        unreadable = false;
        closeClient();
        updateEvaluation();
        if (code == 401 || code == 403) {
            handler.removeCallbacks(reconnect);
            LichessLobbyActivity.requestLogin(this, swissId == null);
            return;
        }
        showStatus(getString(R.string.watch_reconnecting));
        handler.removeCallbacks(reconnect);
        handler.postDelayed(reconnect, code == 429 ? 60000 : retryMillis);
        retryMillis = Math.min(60000, retryMillis * 2);
    }

    private void openOwnGame() {
        verified = false;
        if (evaluation != null) {
            evaluation.pause();
        }
        closeClient();
        startActivity(
                new Intent(this, LichessGameActivity.class)
                        .putExtra(LichessGameActivity.EXTRA_GAME_ID, gameId));
        finish();
    }

    private boolean canEvaluateInWatcher() {
        return swissId == null
                && verified
                && received != null
                && received.canEvaluateInWatcher(account);
    }

    private boolean canOpenAnalysis() {
        return verified && received != null && received.canOpenAnalysis(account);
    }

    private boolean canSave() {
        return verified && received != null && received.saveAllowed();
    }

    private void updateEvaluation() {
        boolean allowed = canEvaluateInWatcher();
        bindingEngine = true;
        switchEngine.setChecked(allowed && engineEnabled);
        bindingEngine = false;
        switchEngine.setEnabled(allowed);
        if (evaluation != null) {
            evaluationView.setVisibility(engineEnabled && allowed ? View.VISIBLE : View.INVISIBLE);
            evaluation.update(getPrefs(), resumed && allowed && engineEnabled);
        }
        boolean analysisAllowed = canOpenAnalysis();
        View analysisButton = findViewById(R.id.ButtonAnalyseGame);
        analysisButton.setVisibility(swissId == null || analysisAllowed ? View.VISIBLE : View.GONE);
        analysisButton.setEnabled(analysisAllowed);
        findViewById(R.id.ButtonSaveToDatabase).setEnabled(canSave());
    }

    private void saveSnapshot() {
        if (!canSave()) {
            return;
        }
        GameApi snapshot = GameApi.forAnalysis();
        if (snapshot.loadPGN(gameApi.exportFullPGN())) {
            new SaveGameDialog(this, snapshot, 0, this::saveGameFromDialog).show();
        }
    }

    private Node endNode() {
        java.util.List<Node> line = gameApi.getMainLineNodes();
        return line.isEmpty() ? gameApi.getRootNode() : line.get(line.size() - 1);
    }

    private void goLive() {
        gameApi.goTo(endNode());
    }

    @Override
    public void rebuildBoard() {
        if (updating || gameApi == null || chessBoardView == null) {
            return;
        }
        super.rebuildBoard();
        boolean atEnd = gameApi.getCurrentNode() == endNode();
        findViewById(R.id.WatchGoLive).setEnabled(!atEnd);
        findViewById(R.id.ButtonPrevious).setEnabled(gameApi.getCurrentNode().getParent() != null);
        findViewById(R.id.ButtonNext).setEnabled(!atEnd);
        // Announcements go through announceLastMove(); a rebuild only keeps the text current.
        String move = getLastMoveAndTurnDescription(true);
        if (!move.contentEquals(lastMove.getText())) {
            lastMove.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
            lastMove.setText(move);
        }
        if (connected && received != null) {
            showStatus(statusMessage(atEnd));
        }
        updatePlayers();
        updateEvaluation();
    }

    private String statusMessage(boolean atEnd) {
        if (!received.isOngoing()) {
            return getString(R.string.watch_result, received.document.result);
        }
        if (received.isOwnGame(account)) {
            return getString(R.string.watch_own_game_engine_blocked);
        }
        String message =
                getString(
                        gameApi.getPGNSize() == 0
                                ? R.string.watch_waiting_for_start
                                : atEnd ? R.string.watch_following : R.string.watch_reviewing);
        return swissId == null ? message : message + " · " + getString(R.string.watch_swiss_delay);
    }

    private void updatePlayers() {
        if (received == null) {
            return;
        }
        long elapsed =
                connected && resumed && received.isOngoing()
                        ? SystemClock.elapsedRealtime() - clockReceived
                        : 0;
        Long white =
                whiteClock == null ? null : Math.max(0, whiteClock - (whiteToMove ? elapsed : 0));
        Long black =
                blackClock == null ? null : Math.max(0, blackClock - (!whiteToMove ? elapsed : 0));
        players.setText(
                getString(
                        R.string.watch_player_clocks,
                        received.player("white"),
                        LichessWatchActivity.clock(white),
                        received.player("black"),
                        LichessWatchActivity.clock(black)));
    }

    private void announceLastMove() {
        updateTextViewOrSpeech(
                lastMove, getLastMoveAndTurnDescription(true), protectLastMoveSpeech);
    }

    @Override
    public void onHistoryPositionChanged(int boardNumber) {
        super.onHistoryPositionChanged(boardNumber);
        if (!updating) {
            announceLastMove();
            rebuildBoard();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("pgn", gameApi.exportFullPGN());
        state.putInt("ply", gameApi.getCurrentNode().getPly());
    }
}
