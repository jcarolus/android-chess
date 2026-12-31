package jwtc.android.chess.play;

import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import jwtc.android.chess.R;
import jwtc.android.chess.activities.ChessBoardActivity;
import jwtc.android.chess.analyze.AnalyzeActivity;
import jwtc.android.chess.constants.PieceSets;
import jwtc.android.chess.engine.EngineApi;
import jwtc.android.chess.engine.EngineListener;
import jwtc.android.chess.engine.EngineSession;
import jwtc.android.chess.engine.SearchLimit;
import jwtc.android.chess.gamedatabase.GameSelectionActivity;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.Clipboard;
import jwtc.android.chess.helpers.EinkMode;
import jwtc.android.chess.helpers.GameStore;
import jwtc.android.chess.helpers.MoveRecyclerAdapter;
import jwtc.android.chess.helpers.ResultDialogListener;
import jwtc.android.chess.links.LinkSharing;
import jwtc.android.chess.moveintake.MoveCandidate;
import jwtc.android.chess.moveintake.MoveIntake;
import jwtc.android.chess.services.ClockListener;
import jwtc.android.chess.services.ClockSpeech;
import jwtc.android.chess.services.EcoService;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.services.LocalClockApi;
import jwtc.android.chess.views.CapturedCountView;
import jwtc.android.chess.views.ChessPieceView;
import jwtc.android.chess.views.ChessPiecesStackView;
import jwtc.chess.GameRecord;
import jwtc.chess.MoveResolver;
import jwtc.chess.PgnSplitter;
import jwtc.chess.PgnSyntaxError;
import jwtc.chess.PgnTextReader;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;
import org.json.JSONArray;

public class PlayActivity extends ChessBoardActivity
        implements EngineListener,
                ResultDialogListener<Bundle>,
                ClockListener,
                MoveRecyclerAdapter.OnItemClickListener {
    private static final String TAG = "PlayActivity";
    private static final String STATE_EXTERNAL_IMPORT_HANDLED = "externalImportHandled";
    public static final int REQUEST_SETUP = 1;
    public static final int REQUEST_OPEN = 2;
    public static final int REQUEST_GAME_SETTINGS = 3;
    public static final int REQUEST_FROM_QR_CODE = 4;
    public static final int REQUEST_MENU = 5;
    public static final int REQUEST_CLOCK = 6;
    public static final int REQUEST_ECO = 7;
    public static final int REQUEST_RANDOM_FISCHER = 8;
    public static final int REQUEST_SAVE_POSITION_TO_FILE = 10;
    public static final int REQUEST_OPEN_POSITION_FILE = 11;
    public static final int REQUEST_OPEN_GAME_FILE = 12;
    public static final int REQUEST_NEW_GAME = 13;

    private LocalClockApi localClock;
    private EngineSession engineSession;
    private boolean enginePausedForHistory;
    private SearchLimit searchLimit = SearchLimit.millis(1000);
    private List<?> engineTurnSettings;
    private EcoService ecoService;
    private long lGameID;
    private boolean externalImportHandled;
    private ProgressBar spinnerTop, spinnerBottom;
    private boolean engineThinking;
    private boolean vsCPU = true;
    private boolean flipBoard = false;
    private int myTurn = 1;
    private ChessPiecesStackView topPieces, capturedWhitePieces;
    private ChessPiecesStackView bottomPieces, capturedBlackPieces;
    private ImageView imageBottomTurn, imageTopTurn, imageTurnWhite, imageTurnBlack;
    private TextView textViewTopPlayer,
            textViewBottomPlayer,
            textViewTopClockTime,
            textViewBottomClockTime,
            textViewWhitePlayer,
            textViewBlackPlayer,
            textViewWhiteClockTIme,
            textViewBlackClockTime;
    private TextView textViewLastMove, textViewEco;
    private TextView textViewInfoBalloon;
    private MaterialButton buttonEco;
    private SwitchMaterial switchBlindfold, switchFlip, switchMinimal;
    private MoveRecyclerAdapter moveAdapter;
    private RecyclerView historyRecyclerView;
    private PopupWindow popupWindowInfoBalloon;
    private View boardTopLayout, boardBottomLayout, layoutHistory, layoutEco;

    private MoveEntry moveEntry;

    private void updateMoveEntry() {
        if (moveEntry != null) {
            moveEntry.update(gameApi, gameApi.getCurrentNode());
        }
    }

    @Override
    protected MoveIntake moveIntake() {
        return new PlayMoveIntake(gameApi, vsCPU, myTurn);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        externalImportHandled =
                savedInstanceState != null
                        && savedInstanceState.getBoolean(STATE_EXTERNAL_IMPORT_HANDLED);

        setContentView(R.layout.play);

        ActivityHelper.fixPaddings(this, findViewById(R.id.root_layout));

        gameApi = new GameApi();
        gameApi.setOverwriteContinuation(true);
        ecoService = new EcoService(gameApi);
        localClock = new LocalClockApi(gameApi);

        localClock.addListener(this);

        // init shared views before aftercreate
        switchSound = findViewById(R.id.SwitchSound);
        switchMoveToSpeech = findViewById(R.id.SwitchSpeech);
        switchAccessibilityDrag = findViewById(R.id.SwitchAccessibilityDrag);

        afterCreate();

        moveEntry = new MoveEntry(this);

        final View rootLayout = findViewById(R.id.root_layout);
        final View boardAreaLayout = findViewById(R.id.board_area);
        final View controlsLayout = findViewById(R.id.play_controls);
        boardTopLayout = findViewById(R.id.play_board_top);
        boardBottomLayout = findViewById(R.id.play_board_bottom);
        layoutHistory = findViewById(R.id.LayoutHistory);
        layoutEco = findViewById(R.id.LayoutEco);

        initBoardLayoutSizing(
                rootLayout, boardAreaLayout, controlsLayout, boardTopLayout, boardBottomLayout);

        chessBoardView.setNextFocusRightId(R.id.ButtonMenu);

        final MenuDialog menuDialog = new MenuDialog(this, this, REQUEST_MENU, R.array.play_menu);

        MaterialButton buttonMenu = findViewById(R.id.ButtonMenu);
        buttonMenu.setOnClickListener(v -> menuDialog.show());

        topPieces = findViewById(R.id.topPieces);
        bottomPieces = findViewById(R.id.bottomPieces);

        MaterialButton butNext = findViewById(R.id.ButtonNext);
        butNext.setOnClickListener(v -> navigateHistory(() -> gameApi.nextMove()));
        butNext.setOnLongClickListener(
                v -> {
                    java.util.List<jwtc.chess.GameTree.Node> line = gameApi.getCurrentLineNodes();
                    if (!line.isEmpty()) {
                        navigateHistory(() -> gameApi.goTo(line.get(line.size() - 1)));
                    }
                    return true;
                });

        MaterialButton butPrev = findViewById(R.id.ButtonPrevious);
        butPrev.setOnClickListener(v -> navigateHistory(() -> gameApi.undoMove()));

        butPrev.setOnLongClickListener(
                v -> {
                    navigateHistory(() -> gameApi.jumpToBoardNum(1));
                    return true;
                });

        imageBottomTurn = findViewById(R.id.ImageBottomTurn);
        imageTopTurn = findViewById(R.id.ImageTopTurn);
        spinnerTop = findViewById(R.id.SpinnerTopTurn);
        spinnerBottom = findViewById(R.id.SpinnerBottomTurn);
        View.OnClickListener playEngine =
                v -> {
                    ImageView turnIndicator =
                            gameApi.getTurn() == BoardConstants.WHITE
                                    ? imageTurnWhite
                                    : imageTurnBlack;
                    if (v == turnIndicator && canRequestEngineMove()) {
                        requestEngineMove();
                    }
                };
        imageTopTurn.setOnClickListener(playEngine);
        imageBottomTurn.setOnClickListener(playEngine);
        textViewTopPlayer = findViewById(R.id.TextViewTopPlayer);
        textViewBottomPlayer = findViewById(R.id.TextViewBottomPlayer);
        textViewTopClockTime = findViewById(R.id.TextViewTopClockTime);
        textViewBottomClockTime = findViewById(R.id.TextViewBottomClockTime);

        // default rotation
        imageTurnWhite = imageBottomTurn;
        imageTurnBlack = imageTopTurn;
        textViewWhitePlayer = textViewBottomPlayer;
        textViewBlackPlayer = textViewTopPlayer;
        textViewWhiteClockTIme = textViewBottomClockTime;
        textViewBlackClockTime = textViewTopClockTime;
        describeClock(textViewTopClockTime, () -> clockDescription(textViewTopClockTime));
        describeClock(textViewBottomClockTime, () -> clockDescription(textViewBottomClockTime));
        capturedBlackPieces = bottomPieces;
        capturedWhitePieces = topPieces;

        textViewLastMove = findViewById(R.id.TextViewLastMove);
        buttonEco = findViewById(R.id.ButtonEco);
        textViewEco = findViewById(R.id.TextViewEco);
        textViewWhitePieces = findViewById(R.id.TextViewWhitePieces);
        textViewBlackPieces = findViewById(R.id.TextViewBlackPieces);
        switchBlindfold = findViewById(R.id.SwitchBlindfold);
        switchBlindfold.setOnCheckedChangeListener(
                (buttonView, isChecked) -> {
                    if (switchBlindfold.isChecked()) {
                        PieceSets.selectedBlindfoldMode = PieceSets.BLINDFOLD_HIDE_PIECES;
                    } else {
                        PieceSets.selectedBlindfoldMode = PieceSets.BLINDFOLD_SHOW_PIECES;
                    }
                    chessBoardView.invalidatePieces();
                    rebuildBoard();
                    applyCapturedPiecesVisibility();
                    capturedWhitePieces.invalidatePieces();
                    capturedBlackPieces.invalidatePieces();
                });

        switchFlip = findViewById(R.id.SwitchFlip);
        switchFlip.setOnCheckedChangeListener(
                (buttonView, isChecked) -> {
                    flipBoard = switchFlip.isChecked();
                    updateBoardRotation();
                });

        switchMinimal = findViewById(R.id.SwitchMinimal);
        switchMinimal.setOnCheckedChangeListener(
                (buttonView, isChecked) -> {
                    switchMinimal(isChecked);
                });

        historyRecyclerView = findViewById(R.id.HistoryRecyclerView);

        LinearLayoutManager layoutManager =
                new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false);
        historyRecyclerView.setLayoutManager(layoutManager);

        moveAdapter = new MoveRecyclerAdapter(this, gameApi, this);
        historyRecyclerView.setAdapter(moveAdapter);
        historyRecyclerView.setHorizontalScrollBarEnabled(true);

        ecoService.load(getAssets());
    }

    @Override
    protected boolean reusesPieceViews() {
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        chessBoardView.invalidatePieces();

        SharedPreferences prefs = getPrefs();

        String sPGN = prefs.getString("game_pgn", null);
        String sFEN = prefs.getString("FEN", null);
        final Intent intent = getIntent();
        String action = intent.getAction();
        String type = intent.getType();
        Uri uri = intent.getData();

        engineSession = EngineSession.forPlay(this, gameApi, this);

        lGameID = prefs.getLong("game_id", 0);

        updateClockByPrefs(false, prefs.getInt("clockActivePlayer", gameApi.getTurn()));
        updateGameSettingsByPrefs();

        flipBoard = prefs.getBoolean("flipBoard", false);
        switchFlip.setChecked(flipBoard);
        switchBlindfold.setChecked(false);
        switchMinimal.setChecked(prefs.getBoolean("minimal", false));
        switchMinimal(switchMinimal.isChecked());
        applyCapturedPiecesVisibility();

        buttonEco.setEnabled(false);

        boolean imported = false;
        if (!externalImportHandled
                && ((Intent.ACTION_SEND.equals(action) && type != null) || uri != null)) {
            externalImportHandled = true;
            String contents = null;
            if (Intent.ACTION_SEND.equals(action)) {
                contents = intent.getStringExtra(Intent.EXTRA_TEXT);
                if (uri == null) {
                    uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                    ClipData clipData = intent.getClipData();
                    if (uri == null && clipData != null && clipData.getItemCount() > 0) {
                        uri = clipData.getItemAt(0).getUri();
                    }
                }
            }
            String fileName = uri == null ? "" : getIncomingFileName(uri);
            boolean isFen = "application/x-chess-fen".equals(type) || fileName.endsWith(".fen");
            if ("application/octet-stream".equals(type) && !isFen && !fileName.endsWith(".pgn")) {
                doToast(getString(R.string.gameslist_load_failed));
            } else {
                boolean invalidPgn = false;
                if (contents == null && uri != null) {
                    try {
                        contents =
                                isFen
                                        ? readInputStream(uri, GameApi.MAX_PGN_SIZE)
                                        : readFirstGame(uri);
                    } catch (PgnSyntaxError error) {
                        Log.w(TAG, "Cannot read first game", error);
                        invalidPgn = true;
                    }
                }
                imported = loadImport(gameApi, contents, isFen);
                if (imported) {
                    lGameID = 0;
                    clearClock();
                } else if (invalidPgn) {
                    doToast(getString(R.string.pgn_invalid));
                } else {
                    showImportFailed(contents, isFen);
                }
            }
        }
        Log.d(
                TAG,
                "onResume => "
                        + lGameID
                        + " "
                        + (sPGN != null ? "PGN " : " ")
                        + (sFEN != null ? "FEN" : ""));
        if (imported) {
            Log.d(TAG, "Loaded import");
        } else if (lGameID > 0 && loadGame()) {
            Log.d(TAG, "Loaded game " + lGameID);
        } else if (sPGN != null && gameApi.loadPGN(sPGN)) {
            Log.d(TAG, "Loaded stored PGN");
        } else if (sFEN != null && gameApi.initFEN(sFEN, true)) {
            Log.d(TAG, "Loaded stored FEN");
        } else {
            gameApi.newGame();
        }

        updateMoveEntry();
        new Handler(Looper.getMainLooper()).postDelayed(this::playIfEngineMove, 500);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putBoolean(STATE_EXTERNAL_IMPORT_HANDLED, externalImportHandled);
        super.onSaveInstanceState(outState);
    }

    /**
     * Loads a PGN or FEN from outside the app. Returns false, leaving the Game in {@code target} as
     * it was, when the contents are missing or invalid. Blank text parses as a PGN without moves,
     * but is not a Game to open.
     */
    private static boolean loadImport(GameApi target, String contents, boolean isFen) {
        String text = contents == null ? "" : contents.trim();
        if (text.isEmpty()) {
            return false;
        }
        return isFen ? target.initFEN(text, true) : target.loadPGN(text);
    }

    /** Says that a PGN is invalid, unless it is a FEN or there was nothing to read. */
    private void showImportFailed(String contents, boolean isFen) {
        boolean invalidPgn = !isFen && contents != null && !contents.trim().isEmpty();
        doToast(getString(invalidPgn ? R.string.pgn_invalid : R.string.gameslist_load_failed));
    }

    /**
     * Makes a PGN or FEN the stored Game, which {@link #onResume} loads. Invalid contents are
     * reported and leave the stored Game in place.
     */
    private void storeImport(String contents, boolean isFen) {
        if (!loadImport(new GameApi(), contents, isFen)) {
            showImportFailed(contents, isFen);
            return;
        }
        SharedPreferences.Editor editor = this.getPrefs().edit();
        editor.putLong("game_id", 0);
        ClockPrefs.clear(editor);
        editor.putInt("boardNum", 0);
        editor.putString("FEN", isFen ? contents : null);
        editor.putString("game_pgn", isFen ? null : contents);
        editor.commit();
    }

    /** Returns null when the file cannot be read; throws when its PGN is not well formed. */
    private String readFirstGame(Uri uri) throws PgnSyntaxError {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input != null) {
                // Bound the first game and splitter lookahead without reading the whole file.
                FilterReader reader =
                        new FilterReader(new PgnTextReader(input)) {
                            private int remaining = GameApi.MAX_PGN_SIZE + 8192;

                            @Override
                            public int read(char[] buffer, int offset, int length)
                                    throws IOException {
                                if (remaining <= 0) {
                                    throw new IOException("First PGN game exceeds the size limit");
                                }
                                int count = super.read(buffer, offset, Math.min(length, remaining));
                                if (count > 0) {
                                    remaining -= count;
                                }
                                return count;
                            }
                        };
                return new PgnSplitter(reader).next();
            }
        } catch (PgnSyntaxError e) {
            throw e;
        } catch (Exception e) {
            Log.w(TAG, "Cannot read first game", e);
        }
        return null;
    }

    private String getIncomingFileName(Uri uri) {
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor =
                    getContentResolver()
                            .query(
                                    uri,
                                    new String[] {OpenableColumns.DISPLAY_NAME},
                                    null,
                                    null,
                                    null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                    return cursor.getString(0).toLowerCase(Locale.ROOT);
                }
            } catch (Exception e) {
                Log.w(TAG, "Cannot read document name", e);
            }
        }
        String path = uri.getLastPathSegment();
        return path == null ? "" : path.toLowerCase(Locale.ROOT);
    }

    private void applyCapturedPiecesVisibility() {
        boolean showCapturedPieces = getPrefs().getBoolean("showCapturedPieces", true);
        boolean blindfoldEnabled = switchBlindfold != null && switchBlindfold.isChecked();

        int visibility = showCapturedPieces ? View.VISIBLE : View.GONE;
        if (blindfoldEnabled) {
            visibility = View.INVISIBLE;
        }

        topPieces.setVisibility(visibility);
        bottomPieces.setVisibility(visibility);
    }

    @Override
    protected void onPause() {
        // A flag that fell since the last clock tick has to be part of the stored Game.
        forfeitFallenFlag();
        moveEntry.reset();
        super.onPause();

        if (engineSession != null) {
            engineSession.close();
            engineSession = null;
        }
        toggleEngineProgress(false);

        final long pauseTime = System.currentTimeMillis();
        localClock.stopClock();

        SharedPreferences.Editor editor = this.getPrefs().edit();

        if (lGameID > 0) {
            saveGame(GameRecord.of(gameApi.exportFullPGN(), gameApi.pgnTags), false, lGameID);

            editor.putString("FEN", null);
        }

        editor.putLong("game_id", lGameID);
        editor.putString("game_pgn", gameApi.exportFullPGN());
        editor.putString("FEN", gameApi.getFEN());
        editor.putString("setupFEN", null);

        editor.putLong("clockWhiteMillies", localClock.getWhiteRemaining());
        editor.putLong("clockBlackMillies", localClock.getBlackRemaining());
        editor.putInt("clockActivePlayer", localClock.getActivePlayer());
        editor.putLong("clockStartTime", gameApi.isEnded() ? 0 : pauseTime);
        editor.putBoolean("flipBoard", flipBoard);
        editor.putBoolean("minimal", switchMinimal.isChecked());

        editor.commit();
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        Log.i(TAG, "onActivityResult " + requestCode + ", " + resultCode);

        if (data != null) {
            final Uri uri = data.getData();
            if (requestCode == REQUEST_OPEN) {
                if (resultCode == RESULT_OK) {
                    if (uri != null) {
                        lGameID = 0;
                        String lastSegment = uri.getLastPathSegment();
                        if (lastSegment != null) {
                            try {
                                lGameID = Long.parseLong(lastSegment);
                            } catch (Exception ignored) {
                            }
                        }
                        SharedPreferences.Editor editor = this.getPrefs().edit();
                        editor.putLong("game_id", lGameID);
                        editor.putInt("boardNum", 0);
                        editor.putString("FEN", null);
                        editor.commit();
                    }
                }
            } else if (requestCode == REQUEST_FROM_QR_CODE) {
                if (resultCode == RESULT_OK) {
                    String contents = data.getStringExtra("SCAN_RESULT");
                    // String format = data.getStringExtra("SCAN_RESULT_FORMAT");

                    storeImport(contents, true);
                }
            } else if (requestCode == REQUEST_SAVE_POSITION_TO_FILE) {
                if (uri != null) {
                    saveToFile(uri, gameApi.getFEN());
                }
            } else if (requestCode == REQUEST_OPEN_POSITION_FILE) {
                if (uri != null) {
                    String sFEN = readInputStream(uri, 1000);
                    Log.d(TAG, "got FEN " + sFEN);

                    storeImport(sFEN, true);
                }
            } else if (requestCode == REQUEST_OPEN_GAME_FILE) {
                if (uri != null) {
                    String sPGN = readInputStream(uri, GameApi.MAX_PGN_SIZE);
                    Log.d(TAG, "got PGN " + sPGN);

                    storeImport(sPGN, false);
                }
            }
        }

        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onMoveApplied(int move) {
        enginePausedForHistory = false;
        super.onMoveApplied(move);

        updateGUI();
        updateLastMove();

        restartEngine();
    }

    @Override
    public void onDuckMoveApplied(int duckMove) {
        super.onDuckMoveApplied(duckMove);

        updateGUI();
        updateLastMove();

        restartEngine();
    }

    @Override
    public void onHistoryPositionChanged(int boardNumber) {
        super.onHistoryPositionChanged(boardNumber);

        updateTurnSwitchers();
        updateLastMove();
    }

    @Override
    public void onGameLoaded() {
        enginePausedForHistory = false;
        super.onGameLoaded();
        textToSpeech.cancelRequestedSpeech();

        updateLastMove();
        restartEngine();
    }

    @Override
    public void OnEngineMove(int move, int duckMove, int value) {
        toggleEngineProgress(false);
        hideInfoBalloon();
        if (gameApi.isEnded()) {
            return;
        }

        gameApi.move(move, duckMove);
        highlightedPositions.clear();

        updateGUI();
    }

    @Override
    public void OnEngineInfo(String message, float value) {
        // With reduced animations the balloon is left alone: a principal
        // variation rewritten mid-search is a steady stream of e-ink panel
        // updates for text that is obsolete before it has finished rendering.
        if (!EinkMode.isReduceAnimations()
                && textViewInfoBalloon != null
                && textViewInfoBalloon.getParent() != null) {
            textViewInfoBalloon.setText(message);
        }
    }

    @Override
    public void OnEngineStarted() {
        toggleEngineProgress(true);
        Log.d(TAG, "on engine started");
    }

    @Override
    public void OnEngineAborted() {
        Log.d(TAG, "on engine aborted");
        toggleEngineProgress(false);
        // hideInfoBalloon();
    }

    @Override
    public void OnEngineError() {
        Log.d(TAG, "on engine error");
        enginePausedForHistory = true;
        toggleEngineProgress(false);
        // hideInfoBalloon();
    }

    @Override
    public void OnState() {
        super.OnState();

        updateGUI();
    }

    @Override
    public void onNewGameStarted(Variant variant) {
        enginePausedForHistory = false;
        super.onNewGameStarted(variant);

        // Updating for the new Game clears the last move, so the message comes after it.
        updateForNewGame();
        feedbackNewGameStarted(myTurn, textViewLastMove);
        restartEngine();
    }

    @Override
    public void onPlayerResigned(int color) {
        updateMoveEntry();
        Log.d(TAG, "onPlayerResigned " + color);
        feedbackPlayerResigned(color, textViewLastMove);
    }

    @Override
    public void onDrawAgreed() {
        updateMoveEntry();
        Log.d(TAG, "onDrawAgreed");
        feedbackDrawAgreed(textViewLastMove);
    }

    @Override
    public void onPlayerForfeitedOnTime(int color) {
        Log.d(TAG, "onPlayerForfeitedOnTime " + color);
        stopEngine(null);
        if (!gameApi.isEnded()) {
            // An earlier Position is shown. An Engine move there would replace the end of the Game
            // and its result, so the Engine only plays on when the user asks for it.
            enginePausedForHistory = true;
        }
        selectedPosition = -1;
        feedbackPlayerForfeitedOnTime(color, textViewLastMove);
    }

    @Override
    public void onGameResumed() {
        super.onGameResumed();
        updateLastMove();
        restartEngine();
    }

    @Override
    public void onMoveItemClick(int pos) {
        java.util.List<jwtc.chess.GameTree.Node> line = gameApi.getCurrentLineNodes();
        if (pos >= 0 && pos < line.size()) {
            navigateHistory(() -> gameApi.goTo(line.get(pos)));
        }
    }

    private void navigateHistory(Runnable navigation) {
        enginePausedForHistory = true;
        stopEngine(null);
        navigation.run();
        updateTurnSwitchers();
    }

    /** Cancels the search; onDone may be null and runs once a new search may start. */
    private void stopEngine(Runnable onDone) {
        // Abort also invalidates results already queued for delivery on the main thread.
        if (engineSession != null) {
            engineSession.abort(onDone);
        }
        toggleEngineProgress(false);
        hideInfoBalloon();
    }

    /**
     * Cancels a search that no longer fits the Position or the settings, then lets the Engine move
     * if it is its turn. A new search cannot start before the cancelled one has finished.
     */
    private void restartEngine() {
        // While the Game is being restored, onResume starts the Engine itself after a short delay.
        boolean resumed = getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED);
        stopEngine(resumed ? this::playIfEngineMove : null);
    }

    private void requestEngineMove() {
        EngineSession session = engineSession;
        jwtc.chess.GameTree.Node position = gameApi.getCurrentNode();
        Runnable play =
                () -> {
                    if (engineSession != session
                            || gameApi.getCurrentNode() != position
                            || !canRequestEngineMove()) {
                        return;
                    }
                    session.abort(
                            () -> {
                                if (engineSession == session
                                        && gameApi.getCurrentNode() == position
                                        && canRequestEngineMove()) {
                                    enginePausedForHistory = false;
                                    playIfEngineCanMove();
                                    updateTurnSwitchers();
                                }
                            });
                };
        if (gameApi.hasContinuationToOverwrite()) {
            openConfirmDialog(
                    getString(R.string.title_overwrite_main_line),
                    getString(R.string.alert_yes),
                    getString(R.string.alert_no),
                    play,
                    this::rebuildBoard);
        } else {
            play.run();
        }
    }

    protected void updateGUI() {
        updateMoveEntry();
        updateSelectedSquares();
        updateCapturedPieces();
        updateSeekBar();
        updateTurnSwitchers();
        updatePlayers();
        updateClockViews();
        updateEco();
    }

    protected void updateLastMove() {
        updateMoveEntry();
        final int state = chessStateToR(gameApi.getState());
        String sState = "";
        // in play or mate are clear from last move.
        if (state != R.string.state_play
                && state != R.string.state_mate
                && state != R.string.state_check) {
            sState = ". " + getString(state);
        }
        String moveMessage = getLastMoveAndTurnDescription(false) + sState;

        updateTextViewOrSpeech(textViewLastMove, moveMessage, protectLastMoveSpeech);
    }

    protected void updateSeekBar() {
        moveAdapter.update();
        historyRecyclerView.scrollToPosition(gameApi.getNumBoard() - 1);
    }

    protected void updatePlayers() {
        updatePlayerView(
                textViewWhitePlayer, gameApi.getWhite(), R.string.gameslist_white_description);
        updatePlayerView(
                textViewBlackPlayer, gameApi.getBlack(), R.string.gameslist_black_description);
    }

    private void updatePlayerView(TextView view, String name, int description) {
        String player = name == null ? "" : name.trim();
        view.setText(player);
        view.setContentDescription(getString(description, player));
        view.setVisibility(
                player.isEmpty() || "?".equals(player) || "unknown".equalsIgnoreCase(player)
                        ? View.INVISIBLE
                        : View.VISIBLE);
    }

    protected void updateEco() {
        String ecoName = ecoService.getEcoNameByHash(gameApi.getHashKey());
        JSONArray jArray = ecoService.getAvailable();
        Log.d(TAG, "eco by hash " + ecoName + " :: " + jArray.length());

        if (ecoName == null && jArray.length() > 0) {
            ecoName = "ECO Openings";
        }

        if (ecoName == null) {
            buttonEco.setEnabled(false);
            textViewEco.setText("");
        } else {
            textViewEco.setText(ecoName);

            if (jArray != null && jArray.length() > 0) {
                final String title = ecoName;
                buttonEco.setEnabled(true);
                buttonEco.setOnClickListener(
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                EcoDialog dialog =
                                        new EcoDialog(
                                                PlayActivity.this,
                                                PlayActivity.this,
                                                REQUEST_ECO,
                                                title,
                                                jArray);
                                dialog.show();
                            }
                        });
            } else {
                buttonEco.setEnabled(false);
            }
        }
    }

    protected void updateCapturedPieces() {
        capturedWhitePieces.removeAllViews();
        capturedBlackPieces.removeAllViews();

        int[] pieceNames = {
            R.string.piece_pawn,
            R.string.piece_knight,
            R.string.piece_bishop,
            R.string.piece_rook,
            R.string.piece_queen
        };
        int piece, turnAt;
        for (turnAt = 0; turnAt < 2; turnAt++) {
            StringBuilder description = new StringBuilder();
            for (piece = 0; piece < 5; piece++) {
                int numCaptured = gameApi.getNumCaptured(turnAt, piece);

                if (numCaptured > 0) {
                    if (description.length() > 0) {
                        description.append(". ");
                    }
                    description.append(
                            getString(
                                    R.string.captured_piece_count,
                                    getString(pieceNames[piece]),
                                    numCaptured));
                    ChessPieceView capturedPiece = new ChessPieceView(this, turnAt, piece, piece);
                    CapturedCountView capturedCountView =
                            numCaptured > 1
                                    ? new CapturedCountView(this, numCaptured, piece, turnAt)
                                    : null;

                    if (turnAt == BoardConstants.BLACK) {
                        capturedBlackPieces.addView(capturedPiece);
                        if (numCaptured > 1) {
                            capturedBlackPieces.addView(capturedCountView);
                        }
                    } else {
                        capturedWhitePieces.addView(capturedPiece);
                        if (numCaptured > 1) {
                            capturedWhitePieces.addView(capturedCountView);
                        }
                    }
                }
            }
            ChessPiecesStackView stack =
                    turnAt == BoardConstants.WHITE ? capturedWhitePieces : capturedBlackPieces;
            int descriptionResource =
                    description.length() == 0
                            ? (turnAt == BoardConstants.WHITE
                                    ? R.string.no_captured_white_pieces
                                    : R.string.no_captured_black_pieces)
                            : (turnAt == BoardConstants.WHITE
                                    ? R.string.captured_white_pieces
                                    : R.string.captured_black_pieces);
            stack.setContentDescription(getString(descriptionResource, description.toString()));
        }
    }

    private boolean canRequestEngineMove() {
        return engineSession != null
                && !engineThinking
                && !gameApi.hasPendingDuckMove()
                && !gameApi.isEnded();
    }

    protected void updateTurnSwitchers() {
        updateTurnIndicator(imageTurnWhite, BoardConstants.WHITE);
        updateTurnIndicator(imageTurnBlack, BoardConstants.BLACK);
    }

    private void updateTurnIndicator(ImageView indicator, int color) {
        if (indicator == null) {
            return;
        }
        boolean engine = vsCPU && color != myTurn;
        boolean onTurn = gameApi.getTurn() == color;
        boolean thinking = onTurn && engineThinking;
        boolean play = onTurn && canRequestEngineMove();
        boolean animate = thinking && !EinkMode.isReduceAnimations();
        ProgressBar spinner = indicator == imageTopTurn ? spinnerTop : spinnerBottom;
        spinner.setVisibility(animate ? View.VISIBLE : View.INVISIBLE);
        indicator.setVisibility(animate ? View.INVISIBLE : View.VISIBLE);
        indicator.setClickable(play);
        indicator.setFocusable(play);
        indicator.setImportantForAccessibility(
                engine || onTurn
                        ? View.IMPORTANT_FOR_ACCESSIBILITY_YES
                        : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        indicator.setContentDescription(
                engine || onTurn
                        ? getString(
                                thinking
                                        ? R.string.engine_thinking_description
                                        : play
                                                ? (engine && enginePausedForHistory
                                                        ? R.string.resume_engine_description
                                                        : R.string.button_engine_play_description)
                                                : R.string.engine_player_description)
                        : null);
        if (thinking) {
            indicator.setImageResource(R.drawable.ic_engine_busy);
        } else if (onTurn) {
            indicator.setImageResource(
                    color == BoardConstants.WHITE
                            ? R.drawable.ic_play_white
                            : R.drawable.ic_play_black);
        } else if (engine) {
            indicator.setImageResource(
                    color == BoardConstants.WHITE
                            ? R.drawable.ic_robot_white
                            : R.drawable.ic_robot_black);
        } else {
            indicator.setImageResource(R.drawable.turnempty);
        }
    }

    protected void toggleEngineProgress(boolean showProgress) {
        engineThinking = showProgress;
        updateTurnSwitchers();
    }

    @Override
    public void OnDialogResult(int requestCode, Bundle data) {
        switch (requestCode) {
            case REQUEST_MENU:
                Intent intent;
                String item = data.getString("item");

                if (item.equals(getString(R.string.menu_game_settings))) {
                    GameSettingsDialog settingsDialog =
                            new GameSettingsDialog(
                                    this,
                                    this,
                                    REQUEST_GAME_SETTINGS,
                                    getPrefs(),
                                    !gameApi.variant().supportsOexEngine());
                    settingsDialog.show();
                } else if (item.equals(getString(R.string.menu_new))) {
                    new NewGameDialog(this, this, REQUEST_NEW_GAME, getPrefs()).show();
                } else if (item.equals(getString(R.string.menu_setup))) {
                    intent = new Intent();
                    intent.setClass(
                            PlayActivity.this, jwtc.android.chess.setup.SetupActivity.class);
                    startActivityForResult(intent, REQUEST_SETUP);
                } else if (item.equals(getString(R.string.menu_analyse_game))) {
                    intent = new Intent(this, AnalyzeActivity.class);
                    intent.putExtra(AnalyzeActivity.EXTRA_PGN, gameApi.exportFullPGN());
                    startActivity(intent);
                } else if (item.equals(getString(R.string.share_chess_link))) {
                    LinkSharing.show(this, gameApi);
                } else if (item.equals(getString(R.string.menu_save_game))) {
                    saveGame();
                } else if (item.equals(getString(R.string.menu_load_game))) {
                    intent = new Intent();
                    intent.setClass(PlayActivity.this, GameSelectionActivity.class);
                    startActivity(intent);
                } else if (item.equals(getString(R.string.menu_set_clock))) {
                    final ClockDialog menuDialog =
                            new ClockDialog(this, this, REQUEST_CLOCK, getPrefs());
                    menuDialog.show();
                } else if (item.equals(getString(R.string.menu_fromclip))) {
                    String s = Clipboard.getStringFromClipboard(this);
                    if (loadImport(gameApi, s, false) || loadImport(gameApi, s, true)) {
                        lGameID = 0;
                        clearClock();
                    } else {
                        showImportFailed(s, false);
                    }
                } else if (item.equals(getString(R.string.menu_clip_pgn))) {
                    copyGameToClipboard();
                } else if (item.equals(getString(R.string.menu_save_game_to_file))) {
                    startSaveGameToFile();
                } else if (item.equals(getString(R.string.menu_save_position_to_file))) {
                    startIntentForSaveDocument(
                            "application/x-chess-fen",
                            "position.fen",
                            REQUEST_SAVE_POSITION_TO_FILE);
                } else if (item.equals(getString(R.string.menu_open_position_file))) {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(i, REQUEST_OPEN_POSITION_FILE);
                } else if (item.equals(getString(R.string.menu_open_game))) {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(i, REQUEST_OPEN_GAME_FILE);
                }

                break;
            case REQUEST_CLOCK:
                updateClockByPrefs(false, localClock.getActivePlayer());
                gameApi.resetForfeitTime();
                break;

            case REQUEST_NEW_GAME:
                Variant variant =
                        Variant.valueOf(
                                data.getString(
                                        NewGameDialog.EXTRA_VARIANT, Variant.STANDARD.name()));
                if (variant == Variant.CHESS_960) {
                    Intent setupIntent =
                            new Intent(
                                    this,
                                    jwtc.android.chess.setup.SetupRandomFischerActivity.class);
                    startActivityForResult(setupIntent, REQUEST_RANDOM_FISCHER);
                } else {
                    myTurn =
                            getPrefs().getBoolean("myTurn", true)
                                    ? BoardConstants.WHITE
                                    : BoardConstants.BLACK;
                    lGameID = 0;
                    gameApi.newGame(variant);
                }
                break;

            case REQUEST_GAME_SETTINGS:
                List<?> previousSettings = engineTurnSettings;
                updateGameSettingsByPrefs();
                updateGUI();
                if (engineTurnSettings.equals(previousSettings)) {
                    // A search that is running stays valid and is left alone.
                    playIfEngineMove();
                } else {
                    restartEngine();
                }
                break;

            case REQUEST_ECO:
                item = data.getString("item");
                MoveResolver.SanMove move = MoveResolver.san(gameApi.legalMoves(), item);
                if (move != null) {
                    offerMove(MoveCandidate.resolved(move.move.packed));
                }
                break;
        }
    }

    @Override
    public void OnClockTime() {
        updateClockViews();
        forfeitFallenFlag();
    }

    private void forfeitFallenFlag() {
        int player = localClock.getFallenFlag();
        if (player != -1) {
            localClock.stopClock();
            gameApi.forfeitOnTime(player);
        }
    }

    private String clockDescription(TextView clock) {
        boolean white = clock == textViewWhiteClockTIme;
        return getString(
                white ? R.string.gameslist_white_description : R.string.gameslist_black_description,
                ClockSpeech.describeRemaining(
                        getResources(),
                        localClock,
                        white ? BoardConstants.WHITE : BoardConstants.BLACK));
    }

    private void updateClockViews() {
        int visibility = localClock.isClockConfigured() ? View.VISIBLE : View.GONE;
        textViewWhiteClockTIme.setVisibility(visibility);
        textViewBlackClockTime.setVisibility(visibility);
        // The clock thread ticks every 500 ms, the displayed time only changes once
        // a second, and the clock of the side not to move does not change at all,
        // so most of these setText calls redrew an unchanged string.
        final String whiteTime = localClock.getWhiteRemainingTime();
        final String blackTime = localClock.getBlackRemainingTime();
        if (!whiteTime.contentEquals(textViewWhiteClockTIme.getText())) {
            textViewWhiteClockTIme.setText(whiteTime);
        }
        if (!blackTime.contentEquals(textViewBlackClockTime.getText())) {
            textViewBlackClockTime.setText(blackTime);
        }

        //        long remaining = myTurn == BoardConstants.WHITE ? localClock.getWhiteRemaining() :
        // localClock.getBlackRemaining();
        //        if (remaining < _TimeWarning * 1000) {
        //            textViewMyClock.setBackgroundColor(0xCCFF0000);
        //            // @TODO spSound.play(soundTickTock, fVolume, fVolume, 1, 0, 1);
        //        } else {
        //            textViewMyClock.setBackgroundColor(Color.TRANSPARENT);
        //        }
    }

    @Override
    protected String timeAnnouncement(Resources resources) {
        return ClockSpeech.describe(
                resources,
                localClock != null && localClock.isClockConfigured() ? localClock : null,
                vsCPU ? myTurn : null);
    }

    @Override
    public void OnTimeWarning(int turn, long remainingMillies) {
        if (turn == myTurn) {
            feedbackTimeWarning(remainingMillies);
        }
    }

    protected void updateClockByPrefs(boolean newGame, int activePlayer) {
        SharedPreferences prefs = getPrefs();
        long increment = prefs.getLong("clockIncrement", 0);
        long whiteRemaining = prefs.getLong("clockWhiteMillies", 0);
        long blackRemaining = prefs.getLong("clockBlackMillies", 0);
        if (newGame) {
            long initialMillis = prefs.getLong("clockInitialMillies", 0);
            whiteRemaining = initialMillis;
            blackRemaining = initialMillis;
        }
        long startTime = prefs.getLong("clockStartTime", 0);
        if (newGame) {
            startTime = System.currentTimeMillis();
        }
        localClock.startClock(increment, whiteRemaining, blackRemaining, activePlayer, startTime);
        updateClockViews();
    }

    /** Leaves the Game just opened without a Clock; {@link #onPause} stores that. */
    private void clearClock() {
        localClock.startClock(0, 0, 0, gameApi.getTurn(), 0);
        updateClockViews();
    }

    protected void updateForNewGame() {
        Log.d(TAG, "updateForNewGame");

        updateClockByPrefs(true, gameApi.getTurn());
        updateGameSettingsByPrefs();

        resetSelectedSquares();
        updateGUI();
    }

    private String getPreferredEngineBackend() {
        return getPrefs().getString("engineBackend", "builtin");
    }

    private void updateActiveEngine() {
        if (engineSession == null) {
            engineSession = EngineSession.forPlay(this, gameApi, this);
        }
        SharedPreferences prefs = getPrefs();
        engineSession.selectForPlay(
                "oex".equals(getPreferredEngineBackend()),
                prefs.getString("oexEngineId", null),
                !gameApi.variant().supportsOexEngine(),
                prefs.getBoolean("quiescentSearchOn", true));
    }

    protected void updateBoardRotation() {
        boolean isRotated =
                flipBoard && myTurn == BoardConstants.WHITE
                        || !flipBoard && myTurn == BoardConstants.BLACK;
        chessBoardView.setRotated(isRotated);

        imageTurnWhite = isRotated ? imageTopTurn : imageBottomTurn;
        imageTurnBlack = isRotated ? imageBottomTurn : imageTopTurn;
        textViewWhitePlayer = isRotated ? textViewTopPlayer : textViewBottomPlayer;
        textViewBlackPlayer = isRotated ? textViewBottomPlayer : textViewTopPlayer;
        textViewWhiteClockTIme = isRotated ? textViewTopClockTime : textViewBottomClockTime;
        textViewBlackClockTime = isRotated ? textViewBottomClockTime : textViewTopClockTime;
        capturedBlackPieces = isRotated ? topPieces : bottomPieces;
        capturedWhitePieces = isRotated ? bottomPieces : topPieces;

        updateGUI();
    }

    protected void switchMinimal(boolean minimal) {
        minimalControls = minimal;
        boardTopLayout.setVisibility(minimal ? View.GONE : View.VISIBLE);
        boardBottomLayout.setVisibility(minimal ? View.GONE : View.VISIBLE);
        layoutHistory.setVisibility(minimal ? View.GONE : View.VISIBLE);
        layoutEco.setVisibility(minimal ? View.GONE : View.VISIBLE);
        switchBlindfold.setVisibility(minimal ? View.GONE : View.VISIBLE);
        switchFlip.setVisibility(minimal ? View.GONE : View.VISIBLE);
        // INVISIBLE, not GONE: this is the stretched column of the controls row
        // (stretchColumns="0"), so removing it collapses the row and drags the
        // menu button in from the right edge. It costs no height either way, the
        // row is already as tall as the buttons.
        // Screen readers announce the moves from this view, and skip it while it is invisible.
        textViewLastMove.setVisibility(
                minimal && !isScreenReaderOn() ? View.INVISIBLE : View.VISIBLE);
        requestBoardLayoutSizingUpdate();
    }

    protected void updateGameSettingsByPrefs() {
        SharedPreferences prefs = getPrefs();

        vsCPU = prefs.getBoolean("opponent", true);
        myTurn = prefs.getBoolean("myTurn", true) ? 1 : 0;

        updateActiveEngine();

        int mode = prefs.getInt("levelMode", EngineApi.LEVEL_TIME);
        String engineId = prefs.getString("oexEngineId", "");
        String eloKey = "oexElo:" + engineId;
        Integer targetElo =
                prefs.getBoolean("oexEloEnabled:" + engineId, false) && prefs.contains(eloKey)
                        ? prefs.getInt(eloKey, 1500)
                        : null;
        engineSession.setTargetElo(targetElo);

        int levelTime = prefs.getInt("level", 2);
        int levelPly = prefs.getInt("levelPly", 2);
        if (!engineSession.isBuiltin()) {
            levelTime = prefs.getInt("oexLevel", levelTime);
            levelPly = prefs.getInt("oexLevelPly", levelPly);
        }
        // Preferences store one-based indices into the thinking-time choices.
        int[] secs = {1, 2, 4, 8, 10, 20, 30, 60, 300};
        levelTime = Math.max(1, Math.min(levelTime, secs.length));

        searchLimit =
                mode != EngineApi.LEVEL_PLY
                        ? SearchLimit.millis(secs[levelTime - 1] * 1000)
                        : SearchLimit.ply(levelPly);

        // Only what the active Engine uses: who plays, which Engine, and how it searches.
        engineTurnSettings =
                engineSession.isBuiltin()
                        ? Arrays.asList(
                                vsCPU,
                                myTurn,
                                searchLimit,
                                prefs.getBoolean("quiescentSearchOn", true))
                        : Arrays.asList(vsCPU, myTurn, searchLimit, engineId, targetElo);

        updateBoardRotation();
        updateLastMove();
    }

    public void saveGame() {
        showSaveGameDialog(lGameID);
    }

    @Override
    protected void saveGameFromDialog(SaveGameDialog.SaveGameResult result) {
        long savedId = saveGame(result.getRecord(), result.createCopy, result.lGameID);
        if (!result.createCopy) {
            // Saving again must update this Game instead of inserting another one.
            lGameID = savedId;
            updatePlayers();
        }
    }

    protected boolean loadGame() {
        if (lGameID > 0) {
            GameRecord record = new GameStore(getContentResolver()).load(lGameID);
            if (record != null && gameApi.loadGame(record)) {
                lGameID = record.id;
                return true;
            }
            Log.d(TAG, "Game not loaded: " + lGameID);
        }
        lGameID = 0;
        return false;
    }

    protected void playIfEngineMove() {
        Log.d(TAG, "playIfEngineMove " + myTurn + " vs " + gameApi.getTurn() + " vsCPU " + vsCPU);
        if (!enginePausedForHistory
                && engineSession != null
                && myTurn != gameApi.getTurn()
                && vsCPU) {
            playIfEngineCanMove();
        }
    }

    protected void playIfEngineCanMove() {
        Log.d(
                TAG,
                "playIfEngineCanMove t "
                        + gameApi.getTurn()
                        + " myt "
                        + myTurn
                        + " duck "
                        + gameApi.getDuckPos()
                        + " - "
                        + gameApi.getMyDuckPos());
        if (engineSession != null
                && engineSession.isReady()
                && !gameApi.isEnded()
                && (gameApi.getDuckPos() == -1
                        || gameApi.getDuckPos() != -1 && gameApi.getMyDuckPos() != -1)) {

            ArrayList<Integer> moves = ecoService.getAvailableMoves();

            if (gameApi.variant().hasOpeningBook() && moves.size() > 0) {
                int r = (int) (Math.random() * moves.size());
                Log.d(TAG, "Eco moves " + moves.size() + ", " + r);
                gameApi.move(moves.get(r), -1);
            } else {
                engineSession.play(searchLimit);
            }
        }
    }

    protected void showInfoBalloon(View anchor) {
        View viewInfoBalloon =
                LayoutInflater.from(anchor.getContext()).inflate(R.layout.info_balloon, null);

        textViewInfoBalloon = viewInfoBalloon.findViewById(R.id.TextViewInfo);
        textViewInfoBalloon.setText("");

        popupWindowInfoBalloon =
                new PopupWindow(
                        viewInfoBalloon,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        false);

        popupWindowInfoBalloon.setOutsideTouchable(false);
        // popupWindowInfoBalloon.setElevation(10f);
        popupWindowInfoBalloon.setTouchable(false);
        popupWindowInfoBalloon.setClippingEnabled(false);
        popupWindowInfoBalloon.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);

        // Calculate anchor position
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);

        viewInfoBalloon.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);

        int x = location[0] + anchor.getWidth();
        int y = location[1] /*+ (anchor.getHeight() / 2)
                - (viewInfoBalloon.getMeasuredHeight() / 2)*/;

        popupWindowInfoBalloon.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
    }

    protected void hideInfoBalloon() {
        if (popupWindowInfoBalloon != null && popupWindowInfoBalloon.isShowing()) {
            popupWindowInfoBalloon.dismiss();
        }
    }
}
