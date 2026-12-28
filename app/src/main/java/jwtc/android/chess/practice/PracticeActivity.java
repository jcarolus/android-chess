package jwtc.android.chess.practice;

import static jwtc.android.chess.helpers.ActivityHelper.pulseAnimation;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import java.util.Locale;
import jwtc.android.chess.R;
import jwtc.android.chess.activities.ChessBoardActivity;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.matecollection.MateCollection;
import jwtc.android.chess.matecollection.MateCollectionDefaults;
import jwtc.android.chess.matecollection.MateCollectionMoveIntake;
import jwtc.android.chess.matecollection.MateKind;
import jwtc.android.chess.matecollection.MateScore;
import jwtc.android.chess.moveintake.MoveIntake;
import jwtc.android.chess.moveintake.MoveOutcome;
import jwtc.android.chess.play.MenuDialog;
import jwtc.android.chess.play.MoveEntry;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.tools.ImportActivity;
import jwtc.android.chess.tools.ImportService;
import jwtc.chess.board.BoardConstants;

public class PracticeActivity extends ChessBoardActivity implements MateCollection.Listener {
    private static final String TAG = "PracticeActivity";
    private static final Uri DOWNLOADS = Uri.parse("https://www.jwtc.nl/files/#practice-heading");
    private MateCollection mateCollection;
    private MateCollectionDefaults collectionDefaults;
    private boolean emptyCollection;
    private boolean regularPractice;
    private boolean collectionOpen;
    private View practiceStart;
    private MoveEntry moveEntry;
    private TextView textViewPracticeMove, textViewPercentage, textViewSolution;
    private MaterialButton buttonNext, buttonRetry;
    private ImageView imageTurn, imgStatus;

    private LinearProgressIndicator percentBar;
    private static final String RUSH_BEST = "practiceRushBest";
    private final Handler rushHandler = new Handler(Looper.getMainLooper());
    private final Runnable rushTick = this::tickRush;
    private PracticeRush rush;
    private Bundle rushPosition;
    private boolean advancePending;
    private long advanceAt;
    private String pendingFeedback = "";
    private boolean resultRecorded;
    private boolean foreground;
    private Dialog resultDialog;
    private Dialog abandonDialog;
    private AlertDialog positionDialog;
    private View rushStart;
    private TextView rushStatus;
    private LinearProgressIndicator rushTimeBar;
    private OnBackPressedCallback practiceBack;

    private long now() {
        return SystemClock.elapsedRealtime();
    }

    @Override
    protected boolean canEnterBoardMove() {
        return (regularPractice || rush != null) && super.canEnterBoardMove();
    }

    @Override
    protected MoveIntake moveIntake() {
        MoveIntake ordinary = new MateCollectionMoveIntake(gameApi, mateCollection);
        return candidate -> {
            if (!regularPractice && rush == null) {
                return MoveOutcome.rejected(MoveOutcome.Reason.NOT_READY);
            }
            if (rush != null) {
                if (rush.expire(now())) {
                    finishRush();
                }
                if (rush.finish() != null || advancePending || rush.deadline() == 0) {
                    return MoveOutcome.rejected(MoveOutcome.Reason.NOT_READY);
                }
            }
            return ordinary.offer(candidate);
        };
    }

    @Override
    protected void onMoveRejected(MoveOutcome.Reason reason) {
        if (reason == MoveOutcome.Reason.ENDED) {
            setMessage(getString(R.string.practice_finished_position));
        }
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.practice);

        ActivityHelper.fixPaddings(this, findViewById(R.id.root_layout));

        gameApi = new GameApi();
        mateCollection = new MateCollection(this, MateKind.PRACTICE_POSITIONS, gameApi, this);
        collectionDefaults =
                new MateCollectionDefaults(
                        this,
                        MateKind.PRACTICE_POSITIONS,
                        savedInstanceState,
                        this::importDefaultPositions);

        switchSound = findViewById(R.id.SwitchSound);
        switchMoveToSpeech = findViewById(R.id.SwitchSpeech);

        textViewPracticeMove = findViewById(R.id.TextViewPracticeMove);
        textViewPercentage = findViewById(R.id.TextViewPercentage);
        textViewSolution = findViewById(R.id.TextViewSolution);
        textViewWhitePieces = findViewById(R.id.TextViewWhitePieces);
        textViewBlackPieces = findViewById(R.id.TextViewBlackPieces);
        imageTurn = findViewById(R.id.ImageTurn);
        imgStatus = findViewById(R.id.ImageStatus);
        buttonNext = findViewById(R.id.ButtonPracticeNext);

        buttonNext.setOnClickListener(arg0 -> mateCollection.next());

        buttonRetry = findViewById(R.id.ButtonPracticeRetry);
        buttonRetry.setOnClickListener(arg0 -> mateCollection.retry());
        buttonRetry.setEnabled(false);

        percentBar = findViewById(R.id.percentBar);
        practiceStart = findViewById(R.id.StartPracticeRegular);
        ((ImageView) practiceStart.findViewById(R.id.start_item_icon))
                .setImageResource(R.drawable.percent);
        ((TextView) practiceStart.findViewById(R.id.start_item_title))
                .setText(R.string.practice_no_rush);
        practiceStart.setContentDescription(getString(R.string.practice_no_rush));
        practiceStart.setOnClickListener(v -> startRegularPractice());
        rushStart = findViewById(R.id.StartPracticeRush);
        rushStatus = findViewById(R.id.PracticeRushStatus);
        rushTimeBar = findViewById(R.id.PracticeRushTimeBar);
        ((ImageView) rushStart.findViewById(R.id.start_item_icon))
                .setImageResource(R.drawable.ic_stopwatch);
        rushStart.setOnClickListener(v -> startRush());
        restoreRush(savedInstanceState);
        mateCollection.setScoreTrackingEnabled(rush == null);
        practiceBack =
                new OnBackPressedCallback(rush != null) {
                    @Override
                    public void handleOnBackPressed() {
                        if (rush == null) {
                            returnToChoices();
                            return;
                        }
                        if (rush.finish() != null) {
                            finishRush();
                            return;
                        }
                        if (abandonDialog != null) {
                            return;
                        }
                        abandonDialog =
                                new MaterialAlertDialogBuilder(PracticeActivity.this)
                                        .setTitle(R.string.practice_rush_abandon_title)
                                        .setMessage(R.string.practice_rush_abandon_message)
                                        .setPositiveButton(
                                                R.string.practice_rush_end,
                                                (dialog, which) -> {
                                                    if (rush != null && rush.expire(now())) {
                                                        finishRush();
                                                    } else {
                                                        returnToChoices();
                                                    }
                                                })
                                        .setNegativeButton(R.string.button_cancel, null)
                                        .create();
                        abandonDialog.setOnDismissListener(dialog -> abandonDialog = null);
                        abandonDialog.show();
                    }
                };
        getOnBackPressedDispatcher().addCallback(this, practiceBack);
        updatePracticeViews();

        ActivityResultLauncher<String[]> pickFile =
                registerForActivityResult(
                        new ActivityResultContracts.OpenDocument(),
                        uri -> {
                            if (uri != null) {
                                Intent intent = new Intent(this, ImportActivity.class);
                                intent.setData(uri);
                                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                intent.putExtra("mode", ImportService.IMPORT_PRACTICE);
                                startActivity(intent);
                            }
                        });
        View.OnClickListener openMenu =
                v ->
                        new MenuDialog(
                                        this,
                                        (request, data) ->
                                                onMenuItem(data.getString("item"), pickFile),
                                        0,
                                        emptyCollection
                                                ? R.array.practice_empty_menu
                                                : R.array.practice_menu)
                                .show();
        findViewById(R.id.ButtonMenu)
                .setOnClickListener(
                        v -> {
                            if (rush == null) {
                                openMenu.onClick(v);
                            }
                        });
        findViewById(R.id.EmptyCollectionMenu).setOnClickListener(openMenu);

        moveEntry = new MoveEntry(this);
        afterCreate();
        View boardAreaLayout = findViewById(R.id.board_area);
        if (boardAreaLayout == null) {
            boardAreaLayout = findViewById(R.id.includeboard);
        }
        initBoardLayoutSizing(
                findViewById(R.id.root_layout),
                boardAreaLayout,
                findViewById(R.id.play_controls),
                findViewById(R.id.play_board_top),
                findViewById(R.id.play_board_bottom));

        chessBoardViewFocus(rush != null);
    }

    @Override
    public void showExitConfirmationDialog() {
        getOnBackPressedDispatcher().onBackPressed();
    }

    private void onMenuItem(String item, ActivityResultLauncher<String[]> pickFile) {
        if (rush != null) {
            return;
        }
        if (getString(R.string.pgntool_import_practice).equals(item)) {
            pickFile.launch(new String[] {"*/*"});
        } else if (getString(R.string.study_download_collections).equals(item)) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, DOWNLOADS));
            } catch (ActivityNotFoundException error) {
                Toast.makeText(this, DOWNLOADS.toString(), Toast.LENGTH_LONG).show();
            }
        } else if (getString(R.string.collection_restore_defaults).equals(item)) {
            collectionDefaults.restoreDefaults();
        } else if (getString(R.string.practice_choose_position).equals(item)) {
            choosePosition();
        } else if (getString(R.string.pgntool_delete_practice).equals(item)) {
            confirmDeleteCollection();
        } else if (getString(R.string.pgntool_reset_practice).equals(item)) {
            openConfirmDialog(
                    getString(R.string.pgntool_confirm_practice_reset),
                    getString(R.string.button_ok),
                    getString(R.string.button_cancel),
                    () -> {
                        pauseCollection();
                        MateCollection.resetProgress(this, MateKind.PRACTICE_POSITIONS);
                        resumeSelectedPractice();
                        doToast(getString(R.string.practice_set_reset));
                    },
                    null);
        }
    }

    private void choosePosition() {
        int total = MateCollection.countPositions(this, MateKind.PRACTICE_POSITIONS);
        if (total == 0) {
            return;
        }
        String bounds = getString(R.string.import_range_bounds, total);
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        int padding = getResources().getDimensionPixelSize(R.dimen.screen_padding);
        fields.setPadding(padding, 0, padding, 0);
        TextView label = new TextView(this);
        label.setText(bounds);
        fields.addView(label);
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        label.setLabelFor(field.getId());
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setSingleLine(true);
        field.setText(String.valueOf(mateCollection.currentPosition() + 1));
        field.setSelectAllOnFocus(true);
        fields.addView(field);

        positionDialog =
                new ChessAlertDialogBuilder(this)
                        .setTitle(R.string.practice_choose_position)
                        .setView(fields)
                        .setPositiveButton(R.string.button_ok, null)
                        .setNegativeButton(R.string.button_cancel, null)
                        .create();
        positionDialog.setOnDismissListener(dialog -> positionDialog = null);
        positionDialog.show();
        // Set after show, so that a number outside the collection keeps the dialog open.
        positionDialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                        v -> {
                            if (goToPosition(field.getText().toString(), total)) {
                                positionDialog.dismiss();
                            } else {
                                field.setError(bounds);
                            }
                        });
    }

    /** Takes the one-based number the user sees; false when the collection has no such position. */
    private boolean goToPosition(String number, int total) {
        int target;
        try {
            target = Integer.parseInt(number) - 1;
        } catch (NumberFormatException error) {
            return false;
        }
        if (target < 0 || target >= total) {
            return false;
        }
        pauseCollection();
        MateCollection.setSavedPosition(this, MateKind.PRACTICE_POSITIONS, target);
        resumeSelectedPractice();
        if (!regularPractice) {
            doToast(getString(R.string.practice_rush_position_count, target + 1, total));
        }
        return true;
    }

    private void confirmDeleteCollection() {
        openConfirmDialog(
                getString(R.string.practice_delete_confirmation)
                        + "\n\n"
                        + getString(
                                R.string.pgntool_delete_item_count,
                                MateCollection.countPositions(this, MateKind.PRACTICE_POSITIONS)),
                getString(R.string.choice_delete),
                getString(R.string.button_cancel),
                () -> {
                    pauseCollection();
                    collectionDefaults.deleteAllPositions();
                    resumeSelectedPractice();
                },
                null);
    }

    @Override
    protected void onResume() {
        super.onResume();

        Log.i(TAG, "onResume");

        useAccessibilityDrag = false;
        applySquareDragListeners();

        foreground = true;
        if (rush == null) {
            returnToChoices();
        } else {
            resumeSelectedPractice();
        }
        if (rush != null) {
            if (advancePending && !pendingFeedback.isEmpty()) {
                setMessage(pendingFeedback);
                queueRushAdvance();
            }
            tickRush();
        }
    }

    @Override
    protected void onPause() {
        foreground = false;
        rushHandler.removeCallbacks(rushTick);
        if (rush != null && rush.finish() == null) {
            rushPosition = mateCollection.savePosition();
        }
        if (resultDialog != null) {
            resultDialog.setOnDismissListener(null);
            resultDialog.dismiss();
            resultDialog = null;
        }
        if (abandonDialog != null) {
            abandonDialog.dismiss();
            abandonDialog = null;
        }
        if (positionDialog != null) {
            positionDialog.dismiss();
        }
        super.onPause();

        moveEntry.reset();
        pauseCollection();
        regularPractice = false;
    }

    @Override
    public void onPositionPreparing() {
        showCollection(true);
        buttonRetry.setEnabled(false);
        textViewSolution.setText(R.string.practice_preparing_position);
        moveEntry.update(null, null);
    }

    @Override
    public void onPositionStarted(int position, int total, int usersColor) {
        showCollection(true);
        buttonRetry.setEnabled(false);
        chessBoardView.setRotated(usersColor == BoardConstants.BLACK);

        textViewPracticeMove.setText("# " + (position + 1));
        ((TextView) findViewById(R.id.PracticePositionCount))
                .setText(getString(R.string.practice_rush_position_count, position + 1, total));
        if (rush != null) {
            rush.start(now());
            updatePracticeViews();
        }
        textViewSolution.setText("");

        imageTurn.setImageResource(
                usersColor == BoardConstants.BLACK ? R.drawable.turnblack : R.drawable.turnwhite);

        imgStatus.setImageResource(R.drawable.ic_check_none);
        updateMoveEntry();
    }

    @Override
    public void onEmptyCollection() {
        showCollection(false);
        moveEntry.update(null, null);
        collectionDefaults.onEmptyCollection();
    }

    private void importDefaultPositions() {
        Intent intent = new Intent(this, ImportActivity.class);
        intent.putExtra("mode", ImportService.IMPORT_PRACTICE);
        startActivity(intent);
    }

    private void showCollection(boolean hasPositions) {
        emptyCollection = !hasPositions;
        findViewById(R.id.board_area).setVisibility(hasPositions ? View.VISIBLE : View.INVISIBLE);
        findViewById(R.id.play_controls)
                .setVisibility(hasPositions ? View.VISIBLE : View.INVISIBLE);
        findViewById(R.id.EmptyCollection).setVisibility(hasPositions ? View.GONE : View.VISIBLE);
        buttonNext.setEnabled(hasPositions);
        buttonRetry.setEnabled(false);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        collectionDefaults.saveState(state);
        if (rush != null) {
            Bundle saved = new Bundle();
            saved.putLong("deadline", rush.deadline());
            saved.putInt("solved", rush.solved());
            saved.putInt("mistakes", rush.mistakes());
            saved.putString("finish", rush.finish() == null ? null : rush.finish().name());
            saved.putBoolean("advance", advancePending);
            saved.putLong("advanceAt", advanceAt);
            saved.putString("feedback", pendingFeedback);
            saved.putBoolean("recorded", resultRecorded);
            saved.putBundle(
                    "position",
                    foreground && rush.finish() == null
                            ? mateCollection.savePosition()
                            : rushPosition);
            state.putBundle("practiceRush", saved);
        }
    }

    @Override
    protected void onDestroy() {
        rushHandler.removeCallbacksAndMessages(null);
        collectionDefaults.close();
        super.onDestroy();
    }

    @Override
    public void onEndOfCollection() {
        if (rush != null) {
            rush.collectionCompleted(now());
            finishRush();
            return;
        }
        setMessage(getString(R.string.practice_completed_collection));
    }

    @Override
    public void onScore(MateScore score) {
        textViewPercentage.setText(
                String.format(
                        Locale.getDefault(Locale.Category.FORMAT),
                        "%d / %d = %.1f %%",
                        score.solved,
                        score.played,
                        score.percentage()));
        percentBar.setProgressCompat((int) score.percentage(), /* animated= */ true);
    }

    @Override
    public void onOutcome(MateCollection.Outcome outcome, String lastMove) {
        if (rush != null && rush.expire(now())) {
            finishRush();
            return;
        }
        switch (outcome) {
            case CORRECT_REPLY:
                // The opponent's reply is already on the board.
                animateCorrect(
                        getString(R.string.puzzle_correct_move)
                                + ". "
                                + getLastMoveAndTurnDescription(false));
                break;
            case SOLVED:
                buttonRetry.setEnabled(false);
                animateCorrect(getString(R.string.puzzle_correct_move));
                break;
            case WRONG_REPLY:
                buttonRetry.setEnabled(true);
                animateWrong(
                        (lastMove.isEmpty() ? "" : getLastMoveDescription(false) + " ")
                                + getString(R.string.puzzle_not_correct_move));
                break;
        }
        if (rush != null && outcome != MateCollection.Outcome.CORRECT_REPLY) {
            if (outcome == MateCollection.Outcome.SOLVED) {
                rush.solved(now());
            } else {
                rush.mistake(now());
            }
            if (rush.finish() != null) {
                finishRush();
            } else {
                queueRushAdvance();
                updatePracticeViews();
            }
        }
    }

    private void restoreRush(Bundle state) {
        Bundle saved = state == null ? null : state.getBundle("practiceRush");
        if (saved == null) {
            return;
        }
        String finish = saved.getString("finish");
        rush =
                new PracticeRush(
                        saved.getLong("deadline"),
                        saved.getInt("solved"),
                        saved.getInt("mistakes"),
                        finish == null ? null : PracticeRush.Finish.valueOf(finish));
        advancePending = saved.getBoolean("advance");
        advanceAt = saved.getLong("advanceAt");
        pendingFeedback = saved.getString("feedback", "");
        resultRecorded = saved.getBoolean("recorded");
        rushPosition = saved.getBundle("position");
    }

    private void startRush() {
        if (rush != null || emptyCollection) {
            return;
        }
        rush = new PracticeRush();
        regularPractice = false;
        rushPosition = null;
        resultRecorded = false;
        advancePending = false;
        mateCollection.setScoreTrackingEnabled(false);
        updatePracticeViews();
        resumeSelectedPractice();
        tickRush();
    }

    private void updatePracticeViews() {
        boolean active = rush != null;
        boolean selected = active || regularPractice;
        practiceStart.setVisibility(selected ? View.GONE : View.VISIBLE);
        rushStart.setVisibility(selected ? View.GONE : View.VISIBLE);
        findViewById(R.id.PracticeRegularProgress)
                .setVisibility(regularPractice ? View.VISIBLE : View.GONE);
        textViewSolution.setVisibility(selected ? View.VISIBLE : View.GONE);
        findViewById(R.id.PracticePositionCount).setVisibility(selected ? View.VISIBLE : View.GONE);
        findViewById(R.id.play_board_top).setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        findViewById(R.id.play_board_bottom)
                .setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        int piecesVisibility =
                selected && getPrefs().getBoolean("show_pieces_descriptions", true)
                        ? View.VISIBLE
                        : View.GONE;
        textViewWhitePieces.setVisibility(piecesVisibility);
        textViewBlackPieces.setVisibility(piecesVisibility);
        findViewById(R.id.PracticeRushProgress).setVisibility(active ? View.VISIBLE : View.GONE);
        findViewById(R.id.ButtonMenu).setEnabled(!active);
        if (practiceBack != null) {
            practiceBack.setEnabled(selected);
        }
        chessBoardViewFocus(active);
        if (!active) {
            String title = getString(R.string.practice_rush_start);
            if (getPrefs().contains(RUSH_BEST)) {
                title +=
                        "\n"
                                + getString(
                                        R.string.practice_rush_best,
                                        getPrefs().getInt(RUSH_BEST, 0));
            }
            ((TextView) rushStart.findViewById(R.id.start_item_title)).setText(title);
            rushStart.setContentDescription(title);
            return;
        }
        long remaining = rush.remaining(now());
        long seconds = (remaining + 999) / 1000;
        String clock = String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60);
        rushStatus.setText(
                getString(R.string.practice_rush_status, clock, rush.solved(), rush.mistakes()));
        rushTimeBar.setProgressCompat((int) remaining, false);
    }

    private void chessBoardViewFocus(boolean active) {
        if (chessBoardView != null) {
            chessBoardView.setNextFocusRightId(
                    active
                            ? R.id.PracticeRushStatus
                            : regularPractice
                                    ? R.id.ButtonPracticeNext
                                    : R.id.StartPracticeRegular);
        }
    }

    private void tickRush() {
        rushHandler.removeCallbacks(rushTick);
        if (rush == null || !foreground) {
            return;
        }
        if (rush.expire(now())) {
            finishRush();
            return;
        }
        updatePracticeViews();
        if (advancePending && now() >= advanceAt && !textToSpeech.isSpeaking()) {
            advancePending = false;
            pendingFeedback = "";
            mateCollection.next();
        }
        if (rush != null && rush.finish() == null) {
            rushHandler.postDelayed(rushTick, 200);
        }
    }

    private void queueRushAdvance() {
        advancePending = true;
        pendingFeedback = textViewSolution.getText().toString();
        int delay = 1000;
        AccessibilityManager accessibility =
                (AccessibilityManager) getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (accessibility != null && accessibility.isTouchExplorationEnabled()) {
            delay = Math.max(3000, pendingFeedback.length() * 100);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                delay =
                        accessibility.getRecommendedTimeoutMillis(
                                delay, AccessibilityManager.FLAG_CONTENT_TEXT);
            }
        }
        advanceAt = now() + delay;
    }

    private void finishRush() {
        if (rush == null || rush.finish() == null) {
            return;
        }
        rushHandler.removeCallbacks(rushTick);
        if (!resultRecorded) {
            rushPosition = mateCollection.savePosition();
            int best = getPrefs().getInt(RUSH_BEST, 0);
            if (!getPrefs().contains(RUSH_BEST) || rush.solved() > best) {
                getPrefs().edit().putInt(RUSH_BEST, rush.solved()).apply();
            }
            resultRecorded = true;
        }
        mateCollection.stopPosition();
        updatePracticeViews();
        if (!foreground || resultDialog != null) {
            return;
        }
        if (abandonDialog != null) {
            abandonDialog.dismiss();
            abandonDialog = null;
        }
        int reason;
        switch (rush.finish()) {
            case MISTAKES:
                reason = R.string.practice_rush_three_mistakes;
                break;
            case COLLECTION:
                reason = R.string.practice_rush_collection_completed;
                break;
            default:
                reason = R.string.practice_rush_time_up;
                break;
        }
        resultDialog =
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.practice_rush_result_title)
                        .setMessage(
                                getString(
                                        R.string.practice_rush_result,
                                        getString(reason),
                                        rush.solved(),
                                        rush.mistakes(),
                                        getPrefs().getInt(RUSH_BEST, 0)))
                        .setPositiveButton(R.string.button_ok, null)
                        .create();
        resultDialog.setOnDismissListener(
                dialog -> {
                    resultDialog = null;
                    returnToChoices();
                });
        resultDialog.show();
    }

    private void startRegularPractice() {
        if (rush != null || regularPractice || emptyCollection) {
            return;
        }
        regularPractice = true;
        mateCollection.setScoreTrackingEnabled(true);
        updatePracticeViews();
        resumeSelectedPractice();
    }

    private void pauseCollection() {
        if (collectionOpen) {
            mateCollection.pause();
            collectionOpen = false;
        }
    }

    private void resumeSelectedPractice() {
        if (!regularPractice && rush == null) {
            refreshChoices();
        } else if (!collectionOpen) {
            collectionOpen = true;
            mateCollection.resume(rush == null ? null : rushPosition);
        }
    }

    private void refreshChoices() {
        boolean hasPositions = MateCollection.countPositions(this, MateKind.PRACTICE_POSITIONS) > 0;
        showCollection(hasPositions);
        if (!hasPositions) {
            collectionDefaults.onEmptyCollection();
        }
    }

    private void returnToChoices() {
        pauseCollection();
        rushHandler.removeCallbacks(rushTick);
        rush = null;
        rushPosition = null;
        advancePending = false;
        pendingFeedback = "";
        regularPractice = false;
        mateCollection.setScoreTrackingEnabled(true);
        moveEntry.update(null, null);
        gameApi.reset();
        chessBoardView.setRotated(false);
        correctPosition = -1;
        wrongPosition = -1;
        onPreviewPositionChanged();
        textViewSolution.setText("");
        updatePracticeViews();
        refreshChoices();
    }

    public void setMessage(String sMsg) {
        updateTextViewOrSpeech(textViewSolution, sMsg);
    }

    public void animateCorrect(String message) {
        setMessage(message);
        imgStatus.setImageResource(R.drawable.ic_check);
        pulseAnimation(imgStatus);
        if (sounds.isEnabled()) {
            sounds.playCorrect();
        }
    }

    public void animateWrong(String message) {
        setMessage(message);
        imgStatus.setImageResource(R.drawable.ic_exclamation_triangle);
        pulseAnimation(imgStatus);
        if (sounds.isEnabled()) {
            sounds.playError();
        }
    }

    @Override
    public void onMoveApplied(int move) {
        super.onMoveApplied(move);

        updateSelectedSquares();
        updateMoveEntry();
    }

    private void updateMoveEntry() {
        if (regularPractice || rush != null) {
            moveEntry.update(gameApi, gameApi.getCurrentNode());
        } else {
            moveEntry.update(null, null);
        }
    }
}
