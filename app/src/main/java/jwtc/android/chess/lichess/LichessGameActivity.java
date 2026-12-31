package jwtc.android.chess.lichess;

import static jwtc.android.chess.helpers.ActivityHelper.pulseAnimation;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.core.view.ViewCompat;
import com.google.android.flexbox.FlexboxLayout;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import java.util.List;
import java.util.function.Consumer;
import jwtc.android.chess.R;
import jwtc.android.chess.activities.ChessBoardActivity;
import jwtc.android.chess.analyze.AnalyzeActivity;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.lichess.models.GameFull;
import jwtc.android.chess.lichess.models.PuzzleAndGame;
import jwtc.android.chess.lichess.models.PuzzleBatchSolveRound;
import jwtc.android.chess.lichess.models.PuzzleGlicko;
import jwtc.android.chess.moveintake.MoveCandidate;
import jwtc.android.chess.moveintake.MoveIntake;
import jwtc.android.chess.moveintake.MoveOutcome;
import jwtc.android.chess.play.MoveEntry;
import jwtc.android.chess.play.SaveGameDialog;
import jwtc.android.chess.services.ClockListener;
import jwtc.android.chess.services.ClockSpeech;
import jwtc.android.chess.services.LocalClockApi;
import jwtc.chess.LegalMove;
import jwtc.chess.Move;
import jwtc.chess.MoveResolver;
import jwtc.chess.Pos;
import jwtc.chess.board.BoardConstants;

/**
 * The board screen for both online play and puzzles (they share one layout and differ only in the
 * visible control strip). Launched by the lobby with either {@link #EXTRA_GAME_ID} or the puzzle
 * extras; on a bare relaunch it restores from the shared api's view mode. Extends {@link
 * ChessBoardActivity} for the board plumbing and reuses {@link LichessSession} for the
 * service-owned api.
 */
public class LichessGameActivity extends ChessBoardActivity
        implements LichessApi.LichessApiListener, ClockListener, LichessSession.Callbacks {
    private static final String TAG = "LichessGameActivity";

    public static final String EXTRA_GAME_ID = "gameId";
    public static final String EXTRA_PUZZLE_ANGLE = "puzzleAngle";
    public static final String EXTRA_PUZZLE_DIFFICULTY = "puzzleDifficulty";
    public static final String EXTRA_PUZZLE_RATED = "puzzleRated";

    private final LichessSession session = new LichessSession(this);
    private final LichessRetryDialog retryDialog = new LichessRetryDialog();
    private AlertDialog gameStartDialog;
    private LichessApi lichessApi;
    private LocalClockApi localClockApi;
    private String clockGameId;

    private LinearLayout layoutGameActions, layoutPuzzleControls;
    private boolean moveConfirmationVisible;
    private FlexboxLayout layoutSave;
    private SwitchMaterial switchConfirmMoves, switchAllowTakebacks;
    private LinearLayout layoutTakeback;
    private TextView textViewTakeback;
    private MaterialButton buttonTakeback, buttonDeclineTakeback;
    private ImageView imageTurnOpp, imageTurnMe;
    private TextView textViewClockOpp, textViewPlayerOpp, textViewRatingOpp;
    private TextView textViewClockMe, textViewPlayerMe, textViewRatingMe;
    private TextView textViewLastMove, textViewStatus, textViewOfferDraw;
    private MaterialButton buttonDraw, buttonResign, buttonConfirmMove, buttonCancelMove;
    private MoveCandidate pendingMove;
    private LichessGameStateSnapshot pendingMoveOrigin;
    private MaterialButton buttonPuzzleShow, buttonPuzzleNext, buttonPuzzleRetry;
    private MoveEntry moveEntry;
    private boolean moveEntryActive;

    // The launch request. currentGameId is durable and is updated when a new pairing (round N+1)
    // auto-opens, so it is persisted across rotation (not just re-read from the launch intent).
    private String currentGameId;
    private String puzzleAngle, puzzleDifficulty;
    private boolean puzzleRated;
    // True only for a genuinely fresh launch (not a rotation/process-recreation). Used to decide
    // whether to honor the launch extras vs. restore in-progress api state on first connect.
    private boolean freshLaunch;
    private boolean firstConnect = true;
    private boolean reconnectGameOnResume;
    private boolean executingPremove;
    private int premoveInputRevision;
    private MaterialButton buttonCancelPremoves;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.d(TAG, "onCreate");
        setContentView(R.layout.lichess_play);
        ActivityHelper.fixPaddings(this, findViewById(R.id.ICSPlay));

        freshLaunch = savedInstanceState == null;
        Intent intent = getIntent();
        // currentGameId can change after launch (round N+1), so prefer the saved value on
        // recreation.
        currentGameId =
                savedInstanceState != null && savedInstanceState.containsKey(EXTRA_GAME_ID)
                        ? savedInstanceState.getString(EXTRA_GAME_ID)
                        : intent.getStringExtra(EXTRA_GAME_ID);
        puzzleAngle = intent.getStringExtra(EXTRA_PUZZLE_ANGLE);
        puzzleDifficulty = intent.getStringExtra(EXTRA_PUZZLE_DIFFICULTY);
        puzzleRated = intent.getBooleanExtra(EXTRA_PUZZLE_RATED, false);

        buttonResign = findViewById(R.id.ButtonResign);
        buttonResign.setOnClickListener(
                v -> {
                    String gameId = lichessApi == null ? null : lichessApi.getOngoingGameId();
                    if (gameId == null) {
                        return;
                    }
                    openConfirmDialog(
                            getString(R.string.lichess_confirm_resign),
                            getString(R.string.lichess_play_button_resign),
                            getString(R.string.button_cancel),
                            () -> {
                                if (canSendGameAction()) {
                                    lichessApi.resign(gameId);
                                }
                            },
                            null);
                });
        buttonResign.setEnabled(false);

        buttonCancelMove = findViewById(R.id.ButtonCancelMove);
        buttonCancelMove.setOnClickListener(
                v -> {
                    cancelMoveConfirmation();
                    rebuildBoard();
                });

        buttonCancelPremoves = findViewById(R.id.ButtonCancelPremoves);
        buttonCancelPremoves.setOnClickListener(
                v -> {
                    clearPremove();
                    if (!lichessApi.isMoveSubmissionPending()) {
                        cancelMoveConfirmation();
                    }
                    onPremovesCancelled();
                });
        buttonDraw = findViewById(R.id.ButtonDraw);
        buttonDraw.setEnabled(false);
        buttonConfirmMove = findViewById(R.id.ButtonConfirmMove);

        MaterialButton buttonSaveToFile = findViewById(R.id.ButtonSaveToFile);
        buttonSaveToFile.setOnClickListener(v -> startSaveGameToFile());
        MaterialButton buttonSaveToDatabase = findViewById(R.id.ButtonSaveToDatabase);
        buttonSaveToDatabase.setOnClickListener(
                v -> {
                    SaveGameDialog saveDialog =
                            new SaveGameDialog(this, gameApi, 0, this::saveGameFromDialog);
                    saveDialog.show();
                });

        findViewById(R.id.ButtonAnalyseGame)
                .setOnClickListener(
                        v -> {
                            if (lichessApi == null || lichessApi.isOngoingGameInProgress()) {
                                return;
                            }
                            Intent analysisIntent = new Intent(this, AnalyzeActivity.class);
                            analysisIntent.putExtra(
                                    AnalyzeActivity.EXTRA_PGN, gameApi.exportFullPGN());
                            startActivity(analysisIntent);
                        });

        layoutTakeback = findViewById(R.id.LayoutTakeback);
        textViewTakeback = findViewById(R.id.TextViewTakeback);
        buttonTakeback = findViewById(R.id.ButtonTakeback);
        buttonDeclineTakeback = findViewById(R.id.ButtonDeclineTakeback);
        buttonTakeback.setOnClickListener(
                v -> {
                    if (lichessApi != null) {
                        cancelMoveConfirmation();
                        clearPremove();
                        lichessApi.takeback(true);
                    }
                });
        buttonDeclineTakeback.setOnClickListener(
                v -> {
                    if (lichessApi != null) {
                        lichessApi.takeback(false);
                    }
                });
        switchAllowTakebacks = findViewById(R.id.SwitchAllowTakebacks);
        switchAllowTakebacks.setChecked(
                getPrefs().getBoolean(LichessApi.PREF_ALLOW_TAKEBACKS, false));
        switchAllowTakebacks.setOnCheckedChangeListener(
                (button, checked) -> {
                    getPrefs().edit().putBoolean(LichessApi.PREF_ALLOW_TAKEBACKS, checked).apply();
                    if (lichessApi != null) {
                        lichessApi.setAllowTakebacks(checked);
                    }
                    updateTakebackControls();
                });

        switchConfirmMoves = findViewById(R.id.SwitchConfirmMoves);
        switchSound = findViewById(R.id.SwitchSound);
        switchMoveToSpeech = findViewById(R.id.SwitchSpeech);
        switchAccessibilityDrag = findViewById(R.id.SwitchAccessibilityDrag);

        layoutGameActions = findViewById(R.id.LayoutGameActions);
        layoutSave = findViewById(R.id.LayoutSave);
        layoutPuzzleControls = findViewById(R.id.LayoutPuzzleControls);

        buttonPuzzleShow = findViewById(R.id.ButtonPuzzleShow);
        buttonPuzzleShow.setOnClickListener(v -> lichessApi.showNextSolutionMove());
        buttonPuzzleNext = findViewById(R.id.ButtonPuzzleNext);
        buttonPuzzleNext.setOnClickListener(
                v -> {
                    if (lichessApi != null) {
                        lichessApi.nextPuzzle();
                        updatePuzzleNext();
                    }
                });
        buttonPuzzleRetry = findViewById(R.id.ButtonPuzzleRetry);
        buttonPuzzleRetry.setVisibility(View.GONE);
        buttonPuzzleRetry.setOnClickListener(v -> lichessApi.retryPuzzle());

        imageTurnOpp = findViewById(R.id.ImageTopTurn);
        textViewClockOpp = findViewById(R.id.TextViewClockOpp);
        textViewPlayerOpp = findViewById(R.id.TextViewPlayerOpp);
        textViewRatingOpp = findViewById(R.id.TextViewRatingOpp);

        imageTurnMe = findViewById(R.id.ImageBottomTurn);
        textViewClockMe = findViewById(R.id.TextViewClockMe);
        textViewPlayerMe = findViewById(R.id.TextViewPlayerMe);
        textViewRatingMe = findViewById(R.id.TextViewRatingMe);
        describeClock(textViewClockOpp, () -> clockDescription(false));
        describeClock(textViewClockMe, () -> clockDescription(true));
        // Screen readers read each player as one item.
        ViewCompat.setScreenReaderFocusable(findViewById(R.id.play_board_top), true);
        ViewCompat.setScreenReaderFocusable(findViewById(R.id.play_board_bottom), true);

        textViewLastMove = findViewById(R.id.TextViewLastMove);
        textViewStatus = findViewById(R.id.TextViewStatus);
        textViewOfferDraw = findViewById(R.id.TextViewOfferDraw);
        textViewWhitePieces = findViewById(R.id.TextViewWhitePieces);
        textViewBlackPieces = findViewById(R.id.TextViewBlackPieces);

        moveEntry = new MoveEntry(this);

        View boardAreaLayout = findViewById(R.id.board_area);
        if (boardAreaLayout == null) {
            boardAreaLayout = findViewById(R.id.includeboard);
        }
        initBoardLayoutSizing(
                findViewById(R.id.ICSPlay),
                boardAreaLayout,
                findViewById(R.id.play_controls),
                findViewById(R.id.play_board_top),
                findViewById(R.id.play_board_bottom));
        afterCreate();
    }

    // The single LichessApi is owned by LichessService and arrives asynchronously; the clock (which
    // wraps the api) is (re)created here. Each service bind yields a fresh api and clock.
    @Override
    protected void onGameApiReady() {
        super.onGameApiReady();
        localClockApi = new LocalClockApi(gameApi);
        localClockApi.addListener(this);
    }

    @Override
    public void onLichessApiReady(LichessApi api) {
        gameApi = api;
        lichessApi = api;
        cancelMoveConfirmation();
        onGameApiReady();
        lichessApi.setApiListener(this);
        lichessApi.setAllowTakebacks(switchAllowTakebacks.isChecked());
        // The shared api is (re)created unauthenticated when the service starts (e.g. this screen
        // triggered it on resume). Authenticate first if needed; onAuthenticate opens the view.
        if (lichessApi.getUser() != null) {
            openInitialView();
            openPendingGameStart();
        } else {
            lichessApi.resume();
        }
    }

    @Override
    public void onAuthenticate(String user) {
        if (user != null) {
            openInitialView();
            openPendingGameStart();
        } else {
            // No session; the lobby owns login, so bail back to it.
            finish();
        }
    }

    @Override
    public void onAccountUnreachable() {
        retryDialog.show(
                this,
                getString(R.string.lichess_unreachable),
                () -> {
                    if (lichessApi != null) {
                        lichessApi.resume();
                    }
                },
                this::finish);
    }

    @Override
    public void onLichessApiLost() {
        moveEntry.update(null, null);
        if (lichessApi != null) {
            lichessApi.clearApiListener(this);
        }
    }

    // Decide what to show on every (re)connect.
    //  - On a fresh launch we honor the launch extras (open the requested game, or fetch a fresh
    //    puzzle) even if the shared api still holds a previous game's state.
    //  - On a reconnect (rotation/background) we restore: a game re-opens from the durable
    //    currentGameId; a surviving api restores an in-progress puzzle/game; a torn-down api falls
    //    back to re-fetching a puzzle from the launch extras.
    // Nothing to show -> back to the lobby.
    private void openInitialView() {
        if (lichessApi.getUser() == null) {
            finish();
            return;
        }
        boolean honorExtras = freshLaunch && firstConnect;
        firstConnect = false;

        if (honorExtras) {
            if (currentGameId != null) {
                openGame(currentGameId);
                return;
            }
            if (puzzleAngle != null) {
                lichessApi.fetchPuzzle(puzzleAngle, puzzleDifficulty, null, puzzleRated);
                return;
            }
        }

        if (currentGameId != null) {
            openGame(currentGameId);
            return;
        }
        int mode = lichessApi.getViewMode();
        if (mode == LichessApi.VIEW_PUZZLE) {
            displayPuzzle();
            rebuildBoard();
            restorePuzzleProgress();
            return;
        }
        if (mode == LichessApi.VIEW_PLAY && lichessApi.getOngoingGameId() != null) {
            openGame(lichessApi.getOngoingGameId());
            return;
        }
        if (puzzleAngle != null) {
            lichessApi.fetchPuzzle(puzzleAngle, puzzleDifficulty, null, puzzleRated);
            return;
        }
        finish();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        // currentGameId may differ from the launch intent (round N+1 auto-open); preserve it.
        outState.putString(EXTRA_GAME_ID, currentGameId);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!session.bind(this)) {
            Log.e(TAG, "Failed to bind LichessService");
            Toast.makeText(this, R.string.lichess_service_unavailable, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        SharedPreferences prefs = getPrefs();
        hideMoveConfirmation();
        layoutSave.setVisibility(isFinishedGameOnBoard() ? View.VISIBLE : View.GONE);
        boolean puzzleActive = false;
        if (lichessApi != null) {
            lichessApi.setApiListener(this);
            // The outcome of a request that ended while paused had no screen to report to.
            if (lichessApi.getUser() == null) {
                if (!lichessApi.isAuthenticating()) {
                    lichessApi.resume();
                }
            } else if (firstConnect
                    || (currentGameId == null
                            && lichessApi.getViewMode() == LichessApi.VIEW_NONE
                            && !lichessApi.isPuzzleLoading())) {
                openInitialView();
            }
            puzzleActive = lichessApi.getViewMode() == LichessApi.VIEW_PUZZLE;
            if (puzzleActive) {
                restorePuzzleProgress();
            }
            openPendingGameStart();
            if (reconnectGameOnResume && session.isConnected()) {
                lichessApi.openGameStream(currentGameId);
            }
        }
        reconnectGameOnResume = false;
        updateGameActions();
        showLostConnection();
        layoutPuzzleControls.setVisibility(puzzleActive ? View.VISIBLE : View.GONE);
        switchConfirmMoves.setChecked(prefs.getBoolean("lichess_confirm_moves", false));
        switchAllowTakebacks.setChecked(prefs.getBoolean(LichessApi.PREF_ALLOW_TAKEBACKS, false));
        updateTakebackControls();
        moveEntryActive = true;
        updateMoveEntry();
    }

    private boolean isFinishedGameOnBoard() {
        return lichessApi != null
                && lichessApi.getViewMode() == LichessApi.VIEW_PLAY
                && currentGameId != null
                && currentGameId.equals(lichessApi.getOngoingGameId())
                && lichessApi.isGameFinished(currentGameId);
    }

    @Override
    protected void onPause() {
        moveEntryActive = false;
        retryDialog.dismiss();
        closeGameStartDialog();
        cancelMoveConfirmation();
        moveEntry.reset();
        textToSpeech.cancelRequestedSpeech();
        clockGameId = null;
        clearPremove();
        super.onPause();
        if (lichessApi != null) {
            reconnectGameOnResume =
                    lichessApi.getUser() != null
                            && currentGameId != null
                            && !lichessApi.isGameFinished(currentGameId);
            lichessApi.clearApiListener(this);
            if (isFinishing()) {
                lichessApi.leaveBoard();
            }
        }
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putBoolean("lichess_confirm_moves", switchConfirmMoves.isChecked());
        editor.commit();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Detach from the shared api before unbinding (it can outlive us on a fast rebind, e.g.
        // rotation), then drop stale references; a fresh api arrives on the next onLichessApiReady.
        if (localClockApi != null) {
            localClockApi.stopClock();
        }
        if (gameApi != null) {
            gameApi.removeListener(this);
            if (localClockApi != null) {
                gameApi.removeListener(localClockApi);
            }
        }
        session.unbind(this);
        reconnectGameOnResume = false;
        gameApi = null;
        lichessApi = null;
        localClockApi = null;
    }

    protected void openGame(String gameId) {
        cancelMoveConfirmation();
        reconnectGameOnResume = false;
        moveEntry.reset();
        clearPremove();
        if (!gameId.equals(currentGameId)) {
            clearClock();
        }
        currentGameId = gameId;
        // The first update of the requested game enables these again.
        buttonDraw.setEnabled(false);
        buttonResign.setEnabled(false);
        updateGameActions();
        layoutPuzzleControls.setVisibility(View.GONE);
        lichessApi.game(gameId);
        displayPlay();
    }

    /** Correspondence Games have no Clock, so the times of an earlier Game must not stay. */
    private void clearClock() {
        clockGameId = null;
        localClockApi.stopClock();
        textViewClockOpp.setText("");
        textViewClockMe.setText("");
    }

    protected void displayPlay() {
        textViewLastMove.setText("");
        textViewStatus.setText("");
        textViewOfferDraw.setText("");
        textViewOfferDraw.setVisibility(View.VISIBLE);
        textViewClockOpp.setVisibility(View.VISIBLE);
        textViewClockMe.setVisibility(View.VISIBLE);
        updateGameActions();
        layoutPuzzleControls.setVisibility(View.GONE);
        showLostConnection();
    }

    protected void displayPuzzle() {
        cancelMoveConfirmation();
        textToSpeech.cancelRequestedSpeech();
        clockGameId = null;
        moveEntry.reset();
        updateMoveEntry();
        clearPremove();
        textViewLastMove.setText("");
        textViewStatus.setText("");
        textViewOfferDraw.setText("");
        textViewOfferDraw.setVisibility(View.GONE);
        textViewPlayerMe.setText(lichessApi.getUser());
        textViewPlayerOpp.setText("");
        textViewRatingOpp.setText(lichessApi.getPuzzleId());
        textViewRatingOpp.setContentDescription(null);
        textViewClockOpp.setVisibility(View.GONE);
        textViewClockMe.setVisibility(View.GONE);
        updateGameActions();
        layoutSave.setVisibility(View.GONE);
        layoutPuzzleControls.setVisibility(View.VISIBLE);
        buttonPuzzleShow.setEnabled(true);
        buttonPuzzleNext.setEnabled(false);
        buttonPuzzleRetry.setVisibility(View.GONE);
        correctPosition = -1;
        wrongPosition = -1;
    }

    // --- LichessApiListener (game + puzzle callbacks) ---

    @Override
    public void onGameInit() {
        // A new pairing (e.g. round N+1) while the board is up: switch to it if appropriate.
        openPendingGameStart();
    }

    private void openPendingGameStart() {
        if (lichessApi == null) {
            return;
        }
        LichessApi.PendingGameStart announced = lichessApi.getPendingGameStart();
        if (announced != null
                && announced.canOpen()
                && lichessApi.getViewMode() == LichessApi.VIEW_PUZZLE) {
            askToLeavePuzzle(announced);
            return;
        }
        LichessApi.PendingGameStart gameStart = lichessApi.consumePendingGameStart();
        if (gameStart == null) {
            return;
        }
        if (gameStart.canOpen()) {
            openGame(gameStart.gameId);
        } else if (gameStart.unplayableVariant != null) {
            Toast.makeText(
                            this,
                            getString(
                                    R.string.lichess_game_variant_not_supported,
                                    gameStart.unplayableVariant),
                            Toast.LENGTH_LONG)
                    .show();
        } else {
            Toast.makeText(this, R.string.lichess_game_not_board_compatible, Toast.LENGTH_LONG)
                    .show();
        }
    }

    /** The game stays pending until the user answers, so the question returns with the screen. */
    private void askToLeavePuzzle(LichessApi.PendingGameStart gameStart) {
        if (gameStartDialog != null) {
            return;
        }
        gameStartDialog =
                new ChessAlertDialogBuilder(this)
                        .setMessage(
                                gameStart.opponent.isEmpty()
                                        ? getString(R.string.lichess_game_started)
                                        : getString(
                                                R.string.lichess_game_started_against,
                                                gameStart.opponent))
                        .setPositiveButton(
                                R.string.gameslist_open,
                                (dialog, which) -> {
                                    gameStartDialog = null;
                                    if (lichessApi != null
                                            && lichessApi.consumePendingGameStart() != null) {
                                        openGame(gameStart.gameId);
                                    }
                                })
                        .setNegativeButton(
                                R.string.button_cancel, (dialog, which) -> dialog.cancel())
                        .setOnCancelListener(
                                dialog -> {
                                    gameStartDialog = null;
                                    if (lichessApi != null) {
                                        lichessApi.dismissPendingGameStart();
                                    }
                                })
                        .create();
        gameStartDialog.setCanceledOnTouchOutside(false);
        gameStartDialog.show();
    }

    private void closeGameStartDialog() {
        if (gameStartDialog != null) {
            gameStartDialog.dismiss();
            gameStartDialog = null;
        }
    }

    @Override
    public void onGameUpdate(GameFull gameFull) {
        updateTakebackControls();
        int myTurn = lichessApi.getMyTurn();
        int turn = lichessApi.getTurn();
        boolean playAsWhite = myTurn == BoardConstants.WHITE;
        boolean isStarted = gameFull.state.status.equals("started");
        if (!isStarted && lichessApi.hasPremoves()) {
            clearPremove();
            updateSelectedSquares();
        }
        textViewPlayerOpp.setText(playAsWhite ? gameFull.black.name : gameFull.white.name);
        textViewPlayerMe.setText(playAsWhite ? gameFull.white.name : gameFull.black.name);

        showRating(textViewRatingOpp, playAsWhite ? gameFull.black.rating : gameFull.white.rating);
        showRating(textViewRatingMe, playAsWhite ? gameFull.white.rating : gameFull.black.rating);

        clockGameId = gameFull.clock == null ? null : gameFull.id;
        if (gameFull.clock != null) {
            localClockApi.startClock(
                    gameFull.clock.increment,
                    gameFull.state.wtime,
                    gameFull.state.btime,
                    turn,
                    isStarted ? System.currentTimeMillis() : 0);
            if (!isStarted) {
                OnClockTime();
            }
        } else {
            clearClock();
        }
        buttonDraw.setEnabled(isStarted);
        buttonResign.setEnabled(isStarted);

        layoutSave.setVisibility(isStarted ? View.GONE : View.VISIBLE);

        updateGameStateMessage(gameResultMessage(gameFull));

        boolean isDrawOffer =
                isStarted && (playAsWhite ? gameFull.state.bdraw : gameFull.state.wdraw);
        if (isDrawOffer) {
            String message = getString(R.string.lichess_opponent_offers_draw);
            if (!message.equals(textViewOfferDraw.getText().toString())) {
                // Show the offer immediately; announce it once, after its sound finishes.
                textViewOfferDraw.setAccessibilityLiveRegion(
                        textToSpeech.isEnabled()
                                ? View.ACCESSIBILITY_LIVE_REGION_NONE
                                : View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
                textViewOfferDraw.setText(message);
                sounds.playNotification(() -> textToSpeech.queueSpeech(message));
            }
            pulseAnimation(buttonDraw, 1.05f, 1);
            buttonDraw.setOnClickListener(v -> sendDraw(gameFull.id));
        } else {
            textViewOfferDraw.setText("");
            buttonDraw.setOnClickListener(
                    v ->
                            openConfirmDialog(
                                    getString(R.string.lichess_confirm_offer_draw),
                                    getString(R.string.lichess_play_button_draw),
                                    getString(R.string.button_cancel),
                                    () -> sendDraw(gameFull.id),
                                    null));
        }
        onPremovesChanged();
        executePremoveIfReady();
    }

    private void sendDraw(String gameId) {
        if (canSendGameAction()) {
            lichessApi.draw(gameId, true);
        }
    }

    /** The connection can be lost while the user is still asked to confirm the action. */
    private boolean canSendGameAction() {
        if (isReconnecting()) {
            Toast.makeText(this, R.string.lichess_game_reconnecting, Toast.LENGTH_LONG).show();
            return false;
        }
        return lichessApi != null;
    }

    @Override
    public void onGameFinish() {
        cancelMoveConfirmation();
        textViewOfferDraw.setText("");
        layoutTakeback.setVisibility(View.GONE);
        textViewTakeback.setVisibility(View.GONE);
        clearPremove();
        updateSelectedSquares();
        localClockApi.stopClock();
    }

    /**
     * The board stays open, but nothing can be sent until the game is updated again. The clock runs
     * on, as it does on Lichess, and that update corrects it.
     */
    @Override
    public void onGameConnectionLost() {
        if (lichessApi.isMoveSubmissionPending()) {
            onMoveSubmissionUncertain();
        } else {
            cancelMoveConfirmation();
        }
        moveEntry.reset();
        clearPremove();
        selectPosition(-1);
        updateGameActions();
        updateMoveEntry();
        showLostConnection();
    }

    @Override
    public void onGameConnectionRestored() {
        updateConnectionMessage(R.string.lichess_game_reconnected);
    }

    @Override
    public void onGameRefused() {
        cancelMoveConfirmation();
        moveEntry.reset();
        clearPremove();
        Toast.makeText(this, R.string.lichess_game_refused, Toast.LENGTH_LONG).show();
        finish();
    }

    private boolean isReconnecting() {
        return lichessApi != null && lichessApi.isGameConnectionLost();
    }

    /** The next update of the game enables the buttons and removes the message. */
    private void showLostConnection() {
        if (isReconnecting()) {
            buttonDraw.setEnabled(false);
            buttonResign.setEnabled(false);
            updateConnectionMessage(R.string.lichess_game_reconnecting);
        }
    }

    /** Announces the message once, after the speech about the moves. */
    private void updateConnectionMessage(int messageId) {
        String message = getString(messageId);
        if (message.equals(textViewStatus.getText().toString())) {
            return;
        }
        textViewStatus.setAccessibilityLiveRegion(
                textToSpeech.isEnabled()
                        ? View.ACCESSIBILITY_LIVE_REGION_NONE
                        : View.ACCESSIBILITY_LIVE_REGION_POLITE);
        textViewStatus.setText(message);
        textToSpeech.queueSpeech(message);
    }

    @Override
    protected void updateTextViewOrSpeech(TextView textView, String text) {
        // The sound that precedes "game ready" can end after the connection has been lost.
        if (textView == textViewStatus && isReconnecting()) {
            return;
        }
        super.updateTextViewOrSpeech(textView, text);
    }

    @Override
    public void onInvalidMove(String reason) {
        cancelMoveConfirmation();
        updateMoveEntry();
        clearPremove();
        updateSelectedSquares();
        if (reason != null && !reason.isEmpty()) {
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onPuzzle(PuzzleAndGame puzzle) {
        displayPuzzle();
    }

    @Override
    public void onPuzzleRequestFailed(String error) {
        String message = error == null ? getString(R.string.ics_error) : error;
        if (lichessApi.getViewMode() == LichessApi.VIEW_PUZZLE) {
            updatePuzzleNext();
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            return;
        }
        retryDialog.show(
                this,
                message,
                () -> {
                    if (lichessApi != null) {
                        openInitialView();
                    }
                },
                this::finish);
    }

    @Override
    public void onPuzzleRating(PuzzleGlicko glicko) {
        showRating(textViewRatingMe, (int) glicko.rating);
    }

    private void showRating(TextView view, int rating) {
        view.setText(String.valueOf(rating));
        view.setContentDescription(
                getString(
                        R.string.lichess_challenge_dialog_message_rating, String.valueOf(rating)));
    }

    private String clockDescription(boolean mine) {
        if (lichessApi == null) {
            return null;
        }
        boolean white = (lichessApi.getMyTurn() == BoardConstants.WHITE) == mine;
        return ClockSpeech.describeRemaining(
                getResources(),
                clockGameId == null ? null : localClockApi,
                white ? BoardConstants.WHITE : BoardConstants.BLACK);
    }

    @Override
    public void onPuzzleSolve(PuzzleBatchSolveRound solveRound, PuzzleGlicko glicko) {
        if (glicko != null) {
            onPuzzleRating(glicko);
            String diffStr =
                    solveRound.ratingDiff >= 0
                            ? "+" + solveRound.ratingDiff
                            : "" + solveRound.ratingDiff;
            String msg =
                    solveRound.win
                            ? getString(R.string.lichess_puzzle_solved_rated, diffStr)
                            : getString(R.string.lichess_puzzle_solved_hint_rated, diffStr);
            updateGameStateMessage(msg);
        }
    }

    @Override
    public void onPuzzleMoveCorrect() {
        wrongPosition = -1;
        buttonPuzzleRetry.setVisibility(lichessApi.canRetryPuzzle() ? View.VISIBLE : View.GONE);
        rebuildBoard();
        updateGameStateMessage(getString(R.string.puzzle_correct_move));
    }

    @Override
    public void onPuzzleMoveFailed() {
        buttonPuzzleShow.setEnabled(false);
        buttonPuzzleRetry.setVisibility(View.VISIBLE);
        updatePuzzleNext();
        updateGameStateMessage(getString(R.string.lichess_puzzle_move_failed));
    }

    @Override
    public void onPuzzleUnexpectedMove(String sMove, int toPos) {
        wrongPosition = toPos;
        rebuildBoard();
        buttonPuzzleRetry.setVisibility(View.VISIBLE);
        feedbackIllegalMove();
        updateGameStateMessage(sMove + " " + getString(R.string.puzzle_not_correct_move));
    }

    @Override
    public void onPuzzleRetried() {
        displayPuzzle();
        rebuildBoard();
    }

    @Override
    public void onPuzzleCompleted(int toPos) {
        correctPosition = toPos;
        rebuildBoard();
        updatePuzzleNext();
    }

    /** Next is unavailable while the puzzle is unsolved and while its successor is loading. */
    private void updatePuzzleNext() {
        buttonPuzzleNext.setEnabled(
                !lichessApi.isPuzzleLoading()
                        && (lichessApi.isPuzzleComplete() || lichessApi.hasPuzzleMoveFailed()));
    }

    private void restorePuzzleProgress() {
        buttonPuzzleRetry.setVisibility(lichessApi.canRetryPuzzle() ? View.VISIBLE : View.GONE);
        if (lichessApi.hasPuzzleMoveFailed()) {
            onPuzzleMoveFailed();
        } else if (lichessApi.isPuzzleComplete()) {
            onPuzzleCompleted(Move.getTo(lichessApi.getMyMove()));
        }
    }

    @Override
    public boolean previewsMoveConfirmation() {
        return lichessApi != null
                && lichessApi.getViewMode() == LichessApi.VIEW_PLAY
                && switchConfirmMoves.isChecked();
    }

    @Override
    protected MoveIntake moveIntake() {
        if (lichessApi == null) {
            return candidate -> MoveOutcome.rejected(MoveOutcome.Reason.NOT_READY);
        }
        boolean confirmMoves = switchConfirmMoves.isChecked();
        switch (lichessApi.getViewMode()) {
            case LichessApi.VIEW_PLAY:
                return new LichessGameMoveIntake(
                        lichessApi,
                        lichessApi.isOngoingGameInProgress() && !isReconnecting(),
                        confirmMoves,
                        !executingPremove);
            case LichessApi.VIEW_PUZZLE:
                return new LichessPuzzleMoveIntake(
                        lichessApi, lichessApi.isPuzzleAwaitingMove(), confirmMoves);
            default:
                return candidate -> MoveOutcome.rejected(MoveOutcome.Reason.NOT_READY);
        }
    }

    @Override
    public MoveOutcome offerMove(MoveCandidate candidate) {
        if (lichessApi != null
                && lichessApi.getViewMode() == LichessApi.VIEW_PLAY
                && (pendingMove != null
                        || lichessApi.hasMovePreview()
                        || (lichessApi.isMoveSubmissionPending()
                                && !lichessApi.isCollectingPremoves()))) {
            return MoveOutcome.rejected(MoveOutcome.Reason.NOT_READY);
        }
        if (lichessApi != null && lichessApi.isCollectingPremoves()) {
            MoveOutcome outcome = moveIntake().offer(candidate);
            int revision = premoveInputRevision;
            LichessGameStateSnapshot origin = lichessApi.currentGameSnapshot();
            String fen = lichessApi.getDisplayedPosition().getFEN();
            Consumer<MoveCandidate> answer =
                    chosen -> {
                        LichessGameStateSnapshot current = lichessApi.currentGameSnapshot();
                        if (revision == premoveInputRevision
                                && current != null
                                && current.samePositionAs(origin)
                                && fen.equals(lichessApi.getDisplayedPosition().getFEN())) {
                            offerMove(chosen);
                        }
                    };
            switch (outcome.kind()) {
                case NEEDS_PROMOTION:
                    promotionDialog(piece -> answer.accept(candidate.withPromotion(piece))).show();
                    break;
                case NEEDS_CASTLE_CHOICE:
                    openConfirmDialog(
                            getString(R.string.title_castle),
                            getString(R.string.alert_yes),
                            getString(R.string.alert_no),
                            () -> answer.accept(candidate.withCastle(true)),
                            () -> answer.accept(candidate.withCastle(false)));
                    break;
                case QUEUED_AS_PREMOVE:
                    queuePremove(candidate);
                    break;
                default:
                    feedbackIllegalMove();
                    rebuildBoard();
            }
            return outcome;
        }
        if (moveConfirmationVisible) {
            hideMoveConfirmation();
        }
        return super.offerMove(candidate);
    }

    private void hideMoveConfirmation() {
        pendingMove = null;
        pendingMoveOrigin = null;
        moveConfirmationVisible = false;
        buttonConfirmMove.setEnabled(true);
        buttonCancelMove.setEnabled(true);
        buttonConfirmMove.setOnClickListener(null);
        updateGameActions();
    }

    private void cancelMoveConfirmation() {
        if (pendingMove != null && lichessApi != null && !lichessApi.isMoveSubmissionPending()) {
            clearPremove();
        }
        hideMoveConfirmation();
        if (lichessApi != null) {
            lichessApi.clearMovePreview();
        }
    }

    @Override
    public void onPreviewPositionChanged() {
        premoveInputRevision++;
        if (!gameApi.hasMovePreview()) {
            hideMoveConfirmation();
        }
        super.onPreviewPositionChanged();
        if (!gameApi.hasMovePreview() && !gameApi.hasPremovePosition()) {
            textViewLastMove.setText(getLastMoveAndTurnDescription(true));
        }
        updateMoveEntry();
    }

    @Override
    protected boolean canEnterBoardMove() {
        return super.canEnterBoardMove()
                && !isReconnecting()
                && (!lichessApi.isMoveSubmissionPending() || lichessApi.isCollectingPremoves());
    }

    @Override
    protected String getLastMoveDescription(boolean forTTS) {
        String move = super.getLastMoveDescription(forTTS);
        if (gameApi.hasMovePreview()) {
            return getString(R.string.lichess_game_preview_move, move);
        }
        return gameApi.hasPremovePosition()
                ? getString(
                        R.string.lichess_premove_description,
                        Math.max(1, lichessApi.premoveCount()),
                        move)
                : move;
    }

    @Override
    protected void confirmMove(MoveCandidate candidate) {
        if (lichessApi.getViewMode() == LichessApi.VIEW_PLAY) {
            LegalMove move =
                    LichessGameMoveIntake.resolvePreviewMove(
                            lichessApi.legalMoves(), lichessApi.variant(), candidate);
            if (move == null) {
                onIllegalMoveAttempted();
                return;
            }
            pendingMove = MoveCandidate.resolved(move.packed);
            pendingMoveOrigin = lichessApi.currentGameSnapshot();
            if (!lichessApi.previewMove(move.packed)) {
                hideMoveConfirmation();
                return;
            }
            String description = getMoveDescription(true, move.san, move.packed);
            String message = getString(R.string.lichess_game_preview_pending, description);
            updateTextViewOrSpeech(textViewLastMove, message, protectLastMoveSpeech);
            buttonConfirmMove.setOnClickListener(v -> submitPendingMove());
        } else {
            buttonConfirmMove.setOnClickListener(v -> offerMove(candidate.withMoveConfirmed()));
        }
        moveConfirmationVisible = true;
        updateGameActions();
        buttonConfirmMove.setText(
                getString(
                        R.string.lichess_game_confirm_move,
                        Pos.toString(candidate.from) + " " + Pos.toString(candidate.to)));
        pulseAnimation(buttonConfirmMove, 1.05f, 1);
        onPremovesChanged();
    }

    private void submitPendingMove() {
        if (pendingMove == null || lichessApi.isMoveSubmissionPending()) {
            return;
        }
        LichessGameStateSnapshot current = lichessApi.currentGameSnapshot();
        if (current == null
                || !current.samePositionAs(pendingMoveOrigin)
                || !current.isStarted()
                || !lichessApi.hasMovePreview()) {
            cancelMoveConfirmation();
            return;
        }
        MoveOutcome outcome = offerAuthoritativeMove(pendingMove.withMoveConfirmed());
        if (outcome != MoveOutcome.PLAYED) {
            cancelMoveConfirmation();
            return;
        }
        buttonConfirmMove.setEnabled(false);
        buttonCancelMove.setEnabled(false);
        buttonConfirmMove.setText(R.string.lichess_game_move_sending);
        updateMoveEntry();
    }

    @Override
    public void onMoveSubmissionUncertain() {
        if (moveConfirmationVisible) {
            buttonConfirmMove.setText(R.string.lichess_game_move_resync);
        }
    }

    @Override
    public void onMoveSubmissionNotConfirmed() {
        updateTextViewOrSpeech(
                textViewLastMove,
                getString(R.string.lichess_game_move_not_confirmed),
                protectLastMoveSpeech);
    }

    @Override
    protected void queuePremove(MoveCandidate candidate) {
        if (lichessApi.appendPremove(candidate)) {
            premoveInputRevision++;
            updateTextViewOrSpeech(
                    textViewLastMove, getLastMoveDescription(true), protectLastMoveSpeech);
        }
    }

    @Override
    public List<LegalMove> moveEntryMoves() {
        return isPremoveInput() ? lichessApi.premoveEntryMoves() : super.moveEntryMoves();
    }

    @Override
    public MoveResolver.Resolution resolveSpokenMoveEntry(
            String san, MoveResolver.LeadingB leadingB) {
        return isPremoveInput()
                ? PremoveRules.spokenMove(moveEntryMoves(), san, leadingB)
                : super.resolveSpokenMoveEntry(san, leadingB);
    }

    @Override
    protected boolean canCastleByStaying(int square) {
        return isPremoveInput()
                ? lichessApi.premoveChoice(MoveCandidate.of(square, square).withCastle(true)).intent
                        != null
                : super.canCastleByStaying(square);
    }

    @Override
    protected boolean isPremoveInput() {
        return lichessApi != null && lichessApi.isCollectingPremoves();
    }

    private void updateTakebackControls() {
        boolean play = lichessApi != null && lichessApi.getViewMode() == LichessApi.VIEW_PLAY;
        switchAllowTakebacks.setVisibility(play ? View.VISIBLE : View.GONE);
        TakebackState state =
                play ? lichessApi.takebackState() : TakebackState.from(null, 0, false);
        layoutTakeback.setVisibility(state.visible() ? View.VISIBLE : View.GONE);
        boolean busy =
                play
                        && (lichessApi.isTakebackRequestPending()
                                || lichessApi.isMoveSubmissionPending()
                                || lichessApi.isGameConnectionLost());
        buttonTakeback.setText(
                state.opponentOffer
                        ? R.string.lichess_accept_takeback
                        : state.ownOffer
                                ? R.string.lichess_takeback_requested
                                : R.string.lichess_request_takeback);
        buttonTakeback.setEnabled(!busy && (state.opponentOffer || !state.ownOffer));
        buttonDeclineTakeback.setVisibility(state.opponentOffer ? View.VISIBLE : View.GONE);
        buttonDeclineTakeback.setEnabled(!busy);
        boolean declined = play && state.visible() && lichessApi.isTakebackDeclined();
        boolean accepted = play && lichessApi.isTakebackAccepted();
        String message = "";
        if (state.opponentOffer) {
            message = getString(R.string.lichess_opponent_requests_takeback);
        } else if (accepted) {
            message = getString(R.string.lichess_takeback_accepted);
        } else if (declined) {
            message = getString(R.string.lichess_takeback_declined);
        }
        textViewTakeback.setVisibility(
                !message.isEmpty()
                        ? View.VISIBLE
                        : play && switchAllowTakebacks.isChecked() ? View.INVISIBLE : View.GONE);
        updateTextViewOrSpeech(textViewTakeback, message);
    }

    @Override
    public void onTakebackChanged() {
        updateTakebackControls();
    }

    @Override
    public void onTakebackFailed() {
        Toast.makeText(this, R.string.lichess_takeback_failed, Toast.LENGTH_LONG).show();
    }

    @Override
    public void onGameActionFailed(String error) {
        Toast.makeText(this, error, Toast.LENGTH_LONG).show();
    }

    private void updateGameActions() {
        updateTakebackControls();
        int count = lichessApi == null ? 0 : lichessApi.premoveCount();
        boolean hasPremoves = count > 0;
        boolean play = lichessApi == null || lichessApi.getViewMode() != LichessApi.VIEW_PUZZLE;
        boolean normalActions = play && !moveConfirmationVisible && !hasPremoves;
        layoutGameActions.setVisibility(play || moveConfirmationVisible ? View.VISIBLE : View.GONE);
        buttonResign.setVisibility(normalActions ? View.VISIBLE : View.GONE);
        buttonDraw.setVisibility(normalActions ? View.VISIBLE : View.GONE);
        buttonCancelMove.setVisibility(
                moveConfirmationVisible && !hasPremoves ? View.VISIBLE : View.GONE);
        buttonCancelPremoves.setVisibility(hasPremoves ? View.VISIBLE : View.GONE);
        buttonConfirmMove.setVisibility(moveConfirmationVisible ? View.VISIBLE : View.GONE);
        if (hasPremoves) {
            String label =
                    getResources()
                            .getQuantityString(R.plurals.lichess_cancel_premoves, count, count);
            buttonCancelPremoves.setText(label);
            buttonCancelPremoves.setContentDescription(label);
        }
    }

    @Override
    public void onPremovesChanged() {
        updateGameActions();
        updateMoveEntry();
    }

    @Override
    public void onPremovesCancelled() {
        updateTextViewOrSpeech(
                textViewLastMove,
                getString(R.string.lichess_premoves_cancelled),
                protectLastMoveSpeech);
    }

    private MoveOutcome offerAuthoritativeMove(MoveCandidate candidate) {
        executingPremove = true;
        try {
            return super.offerMove(candidate);
        } finally {
            executingPremove = false;
        }
    }

    private void updateMoveEntry() {
        if (!moveEntryActive
                || lichessApi == null
                || pendingMove != null
                || lichessApi.isGameConnectionLost()
                || (lichessApi.isMoveSubmissionPending() && !lichessApi.isCollectingPremoves())
                || !getPrefs().getBoolean(MoveEntry.PREF_MOVE_ENTRY, false)) {
            moveEntry.update(null, null);
            return;
        }

        int mode = lichessApi.getViewMode();
        boolean liveGame =
                mode == LichessApi.VIEW_PLAY
                        && currentGameId != null
                        && currentGameId.equals(lichessApi.getOngoingGameId());
        boolean puzzle = mode == LichessApi.VIEW_PUZZLE;
        if (!liveGame && !puzzle) {
            moveEntry.update(null, null);
            return;
        }

        // The Lichess stream can rebuild the game tree without changing the position.
        moveEntry.update(gameApi, gameApi.getDisplayedPosition().getFEN());
    }

    private void executePremoveIfReady() {
        if (!moveEntryActive || pendingMove != null) {
            return;
        }
        LegalMove move = lichessApi.preparePremove();
        if (move != null) {
            // A premove was chosen ahead of time; it is played without asking for confirmation.
            offerAuthoritativeMove(MoveCandidate.resolved(move.packed).withMoveConfirmed());
        }
    }

    @Override
    protected int getSelectableColor() {
        if (lichessApi != null
                && lichessApi.getViewMode() == LichessApi.VIEW_PLAY
                && lichessApi.isOngoingGameInProgress()
                && (lichessApi.getMyTurn() != lichessApi.getTurn()
                        || lichessApi.hasPremovePosition())) {
            return lichessApi.getMyTurn();
        }
        return super.getSelectableColor();
    }

    @Override
    protected void clearPremove() {
        super.clearPremove();
        premoveInputRevision++;
        if (lichessApi != null) {
            lichessApi.cancelPremoves();
        }
    }

    @Override
    public void OnState() {
        super.OnState();

        updateTurnState();
    }

    private void updateTurnState() {
        updateMoveEntry();
        updateTakebackControls();
        int myTurn = lichessApi.getMyTurn();
        int turn = lichessApi.getTurn();
        boolean isMyTurn = myTurn == turn;
        showTurn(imageTurnOpp, turn, !isMyTurn);
        showTurn(imageTurnMe, turn, isMyTurn);

        chessBoardView.setRotated(myTurn == BoardConstants.BLACK);
    }

    @Override
    public void onHistoryPositionChanged(int boardNumber) {
        super.onHistoryPositionChanged(boardNumber);

        textViewLastMove.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        textViewLastMove.setText(getLastMoveAndTurnDescription(true));
    }

    @Override
    public void onMoveApplied(int move) {
        super.onMoveApplied(move);

        updateTurnState();

        String sMove = getMoveDescription(true, gameApi.getMyMoveToString(), gameApi.getMyMove());
        if (addTurnInMoveDescription && !gameApi.isEnded() && !sMove.isEmpty()) {
            sMove =
                    getString(
                            gameApi.getTurn() == BoardConstants.BLACK
                                    ? R.string.last_white_move_description
                                    : R.string.last_black_move_description,
                            sMove);
        }
        updateTextViewOrSpeech(textViewLastMove, sMove, protectLastMoveSpeech);
    }

    @Override
    public void onGameLoaded() {
        super.onGameLoaded();

        feedbackGameReady(lichessApi.getMyTurn(), textViewStatus);
    }

    @Override
    public void onPlayerResigned(int color) {
        super.onPlayerResigned(color);
        feedbackPlayerResigned(color, textViewStatus);
    }

    @Override
    public void onDrawAgreed() {
        super.onDrawAgreed();
        feedbackDrawAgreed(textViewStatus);
    }

    @Override
    public void onPlayerForfeitedOnTime(int color) {
        super.onPlayerForfeitedOnTime(color);
        feedbackPlayerForfeitedOnTime(color, textViewStatus);
    }

    private String gameResultMessage(GameFull gameFull) {
        LichessGameResult result =
                LichessGameResult.of(
                        gameFull.state.status, gameFull.state.winner, lichessApi.getEngineState());
        if (result.message == 0) {
            return "";
        }
        String message = getString(result.message);
        return result.winner == 0
                ? message
                : message
                        + ". "
                        + getString(R.string.lichess_game_winner, getString(result.winner));
    }

    protected void updateGameStateMessage(String message) {
        updateTextViewOrSpeech(textViewStatus, message);
    }

    @Override
    public boolean needExitConfirmationDialog() {
        return true;
    }

    @Override
    public void showExitConfirmationDialog() {
        finish();
    }

    @Override
    protected String timeAnnouncement(Resources resources) {
        if (lichessApi == null
                || lichessApi.getViewMode() != LichessApi.VIEW_PLAY
                || currentGameId == null
                || !currentGameId.equals(clockGameId)
                || !currentGameId.equals(lichessApi.getOngoingGameId())) {
            return super.timeAnnouncement(resources);
        }
        return ClockSpeech.describe(resources, localClockApi, lichessApi.getMyTurn());
    }

    @Override
    public void OnClockTime() {
        if (lichessApi == null || localClockApi == null) {
            return;
        }
        int myTurn = lichessApi.getMyTurn();
        boolean playAsWhite = myTurn == BoardConstants.WHITE;
        String blackRemaining = localClockApi.getBlackRemainingTime();
        String whiteRemaining = localClockApi.getWhiteRemainingTime();
        textViewClockOpp.setText(playAsWhite ? blackRemaining : whiteRemaining);
        textViewClockMe.setText(playAsWhite ? whiteRemaining : blackRemaining);
    }

    @Override
    public void OnTimeWarning(int turn, long remainingMillies) {
        if (lichessApi != null && turn == lichessApi.getMyTurn()) {
            feedbackTimeWarning(remainingMillies);
        }
    }
}
