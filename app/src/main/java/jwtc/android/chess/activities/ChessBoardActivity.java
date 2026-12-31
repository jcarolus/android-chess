package jwtc.android.chess.activities;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.ClipData;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import android.view.DragEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import com.google.android.material.switchmaterial.SwitchMaterial;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import jwtc.android.chess.R;
import jwtc.android.chess.constants.ColorSchemes;
import jwtc.android.chess.constants.Piece;
import jwtc.android.chess.constants.PieceSets;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.helpers.Clipboard;
import jwtc.android.chess.helpers.EinkMode;
import jwtc.android.chess.helpers.HapticFeedback;
import jwtc.android.chess.helpers.MagnifyingDragShadowBuilder;
import jwtc.android.chess.helpers.Sounds;
import jwtc.android.chess.lichess.watch.WatchAccess;
import jwtc.android.chess.links.LinkSharing;
import jwtc.android.chess.moveintake.DefaultMoveIntake;
import jwtc.android.chess.moveintake.MoveCandidate;
import jwtc.android.chess.moveintake.MoveIntake;
import jwtc.android.chess.moveintake.MoveOutcome;
import jwtc.android.chess.play.SaveGameDialog;
import jwtc.android.chess.services.DisplayedPosition;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.services.GameListener;
import jwtc.android.chess.services.MoveSpeech;
import jwtc.android.chess.services.TextToSpeechApi;
import jwtc.android.chess.tools.ExportActivity;
import jwtc.android.chess.views.ChessBoardView;
import jwtc.android.chess.views.ChessPieceLabelView;
import jwtc.android.chess.views.ChessPieceView;
import jwtc.android.chess.views.ChessSquareView;
import jwtc.chess.LegalMove;
import jwtc.chess.Move;
import jwtc.chess.MoveResolver;
import jwtc.chess.Pos;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;

public abstract class ChessBoardActivity extends BaseActivity implements GameListener {
    private static final String TAG = "ChessBoardActivity";
    private static final long MOVE_ANIMATION_DURATION_MS = 250L;
    protected static final String PREF_USE_PIECE_ANIMATION = "pref_use_piece_animation";

    protected GameApi gameApi;
    protected MyDragListener myDragListener;
    protected MyAccessibilityDragListener myAccessibilityDragListener;
    protected MyTouchListener myTouchListener;
    protected MyClickListener myClickListener;
    protected ChessBoardView chessBoardView;
    protected Sounds sounds;
    protected HapticFeedback hapticFeedback;

    protected TextToSpeechApi textToSpeech;
    protected int selectedPosition = -1, premoveFrom = -1, premoveTo = -1, dpadPos = -1;
    protected int correctPosition = -1, wrongPosition = -1;
    protected ArrayList<Integer> highlightedPositions = new ArrayList<Integer>();
    protected ArrayList<Integer> moveToPositions = new ArrayList<Integer>();

    protected boolean skipReturn = true, showMoves = false, minimalControls = false;
    protected boolean useAccessibilityDrag = false, protectLastMoveSpeech = false;
    protected int accessibilityDragDwellMs = 300;
    protected int accessibilityDragLastMoveDelayMs = 1000;
    protected boolean fieldColorDescriptions = false;
    protected boolean announceLastMoveWhenOverEmptySquare = false;
    protected boolean useLongMoveFormat = false;
    protected boolean addTurnInMoveDescription = true;
    protected boolean includeAttackersAndDefendersInFieldDescription = false;

    // shared views
    protected TextView textViewWhitePieces, textViewBlackPieces;
    protected SwitchMaterial switchSound, switchMoveToSpeech, switchAccessibilityDrag;
    private String keyboardBuffer = "";
    private final Handler accessibilityDragHandler = new Handler(Looper.getMainLooper());
    private final Handler speechInitHandler = new Handler(Looper.getMainLooper());
    private static final long INIT_SPEECH_DELAY_MS = 1000L;
    private Runnable accessibilityDragDwellRunnable = null;
    private int accessibilityDragHoverPos = -1;
    private int accessibilityDragFromPos = -1;
    private int pendingDraggedMoveFrom = -1;
    private int pendingDraggedMoveTo = -1;
    private long moveAnimationGeneration = 0L;
    private ChessPieceView animatedMoveView = null;
    private ChessPieceView hiddenMoveDestinationView = null;
    private ViewTreeObserver.OnGlobalLayoutListener boardLayoutListener = null;
    private View boardLayoutRoot = null;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        textToSpeech = new TextToSpeechApi(this, this::onTextToSpeechInitStateChanged);
        sounds = new Sounds(this);
        hapticFeedback = new HapticFeedback(this);
    }

    /**
     * Offers a move from the board to this Mode's {@link MoveIntake}. Returns false when it was
     * rejected, true when it was played or waits for the user's answer.
     */
    public boolean requestMove(final int from, final int to) {
        return offerMove(MoveCandidate.of(from, to)).kind() != MoveOutcome.Kind.REJECTED;
    }

    /** The Move intake this Mode applies to every move the user offers. */
    protected MoveIntake moveIntake() {
        return new DefaultMoveIntake(gameApi);
    }

    /**
     * Offers the candidate and renders the outcome: asks the question it names and offers the
     * candidate again with the answer, or restores the board after a rejection. Returns the outcome
     * of this offer; answers to its question are offered later.
     */
    public MoveOutcome offerMove(final MoveCandidate candidate) {
        MoveOutcome outcome = moveIntake().offer(candidate);
        switch (outcome.kind()) {
            case PLAYED:
                break;
            case NEEDS_PROMOTION:
                promotionDialog(piece -> offerMove(candidate.withPromotion(piece))).show();
                break;
            case NEEDS_CASTLE_CHOICE:
                openConfirmDialog(
                        getString(R.string.title_castle),
                        getString(R.string.alert_yes),
                        getString(R.string.alert_no),
                        () -> offerMove(candidate.withCastle(true)),
                        () -> offerMove(candidate.withCastle(false)));
                break;
            case CONFIRM_OVERWRITE:
                openConfirmDialog(
                        getString(R.string.title_overwrite_main_line),
                        getString(R.string.alert_yes),
                        getString(R.string.alert_no),
                        () -> offerMove(candidate.withOverwriteConfirmed()),
                        this::rebuildBoard);
                break;
            case CONFIRM_MOVE:
                confirmMove(candidate);
                break;
            case QUEUED_AS_PREMOVE:
                queuePremove(candidate);
                break;
            default:
                onMoveRejected(outcome.reason());
                if (outcome.reason() != MoveOutcome.Reason.ILLEGAL) {
                    rebuildBoard();
                }
                break;
        }
        return outcome;
    }

    /** Candidate moves for the displayed input Position; each still goes through Move intake. */
    public List<LegalMove> moveEntryMoves() {
        return gameApi.legalMoves();
    }

    public MoveResolver.Resolution resolveSpokenMoveEntry(
            String san, MoveResolver.LeadingB leadingB) {
        return MoveResolver.spokenSan(moveEntryMoves(), san, leadingB);
    }

    protected boolean canCastleByStaying(int square) {
        return gameApi.isAmbiguousCastle(square, square) != 0;
    }

    protected boolean isPremoveInput() {
        return false;
    }

    /** Whether this Mode offers board inspection as its move confirmation. */
    public boolean previewsMoveConfirmation() {
        return false;
    }

    /**
     * Asks the user to confirm a move before it is played; confirming offers {@code
     * candidate.withMoveConfirmed()}. Modes whose Move intake asks for confirmation override this.
     */
    protected void confirmMove(MoveCandidate candidate) {
        throw new UnsupportedOperationException("This Mode does not confirm moves");
    }

    /** Keeps a premove until it can be offered again. Modes with premoves override this. */
    protected void queuePremove(MoveCandidate candidate) {
        throw new UnsupportedOperationException("This Mode has no premoves");
    }

    /** Lets a Mode tell the user why a move was rejected; the board is restored either way. */
    protected void onMoveRejected(MoveOutcome.Reason reason) {}

    public ChessAlertDialogBuilder promotionDialog(java.util.function.IntConsumer selected) {
        ChessAlertDialogBuilder builder = new ChessAlertDialogBuilder(this);
        builder.setTitle(R.string.title_pick_promo)
                .setCancelable(false)
                .setSingleChoiceItems(
                        getResources().getStringArray(R.array.promotionpieces),
                        0,
                        (dialog, item) -> {
                            dialog.dismiss();
                            selected.accept(4 - item);
                        });
        return builder;
    }

    @Override
    public void onMoveApplied(int move) {
        Log.d(TAG, "onMoveApplied " + Move.toDbgString(move));
        // selectPosition(-1);

        cancelMoveAnimation();

        final int from = Move.getFrom(move);
        final int to = Move.getTo(move);
        final boolean enteredByDragging = consumeDraggedMove(from, to);
        final boolean usePieceAnimation = getPrefs().getBoolean(PREF_USE_PIECE_ANIMATION, true);
        final ChessPieceView originalPieceView =
                enteredByDragging || !usePieceAnimation ? null : getPieceViewOnPosition(from);
        final int animatedPieceColor =
                originalPieceView == null ? BoardConstants.WHITE : originalPieceView.getColor();
        final int animatedPiece =
                originalPieceView == null ? BoardConstants.FIELD : originalPieceView.getPiece();

        moveToPositions.clear();
        highlightedPositions.clear();

        rebuildBoard();
        updatePieceDescriptions();

        if (originalPieceView != null) {
            startMoveAnimation(from, to, animatedPieceColor, animatedPiece);
        }

        if (Move.isCheck(move)) {
            feedbackCheck();
        } else if (Move.isHIT(move)) {
            feedbackCapture();
        } else {
            feedbackMove();
        }
    }

    @Override
    public void onDuckMoveApplied(int duckMove) {
        Log.d(TAG, "OnDuckMoveApplied " + Pos.toString(duckMove));
        selectPosition(-1);

        rebuildBoard();
    }

    @Override
    public void onPreviewPositionChanged() {
        selectedPosition = -1;
        moveToPositions.clear();
        highlightedPositions.clear();
        clearPendingDraggedMove();
        resetAccessibilityDragState();
        keyboardBuffer = "";
        chessBoardView.cancelActiveDrag();
        rebuildBoard();
        updatePieceDescriptions();
    }

    @Override
    public void OnState() {
        this.moveToPositions.clear();

        Log.d(TAG, "OnState");
        rebuildBoard();

        updatePieceDescriptions();
    }

    @Override
    public void onIllegalMoveAttempted() {
        Log.d(TAG, "OnIllegal");
        clearPendingDraggedMove();
        rebuildBoard();
        feedbackIllegalMove();
    }

    @Override
    public void onHistoryPositionChanged(int boardNumber) {
        Log.d(TAG, "onHistoryPositionChanged " + boardNumber);
        clearPendingDraggedMove();
    }

    @Override
    public void onNewGameStarted(Variant variant) {
        Log.d(TAG, "onNewGameStarted " + variant);
        clearPendingDraggedMove();
        textToSpeech.cancelRequestedSpeech();
    }

    @Override
    public void onGameLoaded() {
        Log.d(TAG, "onGameLoaded");
        clearPendingDraggedMove();
    }

    @Override
    public void onGameResumed() {
        Log.d(TAG, "onGameResumed");
    }

    @Override
    public void onPlayerResigned(int color) {
        Log.d(TAG, "onPlayerResigned " + color);
    }

    @Override
    public void onDrawAgreed() {
        Log.d(TAG, "onDrawAgreed");
    }

    @Override
    public void onPlayerForfeitedOnTime(int color) {
        Log.d(TAG, "onPlayerForfeitedOnTime " + color);
    }

    protected void showSaveGameDialog(long gameId) {
        new SaveGameDialog(this, gameApi, gameId, this::saveGameFromDialog).show();
    }

    protected void startSaveGameToFile() {
        ExportActivity.exportGame(this, gameApi.exportFullPGN());
    }

    protected void copyGameToClipboard() {
        if (!WatchAccess.fromTags(gameApi.pgnTags).canPersist()) {
            return;
        }
        Clipboard.stringToClipboard(
                this, gameApi.exportFullPGN(), getString(R.string.copied_clipboard_success));
    }

    public void afterCreate() {
        Log.d(TAG, " afterCreate");
        View shareBoard = findViewById(R.id.ButtonShareBoard);
        if (shareBoard != null) {
            shareBoard.setOnClickListener(
                    v -> {
                        if (gameApi != null) {
                            LinkSharing.show(this, gameApi);
                        }
                    });
        }

        chessBoardView = findViewById(R.id.includeboard);

        if (switchSound != null) {
            switchSound.setOnCheckedChangeListener(
                    (buttonView, isChecked) -> {
                        sounds.setEnabled(switchSound.isChecked());
                    });
        }

        if (switchMoveToSpeech != null) {
            switchMoveToSpeech.setOnCheckedChangeListener(
                    (buttonView, isChecked) ->
                            textToSpeech.setEnabled(switchMoveToSpeech.isChecked(), getPrefs()));
        }
        if (switchAccessibilityDrag != null) {
            switchAccessibilityDrag.setOnCheckedChangeListener(
                    (buttonView, isChecked) -> {
                        useAccessibilityDrag = switchAccessibilityDrag.isChecked();
                        applySquareDragListeners();
                        if (isChecked && buttonView.isPressed() && textToSpeech != null) {
                            textToSpeech.doSpeak(
                                    getString(R.string.pref_accessibility_drag_talkback_reminder));
                        }
                    });
        }

        initDirectionalPad();

        myDragListener = new MyDragListener();
        myAccessibilityDragListener = new MyAccessibilityDragListener();
        myTouchListener = new MyTouchListener();
        myClickListener = new MyClickListener();

        for (int i = 0; i < 64; i++) {
            ChessSquareView csv = new ChessSquareView(this, i);
            csv.setOnTouchListener(myTouchListener);
            csv.setOnClickListener(myClickListener);
            chessBoardView.addView(csv);
        }
        applySquareDragListeners();

        // Synchronous subclasses assign gameApi before calling afterCreate(), so register here to
        // preserve the original lifecycle. Service-bound subclasses (e.g. the Lichess screens)
        // leave gameApi null at this point and call onGameApiReady() once the service connects.
        if (gameApi != null) {
            gameApi.addListener(this);
        }
    }

    /**
     * Called once the service-owned {@link #gameApi} becomes available (from onServiceConnected).
     * The board views are already built by {@link #afterCreate()}; here we register as a game
     * listener and paint the current position. Not used by subclasses that create gameApi
     * synchronously — those register in {@link #afterCreate()}.
     */
    protected void onGameApiReady() {
        if (gameApi == null) {
            return;
        }
        gameApi.addListener(this);
        rebuildBoard();
    }

    protected void initBoardLayoutSizing(
            View rootLayout,
            View boardAreaLayout,
            View controlsLayout,
            View boardTopLayout,
            View boardBottomLayout) {
        initBoardLayoutSizing(
                rootLayout, boardAreaLayout, controlsLayout, boardTopLayout, boardBottomLayout, 0);
    }

    protected void initBoardLayoutSizing(
            View rootLayout,
            View boardAreaLayout,
            View controlsLayout,
            View boardTopLayout,
            View boardBottomLayout,
            int boardSidePanelWidthDp) {
        final int sidePanelWidth = dpToPx(boardSidePanelWidthDp);
        if (rootLayout == null || boardAreaLayout == null) {
            return;
        }

        final View controlsLayoutRef = controlsLayout;
        final View boardTopLayoutRef = boardTopLayout;
        final View boardBottomLayoutRef = boardBottomLayout;

        boardLayoutRoot = rootLayout;
        boardLayoutListener =
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    private int lastAvailableWidth = -1;
                    private int lastAvailableHeight = -1;
                    private int lastOrientation = -1;
                    private int lastBoardSide = -1;
                    private int lastTopHeight = -1;
                    private int lastBottomHeight = -1;
                    private int lastControlsHeight = -1;

                    @Override
                    public void onGlobalLayout() {
                        final int orientation = getResources().getConfiguration().orientation;
                        final int rootWidth = rootLayout.getWidth();
                        final int rootHeight = rootLayout.getHeight();
                        final int minLandscapeControlsPx = dpToPx(minimalControls ? 200 : 320);
                        final int minPortraitControlsPx = dpToPx(64);

                        if (rootWidth <= 0 || rootHeight <= 0) {
                            return;
                        }

                        final int rootAvailableWidth =
                                rootWidth
                                        - rootLayout.getPaddingLeft()
                                        - rootLayout.getPaddingRight();
                        if (rootAvailableWidth <= 0) {
                            return;
                        }
                        final int rootAvailableHeight =
                                rootHeight
                                        - rootLayout.getPaddingTop()
                                        - rootLayout.getPaddingBottom();
                        if (rootAvailableHeight <= 0) {
                            return;
                        }

                        final ViewGroup.LayoutParams boardAreaParams =
                                boardAreaLayout.getLayoutParams();
                        final View boardView = boardAreaLayout.findViewById(R.id.includeboard);
                        final ViewGroup.LayoutParams boardViewParams =
                                boardView == null ? null : boardView.getLayoutParams();
                        final ViewGroup.LayoutParams controlsParams =
                                controlsLayoutRef == null
                                        ? null
                                        : controlsLayoutRef.getLayoutParams();
                        final int boardTopHeight = measureDependentHeight(boardTopLayoutRef);
                        final int boardBottomHeight = measureDependentHeight(boardBottomLayoutRef);
                        final int reservedVerticalHeight = boardTopHeight + boardBottomHeight;
                        final int preferredBoardSide =
                                Math.max(0, rootAvailableWidth - sidePanelWidth);
                        final int controlsHeightRemainingAfterPreferredBoard =
                                rootAvailableHeight - reservedVerticalHeight - preferredBoardSide;
                        final int portraitBoardSide =
                                Math.max(
                                        0,
                                        controlsHeightRemainingAfterPreferredBoard
                                                        < minPortraitControlsPx
                                                ? rootAvailableHeight
                                                        - reservedVerticalHeight
                                                        - minPortraitControlsPx
                                                : preferredBoardSide);
                        final int portraitControlsHeight =
                                Math.max(
                                        minPortraitControlsPx,
                                        rootAvailableHeight
                                                - reservedVerticalHeight
                                                - portraitBoardSide);
                        final int landscapeBoardSide =
                                Math.min(
                                        Math.max(
                                                0,
                                                rootAvailableWidth
                                                        - minLandscapeControlsPx
                                                        - sidePanelWidth),
                                        Math.max(0, rootAvailableHeight - reservedVerticalHeight));

                        if (lastAvailableWidth == rootAvailableWidth
                                && lastAvailableHeight == rootAvailableHeight
                                && lastOrientation == orientation
                                && lastBoardSide + sidePanelWidth == boardAreaLayout.getWidth()
                                && lastTopHeight == boardTopHeight
                                && lastBottomHeight == boardBottomHeight
                                && (orientation == Configuration.ORIENTATION_PORTRAIT
                                        ? lastControlsHeight == portraitControlsHeight
                                        : true)) {
                            return;
                        }
                        lastAvailableWidth = rootAvailableWidth;
                        lastAvailableHeight = rootAvailableHeight;
                        lastOrientation = orientation;
                        lastTopHeight = boardTopHeight;
                        lastBottomHeight = boardBottomHeight;

                        if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
                            if (boardAreaParams.width != landscapeBoardSide + sidePanelWidth) {
                                boardAreaParams.width = landscapeBoardSide + sidePanelWidth;
                                boardAreaLayout.setLayoutParams(boardAreaParams);
                            }
                            if (boardViewParams != null
                                    && (boardViewParams.width != landscapeBoardSide
                                            || boardViewParams.height != landscapeBoardSide)) {
                                boardViewParams.width = landscapeBoardSide;
                                boardViewParams.height = landscapeBoardSide;
                                boardView.setLayoutParams(boardViewParams);
                            }
                            if (controlsParams != null
                                    && controlsParams.height
                                            != ViewGroup.LayoutParams.MATCH_PARENT) {
                                controlsParams.height = ViewGroup.LayoutParams.MATCH_PARENT;
                                controlsLayoutRef.setLayoutParams(controlsParams);
                            }
                            lastBoardSide = landscapeBoardSide;
                            lastControlsHeight = -1;
                            return;
                        }

                        final int boardSide = portraitBoardSide;
                        final int controlsHeight = portraitControlsHeight;
                        if (boardAreaParams.width != boardSide + sidePanelWidth) {
                            boardAreaParams.width = boardSide + sidePanelWidth;
                            boardAreaLayout.setLayoutParams(boardAreaParams);
                        }
                        if (boardViewParams != null
                                && (boardViewParams.width != boardSide
                                        || boardViewParams.height != boardSide)) {
                            boardViewParams.width = boardSide;
                            boardViewParams.height = boardSide;
                            boardView.setLayoutParams(boardViewParams);
                        }
                        if (controlsParams != null && controlsParams.height != controlsHeight) {
                            controlsParams.height = controlsHeight;
                            controlsLayoutRef.setLayoutParams(controlsParams);
                        }
                        lastBoardSide = boardSide;
                        lastControlsHeight = controlsHeight;
                    }
                };
        rootLayout.getViewTreeObserver().addOnGlobalLayoutListener(boardLayoutListener);
    }

    protected void requestBoardLayoutSizingUpdate() {
        if (boardLayoutRoot == null) {
            return;
        }
        boardLayoutRoot.requestLayout();
        boardLayoutRoot.invalidate();
    }

    private int dpToPx(final int dp) {
        final float density = getResources().getDisplayMetrics().density;
        return Math.round(dp * density);
    }

    private int measureDependentHeight(View dependentView) {
        if (dependentView == null) {
            return 0;
        }

        if (dependentView.getVisibility() == View.GONE) {
            return 0;
        }

        final int measuredHeight = dependentView.getMeasuredHeight();
        if (measuredHeight > 0) {
            return measuredHeight;
        }

        return Math.max(0, dependentView.getHeight());
    }

    @Override
    protected void onResume() {
        super.onResume();

        correctPosition = -1;
        wrongPosition = -1;

        SharedPreferences prefs = getPrefs();

        EinkMode.load(prefs);

        ColorSchemes.showCoords = prefs.getBoolean("showCoords", false);
        ColorSchemes.saturationFactor = prefs.getFloat("squareSaturation", 1.0f);
        ColorSchemes.setCustomColors(
                prefs.getInt("customDarkSquareColor", ColorSchemes.getCustomDarkColor()),
                prefs.getInt("customLightSquareColor", ColorSchemes.getCustomLightColor()));

        skipReturn = prefs.getBoolean("skipReturn", true);
        keyboardBuffer = "";

        try {
            PieceSets.selectedSet = Integer.parseInt(prefs.getString("pieceset", "0"));
            ColorSchemes.selectedColorScheme =
                    Integer.parseInt(prefs.getString("colorscheme", "0"));
            ColorSchemes.selectedPattern = Integer.parseInt(prefs.getString("squarePattern", "0"));

        } catch (NumberFormatException ex) {
            Log.e(TAG, ex.getMessage());
        }

        PieceSets.selectedBlindfoldMode = PieceSets.BLINDFOLD_SHOW_PIECES;

        // sounds
        boolean moveSounds = prefs.getBoolean("moveSounds", false);
        if (switchSound != null) {
            switchSound.setChecked(moveSounds);
        } else {
            moveSounds = false;
        }
        sounds.setEnabled(moveSounds);

        // accessibility drag
        useAccessibilityDrag = prefs.getBoolean("useAccessibilityDrag", false);
        accessibilityDragDwellMs = prefs.getInt("accessibilityDragDelay", 300);
        accessibilityDragLastMoveDelayMs = prefs.getInt("accessibilityDragLastMoveDelay", 1000);
        if (switchAccessibilityDrag != null) {
            boolean showDrag = prefs.getBoolean("show_accessibility_drag_toggle", false);
            switchAccessibilityDrag.setVisibility(showDrag ? View.VISIBLE : View.GONE);
            switchAccessibilityDrag.setChecked(useAccessibilityDrag);
        } else {
            useAccessibilityDrag = false;
        }
        applySquareDragListeners();

        // TTS
        boolean moveToSpeech = prefs.getBoolean("moveToSpeech", false);
        if (switchMoveToSpeech != null) {
            textToSpeech.setEnabled(moveToSpeech, prefs);
            switchMoveToSpeech.setChecked(moveToSpeech);
        } else {
            textToSpeech.setEnabled(false, prefs);
        }
        protectLastMoveSpeech = prefs.getBoolean("pref_protect_last_move_speech", false);
        fieldColorDescriptions = prefs.getBoolean("field_color_descriptions", false);
        announceLastMoveWhenOverEmptySquare =
                prefs.getBoolean("announce_last_move_when_over_empty_square", false);
        useLongMoveFormat = prefs.getBoolean("use_long_move_description", false);
        addTurnInMoveDescription = prefs.getBoolean("add_turn_in_move_description", true);
        includeAttackersAndDefendersInFieldDescription =
                prefs.getBoolean("include_attackers_defenders_in_field_description", false);

        if (textViewWhitePieces != null && textViewBlackPieces != null) {
            int visibilityPiecesDescriptions =
                    prefs.getBoolean("show_pieces_descriptions", true) ? View.VISIBLE : View.GONE;
            textViewWhitePieces.setVisibility(visibilityPiecesDescriptions);
            textViewBlackPieces.setVisibility(visibilityPiecesDescriptions);
        }

        showMoves = prefs.getBoolean("showMoves", false);
        hapticFeedback.setEnabled(prefs.getBoolean("useHapticFeedback", false));
    }

    @Override
    protected void onPause() {
        Log.d(TAG, "onPause");
        super.onPause();
        if (chessBoardView != null) {
            chessBoardView.cancelActiveDrag();
        }
        textToSpeech.cancelRequestedSpeech();

        SharedPreferences.Editor editor = this.getPrefs().edit();

        if (switchAccessibilityDrag != null) {
            editor.putBoolean("useAccessibilityDrag", switchAccessibilityDrag.isChecked());
        }
        if (switchMoveToSpeech != null) {
            editor.putBoolean("moveToSpeech", switchMoveToSpeech.isChecked());
        }
        if (switchSound != null) {
            editor.putBoolean("moveSounds", switchSound.isChecked());
        }

        editor.commit();
    }

    public void hapticFeedbackTick(boolean hasPiece, boolean isDarkSquare, boolean isBlackPiece) {
        if (sounds.isEnabled()) {
            if (hasPiece) {
                sounds.playTickPiece(isDarkSquare, isBlackPiece);
            } else {
                sounds.playTick(isDarkSquare);
            }
        }
        if (hapticFeedback.isEnabled()) {
            hapticFeedback.hapticFeedbackTick();
        }
    }

    public final void announceTime() {
        textToSpeech.requestSpeech(
                () -> timeAnnouncement(textToSpeech.getLocalizedResources()), getPrefs());
    }

    protected String timeAnnouncement(Resources resources) {
        return resources.getString(R.string.clock_unavailable);
    }

    public void feedbackSelect() {
        if (sounds.isEnabled()) {
            sounds.playSelect();
        }
        if (hapticFeedback.isEnabled()) {
            hapticFeedback.feedbackSelect();
        }
    }

    public void feedbackUnselect() {
        Log.d(TAG, "feedbackUnselect");
        if (sounds.isEnabled()) {
            sounds.playUnselect();
        }
        if (hapticFeedback.isEnabled()) {
            hapticFeedback.feedbackSelect();
        }
    }

    public void feedbackCapture() {
        if (sounds.isEnabled()) {
            sounds.playCapture();
        }
    }

    public void feedbackCheck() {
        if (sounds.isEnabled()) {
            sounds.playCheck();
        }
    }

    public void feedbackMove() {
        if (sounds.isEnabled()) {
            sounds.playMove();
        }
    }

    public void feedbackIllegalMove() {
        if (sounds.isEnabled()) {
            sounds.playIllegalMove();
        }
    }

    /**
     * Shows the message at once and speaks it after its sound. A fast Engine can have moved by
     * then; its move has replaced the text and must not be interrupted.
     */
    public void feedbackNewGameStarted(int color, TextView textView) {
        String message =
                getString(
                        color == BoardConstants.WHITE
                                ? R.string.new_game_as_white
                                : R.string.new_game_as_black);
        if (textView == null) {
            feedbackGameReady(message, null);
            return;
        }
        showLiveText(textView, message);
        afterNewGameSound(
                () -> {
                    if (message.contentEquals(textView.getText())) {
                        speakIfEnabled(message, false);
                    }
                });
    }

    protected void feedbackGameReady(int color, TextView textView) {
        feedbackGameReady(
                getString(
                        color == BoardConstants.WHITE
                                ? R.string.game_ready_as_white
                                : R.string.game_ready_as_black),
                textView);
    }

    private void feedbackGameReady(String message, TextView textView) {
        afterNewGameSound(() -> updateTextViewOrSpeech(textView, message));
    }

    private void afterNewGameSound(Runnable feedbackRunnable) {
        final boolean speechEnabled = textToSpeech.isEnabled();
        sounds.playNewGame(
                () -> {
                    if (!speechEnabled || textToSpeech.isReady()) {
                        feedbackRunnable.run();
                    } else {
                        // TTS initialization is independent of sound playback completion.
                        speechInitHandler.postDelayed(feedbackRunnable, INIT_SPEECH_DELAY_MS);
                    }
                });
    }

    public void feedbackTimeWarning(long millies) {
        final long remainingSeconds = (millies + 999) / 1000;
        if (remainingSeconds <= 0) {
            return;
        }

        final boolean speechEnabled = textToSpeech.isEnabled();
        final boolean wholeMinutes = remainingSeconds >= 60 && remainingSeconds % 60 == 0;
        final long minutes = remainingSeconds / 60;
        final Runnable speak =
                () -> {
                    if (!speechEnabled) {
                        return;
                    }
                    String message =
                            wholeMinutes
                                    ? getString(
                                            minutes == 1
                                                    ? R.string.time_warning_minutes_single
                                                    : R.string.time_warning_minutes,
                                            minutes)
                                    : getString(R.string.time_warning_seconds, remainingSeconds);
                    textToSpeech.doSpeak(message, TextToSpeech.QUEUE_ADD);
                };

        if (wholeMinutes) {
            if (minutes == 1) {
                sounds.playBell(speak);
            } else {
                sounds.playLowTime(speak);
            }
        } else {
            sounds.playStopWatch(speak);
        }
    }

    public void feedbackPlayerResigned(int color, TextView textView) {
        String message =
                getString(
                        color == BoardConstants.WHITE
                                ? R.string.white_player_resigned
                                : R.string.black_player_resigned);
        updateTextViewOrSpeech(textView, message);
    }

    public void feedbackDrawAgreed(TextView textView) {
        String message = getString(R.string.players_agreed_draw);
        updateTextViewOrSpeech(textView, message);
    }

    public void feedbackPlayerForfeitedOnTime(int color, TextView textView) {
        String message =
                getString(
                        color == BoardConstants.WHITE
                                ? R.string.white_player_forfeits_on_time
                                : R.string.black_player_forfeits_on_time);
        updateTextViewOrSpeech(textView, message);
    }

    @Override
    protected void onDestroy() {
        Log.d(TAG, "onDestroy");

        cancelMoveAnimation();
        speechInitHandler.removeCallbacksAndMessages(null);
        sounds.release();

        if (boardLayoutListener != null && boardLayoutRoot != null) {
            boardLayoutRoot.getViewTreeObserver().removeOnGlobalLayoutListener(boardLayoutListener);
            boardLayoutListener = null;
            boardLayoutRoot = null;
        }

        if (gameApi != null) {
            gameApi.removeListener(this);
        }
        textToSpeech.shutdown();

        super.onDestroy();
    }

    public void rebuildBoard() {
        chessBoardView.setVariant(gameApi.getDisplayedPosition().variant());
        boolean reusePieces = reusesPieceViews();
        cancelMoveAnimation();
        if (!reusePieces) {
            chessBoardView.removePieces();
        }
        chessBoardView.removeLabels();
        ChessPieceView[] existingPieces = reusePieces ? chessBoardView.piecesBySquare() : null;

        final int displayState = gameApi.getDisplayedPosition().getState();
        final int state =
                gameApi.hasMovePreview() && displayState != BoardConstants.CHECK
                        ? BoardConstants.PLAY
                        : displayState;
        final int turn = gameApi.getDisplayedPosition().getTurn();
        final int duckPos = gameApi.getDisplayedPosition().getDuckPos();

        Log.d(TAG, "state " + state);

        String labelForWhiteKing = null;
        String labelForBlackKing = null;
        switch (state) {
            case BoardConstants.HILL_WIN:
            case BoardConstants.MATE:
                labelForWhiteKing =
                        turn == BoardConstants.BLACK
                                ? ChessPieceLabelView.MATE_WINNER
                                : ChessPieceLabelView.MATE_LOSER;
                labelForBlackKing =
                        turn == BoardConstants.WHITE
                                ? ChessPieceLabelView.MATE_WINNER
                                : ChessPieceLabelView.MATE_LOSER;
                break;
            case BoardConstants.DUCK_STALEMATE_WIN:
                labelForWhiteKing =
                        turn == BoardConstants.WHITE
                                ? ChessPieceLabelView.MATE_WINNER
                                : ChessPieceLabelView.MATE_LOSER;
                labelForBlackKing =
                        turn == BoardConstants.BLACK
                                ? ChessPieceLabelView.MATE_WINNER
                                : ChessPieceLabelView.MATE_LOSER;
                break;
            case BoardConstants.BLACK_RESIGNED:
            case BoardConstants.BLACK_FORFEIT_TIME:
                labelForWhiteKing = ChessPieceLabelView.MATE_WINNER;
                labelForBlackKing = ChessPieceLabelView.FLAG;
                break;
            case BoardConstants.WHITE_RESIGNED:
            case BoardConstants.WHITE_FORFEIT_TIME:
                labelForWhiteKing = ChessPieceLabelView.FLAG;
                labelForBlackKing = ChessPieceLabelView.MATE_WINNER;
                break;
            case BoardConstants.DRAW_MATERIAL:
            case BoardConstants.DRAW_REPEAT:
            case BoardConstants.DRAW_AGREEMENT:
            case BoardConstants.STALEMATE:
                labelForWhiteKing = ChessPieceLabelView.DRAW;
                labelForBlackKing = ChessPieceLabelView.DRAW;
                break;
            case BoardConstants.DRAW_50:
                labelForWhiteKing = ChessPieceLabelView.DRAW_50;
                labelForBlackKing = ChessPieceLabelView.DRAW_50;
                break;
            case BoardConstants.CHECK:
                if (turn == BoardConstants.WHITE) {
                    labelForWhiteKing = ChessPieceLabelView.CHECK;
                } else {
                    labelForBlackKing = ChessPieceLabelView.CHECK;
                }
                break;
        }

        for (int i = 0; i < 64; i++) {
            int color = turn == BoardConstants.BLACK ? BoardConstants.WHITE : BoardConstants.BLACK;
            int piece =
                    i == duckPos
                            ? BoardConstants.DUCK
                            : gameApi.getDisplayedPosition().pieceAt(color, i);
            if (piece == BoardConstants.FIELD) {
                color = turn;
                piece = gameApi.getDisplayedPosition().pieceAt(color, i);
            }

            ChessPieceView existing = existingPieces == null ? null : existingPieces[i];
            if (existing != null
                    && (existing.getPiece() != piece || existing.getColor() != color)) {
                chessBoardView.removeView(existing);
                existing = null;
            }
            if (piece != BoardConstants.FIELD) {
                if (existing == null) {
                    ChessPieceView p = new ChessPieceView(this, color, piece, i);
                    p.setOnTouchListener(myTouchListener);
                    chessBoardView.addView(p);
                }

                if (piece == BoardConstants.KING) {
                    if (color == BoardConstants.WHITE && labelForWhiteKing != null) {
                        ChessPieceLabelView labelView =
                                new ChessPieceLabelView(this, i, color, labelForWhiteKing);
                        chessBoardView.addView(labelView);
                    } else if (color == BoardConstants.BLACK && labelForBlackKing != null) {
                        ChessPieceLabelView labelView =
                                new ChessPieceLabelView(this, i, color, labelForBlackKing);
                        chessBoardView.addView(labelView);
                    }
                }
                if (correctPosition == i) {
                    ChessPieceLabelView labelView =
                            new ChessPieceLabelView(this, i, color, ChessPieceLabelView.CORRECT);
                    chessBoardView.addView(labelView);
                } else if (wrongPosition == i) {
                    ChessPieceLabelView labelView =
                            new ChessPieceLabelView(this, i, color, ChessPieceLabelView.WRONG);
                    chessBoardView.addView(labelView);
                }
            }
        }

        updateSelectedSquares();
        DisplayedPosition.publish(gameApi);
    }

    protected boolean reusesPieceViews() {
        return false;
    }

    private void startMoveAnimation(int from, int to, int color, int piece) {
        final ChessSquareView fromSquare = getSquareAt(from);
        final ChessSquareView toSquare = getSquareAt(to);
        final ChessPieceView destinationPieceView = getPieceViewOnPosition(to);
        if (fromSquare == null || toSquare == null || destinationPieceView == null) {
            return;
        }

        final ChessPieceView animationView = new ChessPieceView(this, color, piece, from);
        destinationPieceView.setVisibility(View.INVISIBLE);
        chessBoardView.addView(animationView);
        chessBoardView.layoutChild(animationView);
        animationView.bringToFront();

        animatedMoveView = animationView;
        hiddenMoveDestinationView = destinationPieceView;
        final long generation = ++moveAnimationGeneration;
        final float translationX = toSquare.getLeft() - fromSquare.getLeft();
        final float translationY = toSquare.getTop() - fromSquare.getTop();

        animationView
                .animate()
                .translationX(translationX)
                .translationY(translationY)
                .setDuration(MOVE_ANIMATION_DURATION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .setListener(
                        new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(Animator animation) {
                                completeMoveAnimation(generation);
                            }
                        })
                .start();
    }

    private void completeMoveAnimation(long generation) {
        if (generation != moveAnimationGeneration) {
            return;
        }

        final ChessPieceView animationView = animatedMoveView;
        final ChessPieceView destinationPieceView = hiddenMoveDestinationView;
        animatedMoveView = null;
        hiddenMoveDestinationView = null;

        if (animationView != null && animationView.getParent() == chessBoardView) {
            chessBoardView.removeView(animationView);
        }
        if (destinationPieceView != null && destinationPieceView.getParent() == chessBoardView) {
            destinationPieceView.setVisibility(View.VISIBLE);
        }
    }

    private void cancelMoveAnimation() {
        moveAnimationGeneration++;

        final ChessPieceView animationView = animatedMoveView;
        final ChessPieceView destinationPieceView = hiddenMoveDestinationView;
        animatedMoveView = null;
        hiddenMoveDestinationView = null;

        if (animationView != null) {
            animationView.animate().setListener(null);
            animationView.animate().cancel();
            if (animationView.getParent() == chessBoardView) {
                chessBoardView.removeView(animationView);
            }
        }
        if (destinationPieceView != null && destinationPieceView.getParent() == chessBoardView) {
            destinationPieceView.setVisibility(View.VISIBLE);
        }
    }

    private void markMoveEnteredByDragging(int from, int to) {
        pendingDraggedMoveFrom = from;
        pendingDraggedMoveTo = to;
    }

    private boolean consumeDraggedMove(int from, int to) {
        if (pendingDraggedMoveFrom != from || pendingDraggedMoveTo != to) {
            return false;
        }
        clearPendingDraggedMove();
        return true;
    }

    private void clearPendingDraggedMove() {
        pendingDraggedMoveFrom = -1;
        pendingDraggedMoveTo = -1;
    }

    public void updateSelectedSquares() {
        int move = gameApi.getDisplayedPosition().getMyMove();
        int lastMoveFrom = -1, lastMoveTo = -1;
        if (move != 0) {
            lastMoveFrom = Move.getFrom(move);
            lastMoveTo = Move.getTo(move);
        }

        final int count = chessBoardView.getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = chessBoardView.getChildAt(i);

            if (child instanceof ChessSquareView) {
                final ChessSquareView squareView = (ChessSquareView) child;
                final int pos = squareView.getPos();
                squareView.setSelected(pos == selectedPosition);
                squareView.setFocussed(pos == dpadPos);
                squareView.setHighlighted(
                        pos == lastMoveFrom
                                || pos == lastMoveTo
                                || highlightedPositions.contains(pos));
                squareView.setMove(moveToPositions.contains(i));
                int piece =
                        gameApi.getDisplayedPosition()
                                .pieceAt(
                                        gameApi.getTurn() == BoardConstants.WHITE
                                                ? BoardConstants.BLACK
                                                : BoardConstants.WHITE,
                                        pos);
                squareView.setBelowPiece(piece != BoardConstants.FIELD);
                String nextDescription = getFieldDescription(pos);
                // Log.d(TAG, "next " + nextDescription);
                CharSequence currentDescription = squareView.getContentDescription();
                if (currentDescription == null
                        || !nextDescription.contentEquals(currentDescription)) {
                    squareView.setContentDescription(nextDescription);
                }
            }
        }
    }

    public void resetSelectedSquares() {
        Log.d(TAG, "resetSelectedSquares");
        selectPosition(-1);
        premoveFrom = -1;
        premoveTo = -1;
        highlightedPositions.clear();
        moveToPositions.clear();
        updateSelectedSquares();
    }

    public void updatePieceDescriptions() {
        if (textViewWhitePieces != null && textViewBlackPieces != null) {
            textViewWhitePieces.setText(getPiecesDescription(BoardConstants.WHITE));
            textViewBlackPieces.setText(getPiecesDescription(BoardConstants.BLACK));
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {

        // View v = getWindow().getCurrentFocus();
        int c = (event.getUnicodeChar());
        Log.i(TAG, "onKeyDown " + keyCode + " = " + (char) c);
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            // showMenu();
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (chessBoardView == null || !chessBoardView.cancelActiveDrag()) {
                showExitConfirmationDialog();
            }
            return true;
        }

        // preference is to skip a carriage return
        if (skipReturn && (char) c == '\r') {
            return true;
        }

        if (c > 48 && c < 57 || c > 96 && c < 105) {
            keyboardBuffer += ("" + (char) c);
        }
        if (keyboardBuffer.length() >= 2) {
            Log.i(TAG, "handleClickFromPositionString " + keyboardBuffer);
            // @TODO
            // _chessView.handleClickFromPositionString(keyboardBuffer);
            /*
             int index = Pos.fromString(keyboardBuffer);

               return handleMove(index);
            */
            keyboardBuffer = "";
        }

        return super.onKeyDown(keyCode, event);
    }

    protected void onTextToSpeechInitStateChanged(int initStatus, int languageStatus) {
        if (initStatus != TextToSpeech.SUCCESS) {
            doToast(getString(R.string.tts_not_loaded));
            return;
        }

        if (languageStatus == TextToSpeech.LANG_MISSING_DATA
                || languageStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
            doToast(getString(R.string.tts_locale_not_supported));
        } else {
            warnIfSpeechLanguageDiffers();
        }
    }

    protected void warnIfSpeechLanguageDiffers() {
        if (textToSpeech != null && textToSpeech.isVoiceLanguageDifferentFromApp()) {
            doToast(getString(R.string.tts_language_differs_from_app));
        }
    }

    protected void initDirectionalPad() {
        chessBoardView.setOnFocusChangeListener(
                new View.OnFocusChangeListener() {
                    @Override
                    public void onFocusChange(View v, boolean hasFocus) {
                        Log.d(TAG, "onFocusChange " + hasFocus);
                        dpadFocus(hasFocus);
                    }
                });

        chessBoardView.setOnKeyListener(
                new View.OnKeyListener() {
                    @Override
                    public boolean onKey(View v, int keyCode, KeyEvent event) {
                        if (event.getAction() == KeyEvent.ACTION_DOWN) {
                            Log.d(TAG, "onKey " + keyCode);
                            switch (keyCode) {
                                case KeyEvent.KEYCODE_DPAD_CENTER:
                                case KeyEvent.KEYCODE_ENTER:
                                    return dpadSelect();
                                case KeyEvent.KEYCODE_DPAD_DOWN:
                                    return chessBoardView.isRotated() ? dpadUp() : dpadDown();
                                case KeyEvent.KEYCODE_DPAD_LEFT:
                                    return chessBoardView.isRotated() ? dpadRight() : dpadLeft();
                                case KeyEvent.KEYCODE_DPAD_RIGHT:
                                    return chessBoardView.isRotated() ? dpadLeft() : dpadRight();
                                case KeyEvent.KEYCODE_DPAD_UP:
                                    return chessBoardView.isRotated() ? dpadDown() : dpadUp();
                            }
                        }
                        return false;
                    }
                });
    }

    protected void setPremove(int from, int to) {
        Log.d(TAG, "setPremove");
        this.premoveFrom = from;
        this.premoveTo = to;
        highlightedPositions.clear();
        highlightedPositions.add(from);
        highlightedPositions.add(to);
    }

    protected void clearPremove() {
        this.premoveFrom = -1;
        this.premoveTo = -1;
        highlightedPositions.clear();
    }

    protected void resetPremove() {
        Log.d(TAG, "resetPremove");
        clearPremove();

        rebuildBoard();
        updateSelectedSquares();
    }

    protected boolean hasPremoved() {
        return premoveFrom != -1;
    }

    protected boolean canEnterBoardMove() {
        return gameApi != null && !gameApi.hasMovePreview();
    }

    protected void setMoveToPositions(int from) {
        // Log.d(TAG, "setMoveToPositions " + from);
        moveToPositions.clear();
        // The legal-move array only describes the side whose turn it currently is. Activities that
        // allow selecting the other side (for example, while preparing a pre-move) must not show
        // those destinations as if they applied to the selected piece.
        if (canEnterBoardMove() && showMoves && isPremoveInput()) {
            for (LegalMove move : moveEntryMoves()) {
                if (Move.getFrom(move.packed) == from) {
                    moveToPositions.add(Move.getTo(move.packed));
                }
            }
        } else if (canEnterBoardMove() && showMoves && getSelectableColor() == gameApi.getTurn()) {
            int size = gameApi.getMoveArraySize();
            int move;
            for (int i = 0; i < size; i++) {
                move = gameApi.getMoveArrayAt(i);
                if (Move.getFrom(move) == from) {
                    moveToPositions.add(Move.getTo(move));
                }
            }
        }
    }

    protected ChessPieceView getPieceViewOnPosition(int pos) {
        final int count = chessBoardView.getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = chessBoardView.getChildAt(i);

            if (child instanceof ChessPieceView) {
                final ChessPieceView pieceView = (ChessPieceView) child;
                if (pieceView.getPos() == pos) {
                    return pieceView;
                }
            }
        }
        return null;
    }

    protected ChessSquareView getSquareAt(int pos) {
        final int count = chessBoardView.getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = chessBoardView.getChildAt(i);

            if (child instanceof ChessSquareView) {
                final ChessSquareView squareView = (ChessSquareView) child;
                if (squareView.getPos() == pos) {
                    return squareView;
                }
            }
        }
        return null;
    }

    protected String getFieldDescription(int pos) {
        String sPos = Pos.toString(pos).toUpperCase(Locale.getDefault());
        if (PieceSets.selectedBlindfoldMode != PieceSets.BLINDFOLD_HIDE_PIECES) {
            int whitePiece = gameApi.getDisplayedPosition().pieceAt(BoardConstants.WHITE, pos);
            int blackPiece = gameApi.getDisplayedPosition().pieceAt(BoardConstants.BLACK, pos);
            int duckPos = gameApi.getDisplayedPosition().getDuckPos();

            if (whitePiece != BoardConstants.FIELD) {
                if (selectedPosition == pos) {
                    return getString(
                                    R.string.square_selected_with_piece_description,
                                    sPos,
                                    getString(R.string.piece_white),
                                    getString(Piece.toResource(whitePiece)))
                            + getFieldColorDescription(pos)
                            + getAttackersAndDefendersDescription(pos);
                }
                return getString(
                                R.string.square_with_color_and_piece_description,
                                sPos,
                                getString(R.string.piece_white),
                                getString(Piece.toResource(whitePiece)))
                        + getFieldColorDescription(pos)
                        + getAttackersAndDefendersDescription(pos);
            } else if (blackPiece != BoardConstants.FIELD) {
                if (selectedPosition == pos) {
                    return getString(
                                    R.string.square_selected_with_piece_description,
                                    sPos,
                                    getString(R.string.piece_black),
                                    getString(Piece.toResource(blackPiece)))
                            + getFieldColorDescription(pos)
                            + getAttackersAndDefendersDescription(pos);
                }
                return getString(
                                R.string.square_with_color_and_piece_description,
                                sPos,
                                getString(R.string.piece_black),
                                getString(Piece.toResource(blackPiece)))
                        + getFieldColorDescription(pos)
                        + getAttackersAndDefendersDescription(pos);
            } else if (pos == duckPos) {
                return (getString(
                                selectedPosition == pos
                                        ? R.string.square_selected_with_duck_description
                                        : R.string.square_with_duck_description,
                                getString(Piece.toResource(BoardConstants.DUCK)),
                                Pos.toString(pos)))
                        + getFieldColorDescription(pos);
            }
        }

        String selectedMessage =
                selectedPosition == pos ? getString(R.string.tts_selected) + " " : "";
        return selectedMessage
                + sPos
                + getFieldColorDescription(pos)
                + getAttackersAndDefendersDescription(pos);
    }

    protected String getFieldColorDescription(int pos) {
        if (fieldColorDescriptions) {
            return ". "
                    + (Pos.getFieldColor(pos) == BoardConstants.WHITE
                            ? getString(R.string.square_color_description_light)
                            : getString(R.string.square_color_description_dark));
        }
        return "";
    }

    protected String getAttackersAndDefendersDescription(int pos) {
        String sRet = "";
        if (includeAttackersAndDefendersInFieldDescription) {
            int[] positions =
                    attackersForDescription(
                            pos,
                            gameApi.getTurn() == BoardConstants.BLACK
                                    ? BoardConstants.WHITE
                                    : BoardConstants.BLACK);
            if (positions.length > 0) {
                sRet +=
                        ". "
                                + getString(
                                        R.string.attacked_by_pieces,
                                        getPieceDescriptionsForPosition(positions));
            }
            positions = attackersForDescription(pos, gameApi.getTurn());
            if (positions.length > 0) {
                sRet +=
                        ". "
                                + getString(
                                        R.string.defended_by_pieces,
                                        getPieceDescriptionsForPosition(positions));
            }
        }

        return sRet;
    }

    protected int[] attackersForDescription(int square, int color) {
        return gameApi.getDisplayedPosition().getAttackerPositionsTo(square, color);
    }

    protected String getPieceDescriptionsForPosition(int[] positions) {
        if (positions.length > 0) {
            StringBuilder pieceDescriptions = new StringBuilder();
            for (int i = 0; i < positions.length; i++) {
                int piece =
                        gameApi.getDisplayedPosition().pieceAt(BoardConstants.WHITE, positions[i]);
                if (piece == BoardConstants.FIELD) {
                    piece =
                            gameApi.getDisplayedPosition()
                                    .pieceAt(BoardConstants.BLACK, positions[i]);
                }
                if (piece != BoardConstants.FIELD) {
                    String sPos = Pos.toString(positions[i]).toUpperCase(Locale.getDefault());
                    String sPiece = getString(Piece.toResource(piece));
                    pieceDescriptions.append(
                            getString(R.string.square_with_piece_description, sPiece, sPos));
                    if (i < positions.length - 1) {
                        pieceDescriptions.append(", ");
                    }
                }
            }

            return pieceDescriptions.toString();
        }
        return "";
    }

    protected String getMoveDescription(boolean forTTS, String sMove, int move) {
        if (move != 0) {
            return MoveSpeech.describe(moveResources(forTTS), sMove, move, useLongMoveFormat);
        }
        return "";
    }

    private Resources moveResources(boolean forTTS) {
        return forTTS && textToSpeech.isReady()
                ? textToSpeech.getLocalizedResources()
                : getResources();
    }

    /** Shows the side to move; the empty dot of the other side stays silent for screen readers. */
    protected void showTurn(ImageView indicator, int color, boolean onTurn) {
        boolean white = color == BoardConstants.WHITE;
        indicator.setImageResource(
                !onTurn
                        ? R.drawable.turnempty
                        : white ? R.drawable.turnwhite : R.drawable.turnblack);
        indicator.setContentDescription(
                onTurn
                        ? getString(
                                white
                                        ? R.string.analysis_white_to_move
                                        : R.string.analysis_black_to_move)
                        : null);
        indicator.setImportantForAccessibility(
                onTurn
                        ? View.IMPORTANT_FOR_ACCESSIBILITY_YES
                        : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /**
     * Gives the remaining time in words, only when a screen reader asks for it. A screen reader
     * reads every change of the item it is on, so the ticking is kept from it while it is there.
     */
    protected void describeClock(TextView clock, Supplier<String> description) {
        ViewCompat.setAccessibilityDelegate(
                clock,
                new AccessibilityDelegateCompat() {
                    @Override
                    public void onInitializeAccessibilityNodeInfo(
                            @NonNull View host, @NonNull AccessibilityNodeInfoCompat info) {
                        super.onInitializeAccessibilityNodeInfo(host, info);
                        info.setContentDescription(description.get());
                    }

                    @Override
                    public void sendAccessibilityEventUnchecked(
                            @NonNull View host, @NonNull AccessibilityEvent event) {
                        boolean reading =
                                host.isAccessibilityFocused()
                                        || ((View) host.getParent()).isAccessibilityFocused();
                        if (!reading
                                || event.getEventType()
                                        != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                            super.sendAccessibilityEventUnchecked(host, event);
                        }
                    }
                });
    }

    protected String getLastMoveDescription(boolean forTTS) {
        GameApi.DisplayPosition position = gameApi.getDisplayedPosition();
        String description =
                getMoveDescription(forTTS, position.getMyMoveToString(), position.getMyMove());
        return description.isEmpty() || position.getMyDuckPos() == -1
                ? description
                : MoveSpeech.withDuck(moveResources(forTTS), description, position.getMyDuckPos());
    }

    protected String getLastMoveAndTurnDescription(boolean forTTS) {
        String sMove = getLastMoveDescription(forTTS);
        if (!sMove.isEmpty()) {
            if (!addTurnInMoveDescription || gameApi.isEnded()) {
                return sMove;
            }
            return gameApi.getTurn() == BoardConstants.BLACK
                    ? getString(R.string.last_white_move_description, sMove)
                    : getString(R.string.last_black_move_description, sMove);
        }
        return "";
    }

    protected String getPiecesDescription(final int turn) {
        String ret = "";
        ArrayList<Integer> positions = new ArrayList<Integer>();
        final int[] pieceOrder = {
            BoardConstants.KING,
            BoardConstants.ROOK,
            BoardConstants.QUEEN,
            BoardConstants.BISHOP,
            BoardConstants.KNIGHT,
            BoardConstants.PAWN
        };
        for (int piece : pieceOrder) {
            positions.clear();
            for (int col = 0; col < 8; col++) {
                for (int row = 0; row < 8; row++) {
                    int pos = Pos.fromColAndRow(col, row);
                    if (gameApi.getDisplayedPosition().pieceAt(turn, pos) == piece) {
                        positions.add(pos);
                    }
                }
            }
            if (positions.size() > 0) {
                ret +=
                        getString(Piece.toResource(piece))
                                + " "
                                + positions.stream()
                                        .map(Pos::toString)
                                        .collect(Collectors.joining(", "))
                                + ". ";
            }
        }
        return getString(turn == BoardConstants.WHITE ? R.string.piece_white : R.string.piece_black)
                + ": "
                + ret;
    }

    protected class MyClickListener implements View.OnClickListener {

        @Override
        public void onClick(View view) {
            if (view instanceof ChessSquareView) {
                Log.d(TAG, "onClick");
                if (hasPremoved()) {
                    resetPremove();
                } else {
                    final int toPos = ((ChessSquareView) view).getPos();
                    selectPosition(toPos);
                }
            }
        }
    }

    protected class MyDragListener implements View.OnDragListener {

        @Override
        public boolean onDrag(View view, DragEvent event) {
            int action = event.getAction();
            if (view instanceof ChessSquareView) {
                final int pos = ((ChessSquareView) view).getPos();

                switch (event.getAction()) {
                    case DragEvent.ACTION_DRAG_ENTERED:
                        // Repainting each square the finger crosses leaves a ghost
                        // trail on e-ink.
                        if (!EinkMode.isReduceAnimations()) {
                            view.setSelected(true);
                        }
                        break;
                    case DragEvent.ACTION_DRAG_EXITED:
                        if (!EinkMode.isReduceAnimations()) {
                            view.setSelected(false);
                        }
                        break;
                    case DragEvent.ACTION_DRAG_STARTED:
                        // all listeners allow drag started
                        break;
                    case DragEvent.ACTION_DRAG_LOCATION:
                        break;
                    case DragEvent.ACTION_DROP:
                        {
                            View fromView = (View) event.getLocalState();
                            if (fromView != null) {
                                fromView.setVisibility(View.VISIBLE);

                                if (fromView instanceof ChessPieceView) {
                                    ChessPieceView pieceViewFrom = (ChessPieceView) fromView;
                                    final int toPos = ((ChessSquareView) view).getPos();
                                    final int fromPos = pieceViewFrom.getPos();

                                    if (toPos == fromPos) {
                                        // a click
                                        selectPosition(toPos);
                                    } else {
                                        markMoveEnteredByDragging(fromPos, toPos);
                                        if (reusesPieceViews()) {
                                            // A committed move will reconcile the board. A rejected
                                            // move or a pending promotion keeps the piece here.
                                            if (!requestMove(fromPos, toPos)) {
                                                clearPendingDraggedMove();
                                            }
                                        } else {
                                            pieceViewFrom.setPos(toPos);
                                            chessBoardView.layoutChild(pieceViewFrom);
                                            requestMove(fromPos, toPos);
                                        }
                                        selectPosition(-1);
                                    }
                                    ChessBoardActivity.this.updateSelectedSquares();
                                }
                            }

                            break;
                        }
                    case DragEvent.ACTION_DRAG_ENDED:
                        {
                            final View droppedView = (View) event.getLocalState();
                            if (droppedView != null
                                    && droppedView.getVisibility() != View.VISIBLE) {
                                droppedView.post(
                                        new Runnable() {
                                            @Override
                                            public void run() {
                                                droppedView.setVisibility(View.VISIBLE);
                                            }
                                        });
                            }
                            break;
                        }
                    default:
                        break;
                }
                return true;
            }
            return false;
        }
    }

    protected void applySquareDragListeners() {
        final int count = chessBoardView.getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = chessBoardView.getChildAt(i);
            if (child instanceof ChessSquareView) {
                child.setOnDragListener(
                        useAccessibilityDrag ? myAccessibilityDragListener : myDragListener);
            }
        }
    }

    private void resetAccessibilityDragState() {
        if (accessibilityDragDwellRunnable != null) {
            accessibilityDragHandler.removeCallbacks(accessibilityDragDwellRunnable);
            accessibilityDragDwellRunnable = null;
        }
        accessibilityDragHoverPos = -1;
        accessibilityDragFromPos = -1;
    }

    private void scheduleAccessibilityDwellSelection(final int pos) {
        if (!canEnterBoardMove() || accessibilityDragFromPos != -1) {
            return;
        }
        if (accessibilityDragDwellRunnable != null) {
            accessibilityDragHandler.removeCallbacks(accessibilityDragDwellRunnable);
        }
        accessibilityDragDwellRunnable =
                () -> {
                    if (accessibilityDragFromPos != -1 || accessibilityDragHoverPos != pos) {
                        return;
                    }
                    if (!canEnterBoardMove() || gameApi.isEnded()) {
                        return;
                    }
                    int piece = gameApi.getDisplayedPosition().pieceAt(getSelectableColor(), pos);
                    if (piece != BoardConstants.FIELD) {
                        accessibilityDragFromPos = pos;
                        selectedPosition = pos;
                        setMoveToPositions(pos);
                        updateSelectedSquares();
                        feedbackSelect();
                        if (textToSpeech.isEnabled()) {
                            textToSpeech.doSpeak(getFieldDescription(pos));
                        }
                    }
                };
        accessibilityDragHandler.postDelayed(
                accessibilityDragDwellRunnable, accessibilityDragDwellMs);
    }

    private void scheduleAccessibilityDwellLastMoveRepeat(final int pos) {
        if (accessibilityDragDwellRunnable != null) {
            accessibilityDragHandler.removeCallbacks(accessibilityDragDwellRunnable);
        }
        accessibilityDragDwellRunnable =
                () -> {
                    if (!announceLastMoveWhenOverEmptySquare || accessibilityDragHoverPos != pos) {
                        return;
                    }
                    boolean hasPiece = gameApi.getDisplayedPosition().hasAnyPieceOnPosition(pos);
                    if (hasPiece || !textToSpeech.isEnabled()) {
                        return;
                    }
                    String lastMoveDescription = getLastMoveDescription(true);
                    if (!lastMoveDescription.isEmpty()) {
                        textToSpeech.doSpeak(lastMoveDescription, TextToSpeech.QUEUE_ADD);
                    }
                };
        accessibilityDragHandler.postDelayed(
                accessibilityDragDwellRunnable, accessibilityDragLastMoveDelayMs);
    }

    private void handleAccessibilitySquareEntered(int pos, boolean emitCrossingHaptic) {
        if (accessibilityDragHoverPos != pos) {
            accessibilityDragHoverPos = pos;
            if (accessibilityDragDwellRunnable != null) {
                accessibilityDragHandler.removeCallbacks(accessibilityDragDwellRunnable);
                accessibilityDragDwellRunnable = null;
            }
            if (emitCrossingHaptic) {
                boolean hasPiece = gameApi.getDisplayedPosition().hasAnyPieceOnPosition(pos);
                boolean isDarkSquare = Pos.getFieldColor(pos) == BoardConstants.BLACK;
                boolean isBlackPiece =
                        gameApi.getDisplayedPosition().pieceAt(BoardConstants.BLACK, pos)
                                != BoardConstants.FIELD;
                hapticFeedbackTick(hasPiece, isDarkSquare, isBlackPiece);
            }
            if (textToSpeech.isEnabled()) {
                textToSpeech.doSpeak(getFieldDescription(pos));
            }
            boolean hasPiece =
                    pos == gameApi.getDisplayedPosition().getDuckPos()
                            || gameApi.getDisplayedPosition().pieceAt(BoardConstants.WHITE, pos)
                                    != BoardConstants.FIELD
                            || gameApi.getDisplayedPosition().pieceAt(BoardConstants.BLACK, pos)
                                    != BoardConstants.FIELD;
            if (hasPiece) {
                scheduleAccessibilityDwellSelection(pos);
            } else {
                scheduleAccessibilityDwellLastMoveRepeat(pos);
            }
        }
    }

    protected class MyAccessibilityDragListener implements View.OnDragListener {
        @Override
        public boolean onDrag(View view, DragEvent event) {
            if (!(view instanceof ChessSquareView)) {
                return false;
            }

            final int pos = ((ChessSquareView) view).getPos();
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_STARTED:
                    resetAccessibilityDragState();
                    final View fromView = (View) event.getLocalState();
                    if (fromView instanceof ChessSquareView) {
                        handleAccessibilitySquareEntered(
                                ((ChessSquareView) fromView).getPos(), false);
                    } else if (fromView instanceof ChessPieceView) {
                        handleAccessibilitySquareEntered(
                                ((ChessPieceView) fromView).getPos(), false);
                    }
                    break;
                case DragEvent.ACTION_DRAG_ENTERED:
                    handleAccessibilitySquareEntered(pos, true);
                    break;
                case DragEvent.ACTION_DRAG_EXITED:
                    view.setSelected(false);
                    break;
                case DragEvent.ACTION_DROP:
                    if (accessibilityDragFromPos != -1 && accessibilityDragFromPos != pos) {
                        markMoveEnteredByDragging(accessibilityDragFromPos, pos);
                        requestMove(accessibilityDragFromPos, pos);
                    }
                    selectPosition(-1);
                    updateSelectedSquares();
                    break;
                case DragEvent.ACTION_DRAG_ENDED:
                    if (!event.getResult() && selectedPosition != -1) {
                        selectPosition(-1);
                    }
                    resetAccessibilityDragState();
                    break;
                default:
                    break;
            }
            return true;
        }
    }

    protected class MyTouchListener implements View.OnTouchListener {
        public boolean onTouch(View view, MotionEvent motionEvent) {
            int action = motionEvent.getAction();
            if (hasPremoved()) {
                resetPremove();
            } else if (useAccessibilityDrag
                    && (view instanceof ChessPieceView || view instanceof ChessSquareView)) {
                if (action == MotionEvent.ACTION_DOWN) {
                    ClipData data = ClipData.newPlainText("", "");
                    View.DragShadowBuilder shadowBuilder = new View.DragShadowBuilder(view);
                    view.startDragAndDrop(data, shadowBuilder, view, 0);
                    return true;
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    return true;
                }
            } else if (!canEnterBoardMove()) {
                return true;
            } else if (EinkMode.isDragDisabled() && view instanceof ChessPieceView) {
                // Tap to move, no drag: the drag shadow is a translucent surface
                // the compositor slides at touch frame rate, which smears across
                // an e-ink panel. Tap to select, tap the destination to move.
                if (action == MotionEvent.ACTION_UP) {
                    ChessBoardActivity.this.selectPosition(((ChessPieceView) view).getPos());
                    return true;
                }
                return action == MotionEvent.ACTION_DOWN;
            } else if (view instanceof ChessPieceView) {
                if (action == MotionEvent.ACTION_DOWN) {
                    final ChessPieceView pieceView = (ChessPieceView) view;
                    int from = pieceView.getPos();
                    if (selectedPosition != from) {
                        ChessBoardActivity.this.setMoveToPositions(pieceView.getPos());
                        ChessBoardActivity.this.updateSelectedSquares();
                    }

                    ClipData data = ClipData.newPlainText("", "");
                    View.DragShadowBuilder shadowBuilder = new MagnifyingDragShadowBuilder(view);
                    view.startDragAndDrop(data, shadowBuilder, view, 0);
                    view.setVisibility(View.INVISIBLE);
                    return true;
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    view.setVisibility(View.VISIBLE);
                    view.invalidate();
                    return true;
                }
            }
            return false;
        }
    }

    public static int chessStateToR(int s) {
        switch (s) {
            case BoardConstants.HILL_WIN:
                return R.string.state_hill_win;
            case BoardConstants.DUCK_STALEMATE_WIN:
                return R.string.state_duck_stalemate_win;
            case BoardConstants.MATE:
                return R.string.state_mate;
            case BoardConstants.DRAW_MATERIAL:
                return R.string.state_draw_material;
            case BoardConstants.CHECK:
                return R.string.state_check;
            case BoardConstants.STALEMATE:
                return R.string.state_draw_stalemate;
            case BoardConstants.DRAW_50:
                return R.string.state_draw_50;
            case BoardConstants.DRAW_REPEAT:
                return R.string.state_draw_repeat;
            case BoardConstants.BLACK_FORFEIT_TIME:
                return R.string.state_black_forfeits_time;
            case BoardConstants.WHITE_FORFEIT_TIME:
                return R.string.state_white_forfeits_time;
            case BoardConstants.BLACK_RESIGNED:
                return R.string.state_black_resigned;
            case BoardConstants.WHITE_RESIGNED:
                return R.string.state_white_resigned;
            case BoardConstants.DRAW_AGREEMENT:
                return R.string.state_draw_agreement;
            default:
                return R.string.state_play;
        }
    }

    protected void dpadFocus(boolean hasFocus) {
        if (hasFocus) {
            dpadPos =
                    gameApi.getTurn() == BoardConstants.BLACK
                            ? BoardConstants.e8
                            : BoardConstants.e1;
            updateSelectedSquares();
        } else {
            dpadPos = -1;
            updateSelectedSquares();
        }
        Log.d(TAG, "dpad focus " + hasFocus + ", " + dpadPos);
    }

    public boolean dpadUp() {
        Log.d(TAG, "dpadUp " + dpadPos);
        if (dpadPos == -1) {
            return false;
        }
        if (dpadPos >= 8) {
            dpadPos -= 8;
            updateSelectedSquares();
            return true;
        }
        return false;
    }

    public boolean dpadDown() {
        Log.d(TAG, "dpadDown " + dpadPos);
        if (dpadPos == -1) {
            return false;
        }
        if (dpadPos < 56) {
            dpadPos += 8;
            updateSelectedSquares();
            return true;
        }
        return false;
    }

    public boolean dpadLeft() {
        Log.d(TAG, "dpadLeft " + dpadPos);
        if (dpadPos == -1) {
            return false;
        }
        if (Pos.col(dpadPos) > 0) {
            dpadPos--;
            updateSelectedSquares();
            return true;
        }
        return false;
    }

    public boolean dpadRight() {
        Log.d(TAG, "dpadRight " + dpadPos);
        if (dpadPos == -1) {
            return false;
        }

        if (Pos.col(dpadPos) < 7) {
            dpadPos++;
            updateSelectedSquares();
            return true;
        }
        return false;
    }

    public boolean dpadSelect() {
        Log.d(TAG, "dpadSelect " + dpadPos);
        if (dpadPos != -1) {
            selectPosition(dpadPos);
            return true;
        }
        return false;
    }

    protected void handleAmbiguousCastle(int from, int to) {
        offerMove(MoveCandidate.of(from, to));
    }

    protected void selectPosition(int pos) {
        if (pos != -1 && !canEnterBoardMove()) {
            return;
        }
        Log.d(TAG, "selectPosition " + pos + ", " + selectedPosition);
        moveToPositions.clear();
        if (gameApi.isEnded()) {
            selectedPosition = -1;
            updateSelectedSquares();
            return;
        }
        if (pos == -1) {
            if (selectedPosition != -1) {
                selectedPosition = pos;
                feedbackUnselect();
            }

            updateSelectedSquares();
        } else {
            if (selectedPosition == -1) {
                boolean isStartMove =
                        pos == gameApi.getDuckPos()
                                || gameApi.getDisplayedPosition().pieceAt(getSelectableColor(), pos)
                                        != BoardConstants.FIELD;

                if (isStartMove) {
                    selectedPosition = pos;
                    setMoveToPositions(pos);
                    feedbackSelect();
                } else {
                    selectedPosition = -1;
                    feedbackUnselect();
                }
                updateSelectedSquares();
            } else if (selectedPosition != pos) {
                if (EinkMode.isDragDisabled() && isReselectTap(pos)) {
                    // Tapping another of your own pieces re-selects it instead of
                    // attempting an illegal move. With tap to move there is no drag
                    // to fall back on, and the rejected-move detour would cost two
                    // more full board repaints before the user could try again.
                    selectedPosition = pos;
                    setMoveToPositions(pos);
                    feedbackSelect();
                    updateSelectedSquares();
                } else {
                    handleMove(pos);
                }
            } else {
                if (canCastleByStaying(pos)) {
                    handleAmbiguousCastle(selectedPosition, pos);
                }
                selectedPosition = -1;
                moveToPositions.clear();
                feedbackUnselect();
                updateSelectedSquares();
            }
        }
    }

    /**
     * Whether tapping pos while another square is selected means "select this piece instead" rather
     * than a move attempt.
     *
     * <p>Decided from the board alone, not from moveToPositions, which is only filled when "Show
     * moves" is on and only for the side to move. A move onto a square holding one of your own
     * pieces can only be castling, and the engine accepts a king move along its own rank as a
     * castling request (GameApi.requestMove), including onto its own rook. In Chess960 the king's
     * castling square can itself hold that rook.
     */
    private boolean isReselectTap(int pos) {
        if (isPremoveInput()) {
            return false;
        }
        final int color = getSelectableColor();
        if (pos == gameApi.getDuckPos() || gameApi.pieceAt(color, pos) == BoardConstants.FIELD) {
            return false;
        }
        return !(gameApi.pieceAt(color, selectedPosition) == BoardConstants.KING
                && Pos.row(selectedPosition) == Pos.row(pos));
    }

    /**
     * Color whose pieces can start a board interaction. Normally this is the side to move; online
     * activities may override it while collecting a pre-move.
     */
    protected int getSelectableColor() {
        return gameApi.getTurn();
    }

    protected void handleMove(int pos) {
        Log.d(TAG, "handleMove " + selectedPosition + ", " + pos);
        requestMove(selectedPosition, pos);
        selectedPosition = -1;
        ChessBoardActivity.this.updateSelectedSquares();
    }

    protected void updateTextViewOrSpeech(TextView textView, String text) {
        updateTextViewOrSpeech(textView, text, false);
    }

    protected void updateTextViewOrSpeech(TextView textView, String text, boolean protectSpeech) {
        if (text == null) {
            return;
        }
        if (textView == null) {
            speakIfEnabled(text, protectSpeech);
        } else {
            String currentMessage = textView.getText().toString();
            if (!currentMessage.equals(text)) {
                showLiveText(textView, text);
                speakIfEnabled(text, protectSpeech);
            }
        }
    }

    /** The screen reader announces the text, unless the app speaks it. */
    private void showLiveText(TextView textView, String text) {
        textView.setAccessibilityLiveRegion(
                textToSpeech.isEnabled()
                        ? View.ACCESSIBILITY_LIVE_REGION_NONE
                        : View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
        textView.setText(text);
    }

    protected void speakIfEnabled(String text, boolean protectSpeech) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (textToSpeech.isEnabled()) {
            if (protectSpeech) {
                speakLastMove(text);
            } else {
                textToSpeech.doSpeak(text);
            }
        }
    }

    // Queues consecutive last-move announcements. When the "protect last move
    // speech" preference is on, interrupting (QUEUE_FLUSH) speech cannot cut
    // the protected announcements off.
    protected void speakLastMove(String text) {
        textToSpeech.doSpeakLastMove(text, protectLastMoveSpeech);
    }
}
