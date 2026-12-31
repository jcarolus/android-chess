package jwtc.android.chess;

import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.SimpleCursorAdapter;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.lifecycle.ViewModelProvider;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import jwtc.android.chess.activities.ChessBoardActivity;
import jwtc.android.chess.analyze.AnalyzeActivity;
import jwtc.android.chess.gamedatabase.BulkGameEditModel;
import jwtc.android.chess.gamedatabase.GameSelectionActivity;
import jwtc.android.chess.gamedatabase.GameSelectionPreferences;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.helpers.GameStore;
import jwtc.android.chess.helpers.Utils;
import jwtc.android.chess.play.ClockPrefs;
import jwtc.android.chess.play.MoveItem;
import jwtc.android.chess.play.MoveItemAdapter;
import jwtc.android.chess.play.PlayActivity;
import jwtc.android.chess.play.SaveGameDialog;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.tools.ExportActivity;
import jwtc.android.chess.tools.ImportActivity;
import jwtc.android.chess.tools.ImportService;
import jwtc.android.chess.views.ChessPieceLabelView;
import jwtc.android.chess.views.ChessSquareView;
import jwtc.android.chess.views.PGNTagsView;
import jwtc.chess.GameFilter;
import jwtc.chess.GameRecord;
import jwtc.chess.GameSelection;
import jwtc.chess.PGNColumns;
import jwtc.chess.PGNEntry;
import jwtc.chess.Pgn;
import jwtc.chess.PgnDate;
import jwtc.chess.Pos;
import jwtc.chess.board.BoardConstants;

public class GamesListActivity extends ChessBoardActivity {
    private static final String TAG = "GamesListActivity";
    private static final int VIEW_BOARD = 1, VIEW_PGN = 2, VIEW_LIST = 3;
    private static final String EMPTY_BOARD_FEN = "8/8/8/8/8/8/8/8 w - - 0 1";
    private GameSelection selection;
    private TextView textViewResultWhite,
            textViewResultBlack,
            textViewTotal,
            textViewPlayerWhite,
            textViewPlayerBlack,
            textViewEvent,
            textViewDate;
    private MaterialButton buttonFilters, buttonOpen, buttonAnalyze, buttonEdit, buttonDelete;
    private MaterialButtonToggleGroup buttonToggleGroup;
    private GridView gridLayoutPgn;
    private ScrollView scrollViewPgn;
    private PGNTagsView pgnTagsView;
    private ListView listView;
    private ScrollView scrollView;
    private final ArrayList<MoveItem> mapMoves = new ArrayList<MoveItem>();
    private MoveItemAdapter adapterMoves;
    private SimpleCursorAdapter adapterGames;
    private SeekBar seekBarGames;
    private Cursor cursor;

    /** The Game to return to when the list is queried again; it may not be in the list. */
    private long currentGameId;

    /** The Game shown in the preview, also when its PGN failed to load, or null when none is. */
    private Long previewedGameId;

    private final ExecutorService queryExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int queryGeneration = 0;
    private boolean updatingSelection;
    private boolean previewLoaded;
    private boolean queryPending;
    private final Set<Long> checkedGameIds = new HashSet<>();
    private MaterialButton buttonBulkGames;
    private CheckBox checkBoxCurrentGame;
    private ActivityResultLauncher<String[]> pickImportFile;
    private BulkGameEditModel bulkEditModel;
    private AlertDialog bulkDialog;
    private AlertDialog gameActionsDialog;
    private String appliedFilterKey;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.gameslist);

        ActivityHelper.fixPaddings(this, findViewById(R.id.root_layout));

        gameApi = new GameApi();

        selection =
                savedInstanceState == null
                        ? null
                        : (GameSelection) savedInstanceState.getSerializable(GameSelection.EXTRA);
        if (selection == null) {
            selection = (GameSelection) getIntent().getSerializableExtra(GameSelection.EXTRA);
        }
        if (selection == null) {
            selection =
                    GameSelectionPreferences.load(getPrefs(), GameSelectionPreferences.DATABASE);
        }

        if (savedInstanceState != null) {
            long[] checked = savedInstanceState.getLongArray("checkedGameIds");
            if (checked != null) {
                for (long id : checked) {
                    checkedGameIds.add(id);
                }
            }
            appliedFilterKey = savedInstanceState.getString("checkedFilterKey");
        }
        bulkEditModel = new ViewModelProvider(this).get(BulkGameEditModel.class);

        View currentGameRow = findViewById(R.id.CurrentGameRow);
        ViewCompat.setScreenReaderFocusable(currentGameRow, true);
        textViewPlayerWhite = currentGameRow.findViewById(R.id.text_name1);
        textViewPlayerBlack = currentGameRow.findViewById(R.id.text_name2);
        textViewResultWhite = currentGameRow.findViewById(R.id.text_result_white);
        textViewResultBlack = currentGameRow.findViewById(R.id.text_result_black);
        textViewTotal = findViewById(R.id.TextViewTotal);
        textViewWhitePieces = findViewById(R.id.TextViewWhitePieces);
        textViewBlackPieces = findViewById(R.id.TextViewBlackPieces);

        seekBarGames = findViewById(R.id.SeekBarGames);
        seekBarGames.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        if (!updatingSelection) {
                            loadGame();
                        }
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar seekBar) {}

                    @Override
                    public void onStopTrackingTouch(SeekBar seekBar) {}
                });

        MaterialButton butPrev = findViewById(R.id.ButtonPrevious);
        butPrev.setOnClickListener(
                v -> {
                    int progress = seekBarGames.getProgress();
                    if (progress > 0) {
                        seekBarGames.setProgress(progress - 1);
                    }
                });

        MaterialButton butNext = findViewById(R.id.ButtonNext);
        butNext.setOnClickListener(
                v -> {
                    int progress = seekBarGames.getProgress();
                    if (cursor != null && progress + 1 < cursor.getCount()) {
                        seekBarGames.setProgress(progress + 1);
                    }
                });

        buttonOpen = findViewById(R.id.ButtonOpen);
        buttonOpen.setOnClickListener(v -> openGame());

        buttonAnalyze = findViewById(R.id.ButtonAnalyze);
        buttonAnalyze.setOnClickListener(v -> analyzeGame());

        buttonEdit = findViewById(R.id.ButtonEdit);
        buttonEdit.setOnClickListener(v -> editGame());

        buttonDelete = findViewById(R.id.ButtonDelete);
        buttonDelete.setOnClickListener(v -> deleteGame());

        checkBoxCurrentGame = currentGameRow.findViewById(R.id.CheckBoxGame);
        checkBoxCurrentGame.setEnabled(false);
        checkBoxCurrentGame.setSaveEnabled(false);
        checkBoxCurrentGame.setContentDescription(getString(R.string.gameslist_selection_actions));
        checkBoxCurrentGame.setOnClickListener(
                v -> {
                    if (checkBoxCurrentGame.isChecked()) {
                        checkedGameIds.add(currentGameId);
                    } else {
                        checkedGameIds.remove(currentGameId);
                    }
                    adapterGames.notifyDataSetChanged();
                    updateSelectionControls();
                });

        textViewDate = currentGameRow.findViewById(R.id.text_date);
        textViewEvent = currentGameRow.findViewById(R.id.text_event);

        buttonFilters = findViewById(R.id.ButtonOpenFilters);
        ActivityResultLauncher<Intent> filters =
                registerForActivityResult(
                        new ActivityResultContracts.StartActivityForResult(),
                        result -> {
                            if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                                GameSelection updated =
                                        (GameSelection)
                                                result.getData()
                                                        .getSerializableExtra(GameSelection.EXTRA);
                                if (updated != null) {
                                    selection = updated;
                                    doFilterSort();
                                }
                            }
                        });
        buttonFilters.setOnClickListener(
                v ->
                        filters.launch(
                                new Intent(this, GameSelectionActivity.class)
                                        .putExtra(
                                                GameSelectionActivity.EXTRA_RETURN_SELECTION, true)
                                        .putExtra(GameSelection.EXTRA, selection)));

        pickImportFile =
                registerForActivityResult(
                        new ActivityResultContracts.OpenDocument(),
                        uri -> {
                            if (uri != null) {
                                startActivity(
                                        new Intent(this, ImportActivity.class)
                                                .setData(uri)
                                                .addFlags(
                                                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                                                | Intent
                                                                        .FLAG_GRANT_WRITE_URI_PERMISSION)
                                                .putExtra("mode", ImportService.IMPORT_GAMES));
                            }
                        });

        buttonBulkGames = findViewById(R.id.ButtonBulkGames);
        buttonBulkGames.setOnClickListener(v -> showSelectionMenu());

        buttonToggleGroup = findViewById(R.id.ButtonToggleGroupView);

        buttonToggleGroup.addOnButtonCheckedListener(
                (group, checkedId, isChecked) -> {
                    if (isChecked) {
                        if (checkedId == R.id.ButtonToggleBoard) {
                            showBoardView();
                        } else if (checkedId == R.id.ButtonTogglePgn) {
                            showPgnView();
                        } else if (checkedId == R.id.ButtonToggleList) {
                            showListView();
                        }
                    }
                });

        scrollViewPgn = findViewById(R.id.ScrollViewPgn);
        pgnTagsView = findViewById(R.id.PGNTagsView);
        gridLayoutPgn = findViewById(R.id.GridLayoutPgn);
        gridLayoutPgn.setOnItemClickListener(null);
        gridLayoutPgn.setOnItemSelectedListener(null);
        gridLayoutPgn.setClickable(false);
        gridLayoutPgn.setLongClickable(false);

        adapterMoves = new MoveItemAdapter(this, mapMoves);
        gridLayoutPgn.setAdapter(adapterMoves);

        adapterGames =
                new SimpleCursorAdapter(
                        this,
                        R.layout.game_row,
                        null,
                        new String[] {
                            PGNColumns.WHITE,
                            PGNColumns.BLACK,
                            PGNColumns.DATE,
                            PGNColumns.EVENT,
                            PGNColumns.RESULT,
                            PGNColumns.RESULT
                        },
                        new int[] {
                            R.id.text_name1,
                            R.id.text_name2,
                            R.id.text_date,
                            R.id.text_event,
                            R.id.text_result_white,
                            R.id.text_result_black
                        }) {
                    @Override
                    public View getView(int position, View convertView, ViewGroup parent) {
                        View row = super.getView(position, convertView, parent);
                        ViewCompat.setScreenReaderFocusable(row, true);
                        bindGameRowLabels(row);
                        long id = adapterGames.getItemId(position);
                        CheckBox checkBox = row.findViewById(R.id.CheckBoxGame);
                        checkBox.setOnCheckedChangeListener(null);
                        checkBox.setChecked(checkedGameIds.contains(id));
                        checkBox.setEnabled(!bulkEditModel.isRunning() && !queryPending);
                        checkBox.setContentDescription(
                                getString(
                                        R.string.gameslist_check_game,
                                        Utils.getColumnString(cursor, PGNColumns.WHITE),
                                        Utils.getColumnString(cursor, PGNColumns.BLACK),
                                        id));
                        checkBox.setOnCheckedChangeListener(
                                (button, checked) -> {
                                    if (checked) {
                                        checkedGameIds.add(id);
                                    } else {
                                        checkedGameIds.remove(id);
                                    }
                                    updateSelectionControls();
                                });
                        ViewCompat.replaceAccessibilityAction(
                                row,
                                AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                                getString(R.string.gameslist_selection_actions),
                                (view, arguments) -> {
                                    showGameActions(id);
                                    return true;
                                });
                        row.setLongClickable(false);
                        ViewCompat.removeAccessibilityAction(
                                row,
                                AccessibilityNodeInfoCompat.AccessibilityActionCompat
                                        .ACTION_LONG_CLICK
                                        .getId());
                        return row;
                    }
                };

        adapterGames.setViewBinder(
                (view, cursor, columnIndex) -> {
                    int nDateIndex = cursor.getColumnIndex(PGNColumns.DATE);
                    if (nDateIndex == columnIndex) {
                        ((TextView) view)
                                .setText(
                                        PgnDate.format(
                                                Utils.getColumnDate(cursor, PGNColumns.DATE)));
                        return true;
                    }
                    int nResultIndex = cursor.getColumnIndex(PGNColumns.RESULT);
                    if (nResultIndex == columnIndex) {
                        String result = Utils.getColumnString(cursor, PGNColumns.RESULT);
                        bindGameResult((TextView) view, result);
                        return true;
                    }

                    return false;
                });

        listView = findViewById(R.id.ListView);
        listView.setAdapter(adapterGames);
        listView.setOnItemClickListener((parent, view, position, id) -> showGameActions(id));
        listView.setLongClickable(false);

        scrollView = findViewById(R.id.ScrollView);
        bulkEditModel
                .state()
                .observe(
                        this,
                        state -> {
                            if (state == BulkGameEditModel.State.SUCCEEDED) {
                                if (bulkDialog != null) {
                                    bulkDialog.dismiss();
                                }
                                checkedGameIds.clear();
                                bulkEditModel.acknowledgeResult();
                                doFilterSort();
                            } else if (state == BulkGameEditModel.State.FAILED) {
                                doToast(getString(R.string.gameslist_bulk_failed));
                                bulkEditModel.acknowledgeResult();
                            }
                            if (bulkDialog != null && bulkDialog.isShowing()) {
                                boolean enabled = !bulkEditModel.isRunning();
                                bulkDialog.setCancelable(enabled);
                                for (int which :
                                        new int[] {
                                            AlertDialog.BUTTON_POSITIVE,
                                            AlertDialog.BUTTON_NEGATIVE,
                                            AlertDialog.BUTTON_NEUTRAL
                                        }) {
                                    bulkDialog.getButton(which).setEnabled(enabled);
                                }
                            }
                            adapterGames.notifyDataSetChanged();
                            updateSelectionControls();
                        });

        afterCreate();
        View boardAreaLayout = findViewById(R.id.board_area);
        if (boardAreaLayout == null) {
            boardAreaLayout = findViewById(R.id.includeboard);
        }
        // The ScrollView's height is defined by its board-to-menu constraints. Passing it as the
        // controls view would also assign a fixed runtime height that does not reserve LayoutMenu,
        // over-constraining it and shifting its top edge over the board in portrait mode.
        initBoardLayoutSizing(findViewById(R.id.root_layout), boardAreaLayout, null, null, null);
    }

    @Override
    public void afterCreate() {
        Log.d(TAG, " afterCreate");

        chessBoardView = findViewById(R.id.includeboard);
        chessBoardView.setFocusable(false);

        for (int i = 0; i < 64; i++) {
            ChessSquareView csv = new ChessSquareView(this, i);
            chessBoardView.addView(csv);
        }

        gameApi.addListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();

        SharedPreferences prefs = getPrefs();
        currentGameId = prefs.getLong("gameslist_current_game_id", 0);

        int view = prefs.getInt("gameslist_current_view", VIEW_BOARD);
        Log.d(TAG, "View " + view);
        switch (view) {
            case VIEW_PGN:
                buttonToggleGroup.check(R.id.ButtonTogglePgn);
                showPgnView();
                break;
            case VIEW_LIST:
                buttonToggleGroup.check(R.id.ButtonToggleList);
                showListView();
                break;
            default:
                buttonToggleGroup.check(R.id.ButtonToggleBoard);
                showBoardView();
                break;
        }

        doFilterSort();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putSerializable(GameSelection.EXTRA, selection);
        state.putLongArray("checkedGameIds", checkedIds());
        state.putString("checkedFilterKey", appliedFilterKey);
    }

    @Override
    protected void onPause() {
        super.onPause();

        SharedPreferences.Editor editor = this.getPrefs().edit();

        editor.putLong("gameslist_current_game_id", currentGameId);

        int currentView = VIEW_BOARD;
        int buttonToggleId = buttonToggleGroup.getCheckedButtonId();
        if (buttonToggleId == R.id.ButtonTogglePgn) {
            currentView = VIEW_PGN;
        } else if (buttonToggleId == R.id.ButtonToggleList) {
            currentView = VIEW_LIST;
        }
        editor.putInt("gameslist_current_view", currentView);

        editor.commit();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (gameActionsDialog != null) {
            gameActionsDialog.dismiss();
        }
        if (bulkDialog != null) {
            bulkDialog.dismiss();
        }
        ++queryGeneration;
        queryExecutor.shutdownNow();
        adapterGames.swapCursor(null);
        if (cursor != null && !cursor.isClosed()) {
            cursor.close();
        }
    }

    @Override
    protected void saveGameFromDialog(SaveGameDialog.SaveGameResult result) {
        super.saveGameFromDialog(result);
        doFilterSort();
    }

    private void onQueryUpdated() {
        queryPending = false;
        int count = cursor == null ? 0 : cursor.getCount();
        Set<Long> matching = matchingIds();
        checkedGameIds.retainAll(matching);
        adapterGames.swapCursor(cursor);
        updateSelectionControls();
        if (count == 0) {
            seekBarGames.setVisibility(View.INVISIBLE);
            clearPreview();
            return;
        }

        int position = Math.max(0, findPositionById(cursor, currentGameId));
        updatingSelection = true;
        seekBarGames.setMax(count - 1);
        seekBarGames.setProgress(position);
        updatingSelection = false;
        seekBarGames.setVisibility(View.VISIBLE);
        loadGame();
    }

    private void bindGameResult(TextView view, String result) {
        boolean white = view.getId() == R.id.text_result_white;
        String symbol = "";
        if ("1/2-1/2".equals(result)) {
            symbol = ChessPieceLabelView.DRAW;
        } else if ((white && "1-0".equals(result)) || (!white && "0-1".equals(result))) {
            symbol = ChessPieceLabelView.MATE_WINNER;
        }
        view.setText(symbol);
        String description = null;
        if (white) {
            if ("1-0".equals(result)) {
                description = getString(R.string.gameslist_result_white_wins);
            } else if ("0-1".equals(result)) {
                description = getString(R.string.gameslist_result_black_wins);
            } else if ("1/2-1/2".equals(result)) {
                description = getString(R.string.gameslist_result_draw);
            } else if ("*".equals(result)) {
                description = getString(R.string.gameslist_result_unfinished);
            }
        }
        view.setContentDescription(description);
    }

    private void bindGameRowLabels(View row) {
        bindGameRowLabel(row, R.id.text_name1, R.string.gameslist_white_description);
        bindGameRowLabel(row, R.id.text_name2, R.string.gameslist_black_description);
        bindGameRowLabel(row, R.id.text_date, R.string.gameslist_date_description);
        bindGameRowLabel(row, R.id.text_event, R.string.gameslist_event_description);
    }

    private void bindGameRowLabel(View row, int viewId, int descriptionId) {
        TextView view = row.findViewById(viewId);
        CharSequence text = view.getText();
        view.setContentDescription(text.length() == 0 ? null : getString(descriptionId, text));
    }

    private void loadGame() {
        int position = seekBarGames.getProgress();
        if (cursor == null || cursor.isClosed() || !cursor.moveToPosition(position)) {
            clearPreview();
            return;
        }
        int count = cursor.getCount();

        String totalText = getString(R.string.gameslist_game_of_total, position + 1, count);
        textViewTotal.setText(totalText);
        ViewCompat.setStateDescription(seekBarGames, totalText);

        GameRecord record = GameStore.fromCursor(cursor);
        pgnTagsView.setPgn(record.pgn, "White", "Black", "Date", "Event", "Result");
        currentGameId = record.id;
        previewedGameId = record.id;
        boolean loaded = gameApi.loadGame(record);
        if (!loaded) {
            // Never leave the previous game's board under this record's header.
            gameApi.initFEN(EMPTY_BOARD_FEN, true);
            doToast(getString(R.string.gameslist_load_failed));
        }
        previewLoaded = loaded;
        buttonOpen.setEnabled(loaded);
        buttonAnalyze.setEnabled(loaded);
        buttonEdit.setEnabled(loaded);
        buttonDelete.setEnabled(true);

        textViewEvent.setText(record.event);
        textViewPlayerWhite.setText(record.white);
        textViewPlayerBlack.setText(record.black);
        textViewDate.setText(PgnDate.format(record.date));
        bindGameResult(textViewResultWhite, record.result);
        bindGameResult(textViewResultBlack, record.result);
        bindGameRowLabels(findViewById(R.id.CurrentGameRow));

        if (loaded) {
            gameApi.pgnTags.put("Result", record.result);
        }

        textViewWhitePieces.setText(getPiecesDescription(BoardConstants.WHITE));
        textViewBlackPieces.setText(getPiecesDescription(BoardConstants.BLACK));

        // pgn view

        ArrayList<PGNEntry> pgnEntries = gameApi.getPGNEntries();

        mapMoves.clear();
        for (int i = 0; i < pgnEntries.size(); i++) {
            String sMove = pgnEntries.get(i).sMove;
            if (pgnEntries.get(i).duckMove != -1) {
                sMove += "@" + Pos.toString(pgnEntries.get(i).duckMove);
            }
            String nr = i % 2 == 0 ? ((i / 2 + 1) + ". ") : " ";
            String annotation = pgnEntries.get(i).sAnnotation;
            int turn = (gameApi.getNumBoard() - 1 == i ? R.drawable.turnblack : 0);

            mapMoves.add(new MoveItem(nr, sMove, pgnEntries.get(i).move, annotation, turn));
        }

        adapterMoves.notifyDataSetChanged();
        scrollViewPgn.scrollTo(0, 0);
        updateSelectionControls();
    }

    private void clearPreview() {
        previewedGameId = null;
        previewLoaded = false;
        pgnTagsView.removeAllViews();
        scrollViewPgn.scrollTo(0, 0);
        gameApi.initFEN(EMPTY_BOARD_FEN, true);
        textViewTotal.setText(getString(R.string.gameslist_game_of_total, 0, 0));
        ViewCompat.setStateDescription(seekBarGames, textViewTotal.getText());
        textViewPlayerWhite.setText("");
        textViewPlayerBlack.setText("");
        textViewEvent.setText("");
        textViewDate.setText("");
        bindGameResult(textViewResultWhite, "");
        bindGameResult(textViewResultBlack, "");
        bindGameRowLabels(findViewById(R.id.CurrentGameRow));
        textViewWhitePieces.setText("");
        textViewBlackPieces.setText("");
        mapMoves.clear();
        adapterMoves.notifyDataSetChanged();
        buttonOpen.setEnabled(false);
        buttonAnalyze.setEnabled(false);
        buttonEdit.setEnabled(false);
        buttonDelete.setEnabled(false);
        checkBoxCurrentGame.setChecked(false);
        checkBoxCurrentGame.setEnabled(false);
        checkBoxCurrentGame.setContentDescription(getString(R.string.gameslist_selection_actions));
    }

    private boolean selectGame(long id) {
        if (queryPending || bulkEditModel.isRunning() || cursor == null || cursor.isClosed()) {
            return false;
        }
        int position = findPositionById(cursor, id);
        if (position < 0) {
            return false;
        }
        updatingSelection = true;
        seekBarGames.setProgress(position);
        updatingSelection = false;
        loadGame();
        return true;
    }

    private void showGameActions(long id) {
        if (!selectGame(id)) {
            return;
        }
        if (gameActionsDialog != null) {
            gameActionsDialog.dismiss();
        }
        View buttons = getLayoutInflater().inflate(R.layout.game_actions_dialog, null);
        AlertDialog dialog = new ChessAlertDialogBuilder(this).setView(buttons).create();
        for (int buttonId :
                new int[] {
                    R.id.ButtonOpen, R.id.ButtonAnalyze, R.id.ButtonEdit, R.id.ButtonDelete
                }) {
            View button = buttons.findViewById(buttonId);
            button.setEnabled(previewLoaded || buttonId == R.id.ButtonDelete);
            button.setOnClickListener(
                    view -> {
                        dialog.dismiss();
                        if (!selectGame(id)) {
                            return;
                        }
                        if (buttonId == R.id.ButtonDelete) {
                            deleteGame();
                        } else if (previewLoaded) {
                            if (buttonId == R.id.ButtonOpen) {
                                openGame();
                            } else if (buttonId == R.id.ButtonAnalyze) {
                                analyzeGame();
                            } else if (buttonId == R.id.ButtonEdit) {
                                editGame();
                            }
                        }
                    });
        }
        gameActionsDialog = dialog;
        dialog.show();
    }

    private void openGame() {
        Long id = previewedGameId;
        if (id == null || bulkEditModel.isRunning()) {
            return;
        }

        Log.d(TAG, "openGame " + id);
        SharedPreferences.Editor editor = getPrefs().edit();
        if (id != getPrefs().getLong("game_id", 0)) {
            ClockPrefs.clear(editor);
        }
        editor.putLong("game_id", id);
        editor.putBoolean("opponent", false);
        editor.commit();

        Intent i = new Intent();
        i.setClass(this, PlayActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);

        startActivity(i);
    }

    private void analyzeGame() {
        Long id = previewedGameId;
        if (id == null || bulkEditModel.isRunning()) {
            return;
        }

        Log.d(TAG, "openGame " + id);
        Intent i = new Intent();
        i.setClass(this, AnalyzeActivity.class);
        i.putExtra(AnalyzeActivity.EXTRA_GAME_ID, id);
        i.putExtra(AnalyzeActivity.EXTRA_SESSION_ID, java.util.UUID.randomUUID().toString());
        i.setFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);

        startActivity(i);
    }

    private void deleteGame() {
        Long id = previewedGameId;
        if (id == null || id < 0 || bulkEditModel.isRunning()) {
            return;
        }

        openConfirmDialog(
                getString(R.string.title_delete_game),
                getString(R.string.button_ok),
                getString(R.string.button_cancel),
                () -> {
                    new GameStore(getContentResolver()).delete(id);
                    doFilterSort();
                },
                null);
    }

    private void editGame() {
        Long id = previewedGameId;
        if (id == null || bulkEditModel.isRunning()) {
            return;
        }
        // the game is loaded via the GameApi
        SaveGameDialog saveDialog = new SaveGameDialog(this, gameApi, id, this::saveGameFromDialog);
        saveDialog.show();
    }

    private void doFilterSort() {
        if (gameActionsDialog != null) {
            gameActionsDialog.dismiss();
        }
        GameFilter filter = selection.filter();
        String filterKey =
                filter.selection() + "|" + java.util.Arrays.toString(filter.selectionArgs());
        if (appliedFilterKey != null && !appliedFilterKey.equals(filterKey)) {
            checkedGameIds.clear();
        }
        appliedFilterKey = filterKey;
        queryPending = true;
        adapterGames.notifyDataSetChanged();
        updateSelectionControls();

        Log.i(TAG, "runQuery " + filter.selection() + " BY " + filter.orderBy());

        buttonFilters.setChecked(!filter.isEmpty());

        final int generation = ++queryGeneration;
        final GameStore store = new GameStore(getContentResolver());
        queryExecutor.execute(
                () -> {
                    Cursor newCursor = store.query(filter);
                    mainHandler.post(
                            () -> {
                                if (generation != queryGeneration) {
                                    if (newCursor != null && !newCursor.isClosed()) {
                                        newCursor.close();
                                    }
                                    return;
                                }
                                if (cursor != null && !cursor.isClosed()) {
                                    cursor.close();
                                }
                                cursor = newCursor;
                                onQueryUpdated();
                            });
                });
    }

    /**
     * @return the position of the Game with this id, or -1 when the cursor does not have it
     */
    private int findPositionById(Cursor c, long id) {
        if (!c.moveToFirst()) {
            return -1;
        }
        do {
            if (Utils.getColumnLong(c, PGNColumns._ID) == id) {
                return c.getPosition();
            }
        } while (c.moveToNext());
        return -1;
    }

    private long[] checkedIds() {
        long[] ids = new long[checkedGameIds.size()];
        int i = 0;
        for (long id : checkedGameIds) {
            ids[i++] = id;
        }
        return ids;
    }

    private Set<Long> matchingIds() {
        Set<Long> ids = new LinkedHashSet<>();
        if (cursor != null && !cursor.isClosed()) {
            int position = cursor.getPosition();
            cursor.moveToPosition(-1);
            while (cursor.moveToNext()) {
                ids.add(Utils.getColumnLong(cursor, PGNColumns._ID));
            }
            cursor.moveToPosition(position);
        }
        return ids;
    }

    private void updateSelectionControls() {
        boolean busy = bulkEditModel.isRunning() || queryPending;
        boolean hasGame =
                cursor != null && !cursor.isClosed() && cursor.getCount() > 0 && currentGameId > 0;
        checkBoxCurrentGame.setEnabled(!busy && hasGame);
        checkBoxCurrentGame.setChecked(hasGame && checkedGameIds.contains(currentGameId));
        checkBoxCurrentGame.setContentDescription(
                hasGame
                        ? getString(
                                R.string.gameslist_check_game,
                                textViewPlayerWhite.getText(),
                                textViewPlayerBlack.getText(),
                                currentGameId)
                        : getString(R.string.gameslist_selection_actions));
        buttonBulkGames.setContentDescription(
                getString(R.string.button_menu_description)
                        + ". "
                        + selectedTitle(checkedGameIds.size()));
        buttonBulkGames.setEnabled(!busy);
        buttonFilters.setEnabled(!busy);
        buttonDelete.setEnabled(!busy && cursor != null && cursor.getCount() > 0);
        buttonEdit.setEnabled(!busy && previewLoaded);
        buttonOpen.setEnabled(!busy && previewLoaded);
        buttonAnalyze.setEnabled(!busy && previewLoaded);
    }

    private void selectAllGames() {
        if (queryPending || bulkEditModel.isRunning()) {
            return;
        }
        checkedGameIds.addAll(matchingIds());
        adapterGames.notifyDataSetChanged();
        updateSelectionControls();
    }

    private void showSelectionMenu() {
        if (queryPending || bulkEditModel.isRunning()) {
            return;
        }
        boolean hasSelection = !checkedGameIds.isEmpty();
        boolean hasGames = cursor != null && cursor.getCount() > 0;
        PopupMenu menu = new PopupMenu(this, buttonBulkGames);
        menu.getMenu()
                .add(R.string.gameslist_multi_edit)
                .setEnabled(hasSelection)
                .setOnMenuItemClickListener(
                        item -> {
                            editSelectedTopic();
                            return true;
                        });
        menu.getMenu()
                .add(R.string.gameslist_invert_checked)
                .setEnabled(hasGames)
                .setOnMenuItemClickListener(
                        item -> {
                            Set<Long> inverted = matchingIds();
                            inverted.removeAll(checkedGameIds);
                            checkedGameIds.clear();
                            checkedGameIds.addAll(inverted);
                            adapterGames.notifyDataSetChanged();
                            updateSelectionControls();
                            return true;
                        });
        menu.getMenu()
                .add(R.string.gameslist_select_all)
                .setEnabled(hasGames && checkedGameIds.size() < cursor.getCount())
                .setOnMenuItemClickListener(
                        item -> {
                            selectAllGames();
                            return true;
                        });
        menu.getMenu()
                .add(R.string.gameslist_clear_selection)
                .setEnabled(hasSelection)
                .setOnMenuItemClickListener(
                        item -> {
                            checkedGameIds.clear();
                            adapterGames.notifyDataSetChanged();
                            updateSelectionControls();
                            return true;
                        });
        menu.getMenu()
                .add(R.string.pgntool_import_explanation)
                .setOnMenuItemClickListener(
                        item -> {
                            pickImportFile.launch(new String[] {"*/*"});
                            return true;
                        });
        menu.getMenu()
                .add(R.string.pgntool_export_explanation)
                .setOnMenuItemClickListener(
                        item -> {
                            ExportActivity.exportDatabase(this, selection.withoutFilters());
                            return true;
                        });
        menu.getMenu()
                .add(R.string.gameslist_export_selected)
                .setEnabled(hasSelection)
                .setOnMenuItemClickListener(
                        item -> {
                            long[] ids =
                                    matchingIds().stream()
                                            .filter(checkedGameIds::contains)
                                            .mapToLong(Long::longValue)
                                            .toArray();
                            ExportActivity.exportSelectedGames(this, ids);
                            return true;
                        });
        menu.getMenu()
                .add(R.string.gameslist_delete_selected)
                .setEnabled(hasSelection)
                .setOnMenuItemClickListener(
                        item -> {
                            confirmBulkDelete();
                            return true;
                        });
        menu.getMenu()
                .add(R.string.menu_delete_game_database)
                .setOnMenuItemClickListener(
                        item -> {
                            confirmDeleteDatabase();
                            return true;
                        });
        menu.show();
    }

    private void confirmDeleteDatabase() {
        GameStore store = new GameStore(getContentResolver());
        openConfirmDialog(
                getString(R.string.pgntool_confirm_delete_games)
                        + "\n\n"
                        + getString(R.string.pgntool_delete_item_count, store.count()),
                getString(R.string.choice_delete),
                getString(R.string.button_cancel),
                () -> {
                    try {
                        store.deleteAll();
                        checkedGameIds.clear();
                        currentGameId = 0;
                        getPrefs()
                                .edit()
                                .putLong("game_id", 0)
                                .putLong("gameslist_current_game_id", 0)
                                .apply();
                        doFilterSort();
                        doToast(getString(R.string.pgntool_games_deleted));
                    } catch (Exception failure) {
                        Log.e(TAG, "Could not delete Game Database", failure);
                        doToast(getString(R.string.gameslist_delete_failed));
                    }
                },
                null);
    }

    private String selectedTitle(int count) {
        return getResources().getQuantityString(R.plurals.gameslist_selected_count, count, count);
    }

    private void confirmBulkDelete() {
        long[] ids = checkedIds();
        if (ids.length == 0 || bulkEditModel.isRunning() || queryPending) {
            return;
        }
        bulkDialog =
                new ChessAlertDialogBuilder(this)
                        .setTitle(R.string.gameslist_delete_selected)
                        .setMessage(
                                getResources()
                                        .getQuantityString(
                                                R.plurals.gameslist_delete_count,
                                                ids.length,
                                                ids.length))
                        .setPositiveButton(R.string.choice_delete, null)
                        .setNegativeButton(R.string.button_cancel, null)
                        .create();
        bulkDialog.setOnShowListener(
                dialog ->
                        bulkDialog
                                .getButton(AlertDialog.BUTTON_POSITIVE)
                                .setOnClickListener(v -> bulkEditModel.delete(ids)));
        bulkDialog.show();
    }

    private void editSelectedTopic() {
        long[] ids = checkedIds();
        if (ids.length == 0 || bulkEditModel.isRunning() || queryPending) {
            return;
        }
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.gameslist_topic_hint);
        input.setContentDescription(getString(R.string.gameslist_edit_topic));
        bulkDialog =
                new ChessAlertDialogBuilder(this)
                        .setTitle(selectedTitle(ids.length))
                        .setMessage(R.string.gameslist_topic_explanation)
                        .setView(input)
                        .setPositiveButton(R.string.gameslist_clear_topic, null)
                        .setNegativeButton(R.string.button_cancel, null)
                        .create();
        input.addTextChangedListener(
                new TextWatcher() {
                    @Override
                    public void beforeTextChanged(
                            CharSequence s, int start, int count, int after) {}

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) {
                        bulkDialog
                                .getButton(AlertDialog.BUTTON_POSITIVE)
                                .setText(
                                        Pgn.optionalTagValue(s.toString()) == null
                                                ? R.string.gameslist_clear_topic
                                                : R.string.gameslist_set_topic);
                    }

                    @Override
                    public void afterTextChanged(Editable text) {}
                });
        bulkDialog.setOnShowListener(
                dialog ->
                        bulkDialog
                                .getButton(AlertDialog.BUTTON_POSITIVE)
                                .setOnClickListener(
                                        v ->
                                                bulkEditModel.setTopic(
                                                        ids,
                                                        Pgn.optionalTagValue(
                                                                input.getText().toString()))));
        bulkDialog.show();
    }

    private void showBoardView() {
        chessBoardView.setVisibility(View.VISIBLE);
        scrollViewPgn.setVisibility(View.INVISIBLE);
        listView.setVisibility(View.GONE);
        scrollView.setVisibility(View.VISIBLE);
        updateSelectionControls();
    }

    private void showPgnView() {
        chessBoardView.setVisibility(View.INVISIBLE);
        scrollViewPgn.setVisibility(View.VISIBLE);
        listView.setVisibility(View.GONE);
        scrollView.setVisibility(View.VISIBLE);
        updateSelectionControls();
    }

    private void showListView() {
        chessBoardView.setVisibility(View.INVISIBLE);
        scrollViewPgn.setVisibility(View.INVISIBLE);
        listView.setVisibility(View.VISIBLE);
        scrollView.setVisibility(View.GONE);
        updateSelectionControls();
    }
}
