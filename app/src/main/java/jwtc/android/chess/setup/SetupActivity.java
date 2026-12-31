package jwtc.android.chess.setup;

import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.DragEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.CheckBox;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import java.util.Random;
import jwtc.android.chess.R;
import jwtc.android.chess.activities.ChessBoardActivity;
import jwtc.android.chess.analyze.AnalyzeActivity;
import jwtc.android.chess.constants.Piece;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.MagnifyingDragShadowBuilder;
import jwtc.android.chess.play.ClockPrefs;
import jwtc.android.chess.views.ChessBoardView;
import jwtc.android.chess.views.ChessPieceView;
import jwtc.android.chess.views.ChessPiecesStackView;
import jwtc.android.chess.views.ChessSquareView;
import jwtc.android.chess.views.FixedDropdownView;
import jwtc.chess.Pos;
import jwtc.chess.Valuation;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;

public class SetupActivity extends ChessBoardActivity {
    private static final String TAG = "SetupActivity";

    private ChessPiecesStackView blackPieces;
    private ChessPiecesStackView whitePieces;
    private ChessPiecesStackView duckStack;

    private FixedDropdownView spinnerEPFile;
    private MaterialButtonToggleGroup toggleTurnGroup;

    private CheckBox checkWhiteCastleShort;
    private CheckBox checkWhiteCastleLong;
    private CheckBox checkBlackCastleShort;
    private CheckBox checkBlackCastleLong;

    protected boolean saved = false;
    protected int selectedPiece = -1;
    protected int selectedColor = -1;
    protected int dpadPosWhitePieces = -1;
    protected int dpadPosBlackPieces = -1;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.setup);

        ActivityHelper.fixPaddings(this, findViewById(R.id.LayoutMain));

        gameApi = new SetupApi();

        blackPieces = findViewById(R.id.blackPieces);
        whitePieces = findViewById(R.id.whitePieces);
        duckStack = findViewById(R.id.duckStack);
        toggleTurnGroup = findViewById(R.id.RadioGroupSetup);
        checkWhiteCastleShort = findViewById(R.id.CheckBoxSetupWhiteCastleShort);
        checkWhiteCastleLong = findViewById(R.id.CheckBoxSetupWhiteCastleLong);
        checkBlackCastleShort = findViewById(R.id.CheckBoxSetupBlackCastleShort);
        checkBlackCastleLong = findViewById(R.id.CheckBoxSetupBlackCastleLong);
        describeCastling(
                checkWhiteCastleShort, R.string.piece_white, R.string.tts_move_castle_short);
        describeCastling(checkWhiteCastleLong, R.string.piece_white, R.string.tts_move_castle_long);
        describeCastling(
                checkBlackCastleShort, R.string.piece_black, R.string.tts_move_castle_short);
        describeCastling(checkBlackCastleLong, R.string.piece_black, R.string.tts_move_castle_long);

        spinnerEPFile = findViewById(R.id.SpinnerOptionsEnPassant);
        spinnerEPFile.setItems(getResources().getStringArray(R.array.field_files));

        textViewWhitePieces = findViewById(R.id.TextViewWhitePieces);
        textViewBlackPieces = findViewById(R.id.TextViewBlackPieces);

        MaterialButton buttonOk = findViewById(R.id.ButtonSetupOptionsOk);
        buttonOk.setOnClickListener(v -> onSave());

        findViewById(R.id.ButtonSetupOptionsAnalyse)
                .setOnClickListener(
                        v ->
                                preparePosition(
                                        () -> {
                                            Intent intent = new Intent(this, AnalyzeActivity.class);
                                            intent.putExtra(
                                                    AnalyzeActivity.EXTRA_FEN, gameApi.getFEN());
                                            startActivity(intent);
                                        }));

        MaterialButton buttonCancel = findViewById(R.id.ButtonSetupOptionsCancel);
        buttonCancel.setOnClickListener(
                v -> {
                    saved = true;
                    finish();
                });

        MaterialButton buttonReset = findViewById(R.id.ButtonSetupOptionsReset);
        buttonReset.setOnClickListener(v -> initBoard());

        MaterialButton buttonClear = findViewById(R.id.ButtonSetupOptionsClear);
        buttonClear.setOnClickListener(v -> resetBoard());

        MaterialButton buttonRandom = findViewById(R.id.ButtonSetupOptionsRandom);
        buttonRandom.setOnClickListener(v -> randomBoard());

        afterCreate();
        android.view.View boardAreaLayout = findViewById(R.id.board_area);
        if (boardAreaLayout == null) {
            boardAreaLayout = findViewById(R.id.includeboard);
        }
        initBoardLayoutSizing(
                findViewById(R.id.LayoutMain),
                boardAreaLayout,
                findViewById(R.id.play_controls),
                null,
                null);
        buildPieces();
    }

    /** Screen readers hear the color and the side; the text only shows the notation. */
    private void describeCastling(CheckBox checkBox, int color, int side) {
        checkBox.setContentDescription(getString(color) + ", " + getString(side));
    }

    @Override
    protected void onResume() {
        SharedPreferences prefs = getPrefs();

        String sFEN = prefs.getString("setupFEN", null);
        if (sFEN == null) {
            sFEN = prefs.getString("FEN", null);
        }
        if (sFEN == null) {
            resetBoard();
        } else {
            gameApi.loadFENWithoutHistory(sFEN);
            showPositionOptions();
        }

        selectedPosition = -1;
        selectedColor = -1;
        selectedPiece = -1;
        saved = false;

        rebuildAndDispatch();

        super.onResume();
    }

    /** Sets the turn, castling and en passant controls to those of the position on the board. */
    private void showPositionOptions() {
        toggleTurnGroup.check(
                gameApi.getTurn() == BoardConstants.WHITE
                        ? R.id.RadioSetupTurnWhite
                        : R.id.RadioSetupTurnBlack);
        checkWhiteCastleLong.setChecked(gameApi.getWhiteCanCastleLong() != 0);
        checkWhiteCastleShort.setChecked(gameApi.getWhiteCanCastleShort() != 0);
        checkBlackCastleLong.setChecked(gameApi.getBlackCanCastleLong() != 0);
        checkBlackCastleShort.setChecked(gameApi.getBlackCanCastleShort() != 0);
        setEpPosition(gameApi.getEnpassantPosition());
    }

    @Override
    protected void onPause() {
        Log.d(TAG, "onPause");
        super.onPause();

        SharedPreferences.Editor editor = this.getPrefs().edit();
        editor.putString("setupFEN", saved ? null : gameApi.getFEN());
        editor.commit();
    }

    protected void onSave() {
        preparePosition(
                () -> {
                    commitFEN();
                    finish();
                });
    }

    private void preparePosition(Runnable onReady) {

        final int turn = toggleTurnGroup.getCheckedButtonId() == R.id.RadioSetupTurnWhite ? 1 : 0;

        gameApi.setTurn(turn);

        int iEP = getEpSquare(turn);
        if (iEP >= 0) {
            int pawnSquare = turn == BoardConstants.WHITE ? iEP + 8 : iEP - 8;
            if (gameApi.hasAnyPieceOnPosition(iEP)
                    || gameApi.pieceAt(turn ^ 1, pawnSquare) != BoardConstants.PAWN) {
                iEP = -1;
                setEpPosition(iEP);
            }
        }

        gameApi.setCastlingsEPAnd50(
                checkWhiteCastleLong.isChecked() ? 1 : 0,
                checkWhiteCastleShort.isChecked() ? 1 : 0,
                checkBlackCastleLong.isChecked() ? 1 : 0,
                checkBlackCastleShort.isChecked() ? 1 : 0,
                iEP,
                0);
        gameApi.commitBoard();

        if (gameApi.isLegalPosition() == 0) {
            openConfirmDialog(
                    getString(R.string.setup_use_illegal_position),
                    getString(R.string.alert_yes),
                    getString(R.string.alert_no),
                    onReady,
                    null);
        } else {
            onReady.run();
        }
    }

    @Override
    public boolean requestMove(int from, int to) {
        return false;
    }

    @Override
    public void onMoveApplied(int move) {
        super.onMoveApplied(move);
    }

    @Override
    public void OnState() {
        super.OnState();

        textViewWhitePieces.setText(getPiecesDescription(BoardConstants.WHITE));
        textViewBlackPieces.setText(getPiecesDescription(BoardConstants.BLACK));
    }

    @Override
    public void afterCreate() {
        Log.d(TAG, " afterCreate");

        chessBoardView = findViewById(R.id.includeboard);

        initDirectionalPad();

        chessBoardView.setNextFocusRightId(R.id.blackPieces);

        whitePieces.setFocusable(true);
        whitePieces.setNextFocusLeftId(R.id.ChessBoardLayout);
        whitePieces.setOnFocusChangeListener(
                new View.OnFocusChangeListener() {
                    @Override
                    public void onFocusChange(View v, boolean hasFocus) {
                        dpadPieceFocus(hasFocus, BoardConstants.WHITE);
                    }
                });

        whitePieces.setOnKeyListener(
                new View.OnKeyListener() {
                    @Override
                    public boolean onKey(View v, int keyCode, KeyEvent event) {
                        if (event.getAction() == KeyEvent.ACTION_DOWN) {
                            return dpadPieceKeyDown(keyCode, BoardConstants.WHITE);
                        }
                        return false;
                    }
                });

        blackPieces.setFocusable(true);
        blackPieces.setNextFocusLeftId(R.id.ChessBoardLayout);
        blackPieces.setOnFocusChangeListener(
                new View.OnFocusChangeListener() {
                    @Override
                    public void onFocusChange(View v, boolean hasFocus) {
                        dpadPieceFocus(hasFocus, BoardConstants.BLACK);
                    }
                });
        blackPieces.setOnKeyListener(
                new View.OnKeyListener() {
                    @Override
                    public boolean onKey(View v, int keyCode, KeyEvent event) {
                        if (event.getAction() == KeyEvent.ACTION_DOWN) {
                            return dpadPieceKeyDown(keyCode, BoardConstants.BLACK);
                        }
                        return false;
                    }
                });

        duckStack.setFocusable(true);
        duckStack.setNextFocusLeftId(R.id.RadioGroupSetup);
        duckStack.setOnFocusChangeListener(
                new View.OnFocusChangeListener() {
                    @Override
                    public void onFocusChange(View v, boolean hasFocus) {
                        updateSelectedSquares();
                    }
                });
        duckStack.setOnKeyListener(
                new View.OnKeyListener() {
                    @Override
                    public boolean onKey(View v, int keyCode, KeyEvent event) {
                        if (event.getAction() == KeyEvent.ACTION_DOWN) {
                            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                                    || keyCode == KeyEvent.KEYCODE_ENTER) {
                                if (selectedPiece == BoardConstants.DUCK) {
                                    selectedColor = -1;
                                    selectedPiece = -1;
                                } else {
                                    selectedColor = BoardConstants.BLACK;
                                    selectedPiece = BoardConstants.DUCK;
                                }
                                updateSelectedSquares();
                                return true;
                            }
                        }
                        return false;
                    }
                });

        myDragListener = new MyDragListener();
        myTouchListener = new MyTouchListener();
        myClickListener = new MyClickListener();

        for (int i = 0; i < 64; i++) {
            ChessSquareView csv = new ChessSquareView(this, i);
            csv.setOnDragListener(myDragListener);
            csv.setOnClickListener(myClickListener);

            String nextDescription = getFieldDescription(i);
            csv.setContentDescription(nextDescription);

            chessBoardView.addView(csv);
        }

        gameApi.addListener(this);
    }

    public void buildPieces() {

        for (int i = 0; i < 5; i++) {
            ChessSquareView squareForBlack = new ChessSquareView(this, i);
            squareForBlack.setOnDragListener(myDragListener);
            squareForBlack.setOnClickListener(myClickListener);

            squareForBlack.setContentDescription(
                    getPieceDescription(
                            i,
                            BoardConstants.BLACK,
                            selectedPiece == i && selectedColor == BoardConstants.BLACK));
            blackPieces.addView(squareForBlack);

            ChessSquareView squareForWhite = new ChessSquareView(this, i);
            squareForWhite.setOnDragListener(myDragListener);
            squareForWhite.setOnClickListener(myClickListener);
            squareForWhite.setContentDescription(
                    getPieceDescription(
                            i,
                            BoardConstants.WHITE,
                            selectedPiece == i && selectedColor == BoardConstants.WHITE));
            whitePieces.addView(squareForWhite);

            ChessPieceView blackPieceView = new ChessPieceView(this, BoardConstants.BLACK, i, i);
            blackPieceView.setOnTouchListener(myTouchListener);
            blackPieces.addView(blackPieceView);

            ChessPieceView whitePieceView = new ChessPieceView(this, BoardConstants.WHITE, i, i);
            whitePieceView.setOnTouchListener(myTouchListener);
            whitePieces.addView(whitePieceView);
        }

        ChessSquareView squareForDuck = new ChessSquareView(this, 0);
        squareForDuck.setOnDragListener(myDragListener);
        squareForDuck.setOnClickListener(myClickListener);
        squareForDuck.setContentDescription(
                getPieceDescription(
                        BoardConstants.DUCK,
                        BoardConstants.WHITE,
                        selectedPiece == BoardConstants.DUCK
                                && selectedColor == BoardConstants.BLACK));
        duckStack.addView(squareForDuck);

        ChessPieceView duckView =
                new ChessPieceView(this, BoardConstants.WHITE, BoardConstants.DUCK, 0);
        duckView.setOnTouchListener(myTouchListener);
        duckStack.addView(duckView);
    }

    public void resetBoard() {
        gameApi.reset();

        gameApi.putPiece(BoardConstants.e1, BoardConstants.KING, BoardConstants.WHITE);
        gameApi.putPiece(BoardConstants.e8, BoardConstants.KING, BoardConstants.BLACK);
        showPositionOptions();
        rebuildAndDispatch();
    }

    public void randomBoard() {
        final int turn = toggleTurnGroup.getCheckedButtonId() == R.id.RadioSetupTurnWhite ? 1 : 0;
        Random rng = new Random();
        final int maxAttempts = 200;
        boolean legal = false;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            int[] pieceSums = generateRandomBoardOnce(rng, turn);
            boolean balanced =
                    isPieceValueBalanced(
                            pieceSums[BoardConstants.WHITE], pieceSums[BoardConstants.BLACK]);
            boolean bishopsBalanced = isBishopsBalanced();
            if (balanced
                    && bishopsBalanced
                    && gameApi.isLegalPosition() != 0
                    && !gameApi.isPositionEnded()) {
                legal = true;
                Log.d(
                        TAG,
                        "randomBoard in "
                                + attempt
                                + " attempts, w: "
                                + pieceSums[BoardConstants.WHITE]
                                + " b: "
                                + pieceSums[BoardConstants.BLACK]);
                break;
            }
        }
        if (!legal) {
            gameApi.reset();
            gameApi.setTurn(turn);
            gameApi.putPiece(BoardConstants.e1, BoardConstants.KING, BoardConstants.WHITE);
            gameApi.putPiece(BoardConstants.e8, BoardConstants.KING, BoardConstants.BLACK);
            gameApi.commitBoard();
        }
        showPositionOptions();
        rebuildAndDispatch();
    }

    private int[] generateRandomBoardOnce(Random rng, int turn) {
        gameApi.reset();

        gameApi.setTurn(turn);
        int[] pieceSums = new int[] {0, 0};

        boolean[] occupied = new boolean[64];

        int whiteKingPos = rng.nextInt(64);
        int blackKingPos;
        do {
            blackKingPos = rng.nextInt(64);
        } while (blackKingPos == whiteKingPos);

        occupied[whiteKingPos] = true;
        occupied[blackKingPos] = true;

        gameApi.putPiece(whiteKingPos, BoardConstants.KING, BoardConstants.WHITE);
        gameApi.putPiece(blackKingPos, BoardConstants.KING, BoardConstants.BLACK);

        int piecesToAdd = 1 + rng.nextInt(20);
        int[] pieceTypes =
                new int[] {
                    BoardConstants.PAWN,
                    BoardConstants.KNIGHT,
                    BoardConstants.BISHOP,
                    BoardConstants.ROOK,
                    BoardConstants.QUEEN
                };
        int[] pieceWeights =
                new int[] {
                    6, // pawn
                    2, // knight
                    2, // bishop
                    2, // rook
                    1 // queen
                };
        int totalWeight = 0;
        for (int weight : pieceWeights) {
            totalWeight += weight;
        }

        for (int i = 0; i < piecesToAdd; i++) {
            int pos;
            do {
                pos = rng.nextInt(64);
            } while (occupied[pos]);

            occupied[pos] = true;
            int weightedRoll = rng.nextInt(totalWeight);
            int cumulativeWeight = 0;
            int piece = BoardConstants.QUEEN;
            for (int j = 0; j < pieceTypes.length; j++) {
                cumulativeWeight += pieceWeights[j];
                if (weightedRoll < cumulativeWeight) {
                    piece = pieceTypes[j];
                    break;
                }
            }
            int color = rng.nextBoolean() ? BoardConstants.WHITE : BoardConstants.BLACK;
            gameApi.putPiece(pos, piece, color);
            pieceSums[color] += Valuation.PIECES[piece];
        }
        gameApi.commitBoard();
        return pieceSums;
    }

    private boolean isPieceValueBalanced(int whiteSum, int blackSum) {
        int diff = Math.abs(whiteSum - blackSum);
        int smaller = Math.min(whiteSum, blackSum);
        return diff <= 2 * smaller;
    }

    private boolean isBishopsBalanced() {
        for (int color = BoardConstants.BLACK; color <= BoardConstants.WHITE; color++) {
            int lightsSquareBishopCount = 0, darkSquareBishopCount = 0;

            for (int pos = 0; pos < 64; pos++) {
                if (gameApi.pieceAt(color, pos) != BoardConstants.BISHOP) {
                    continue;
                }

                if (Pos.getFieldColor(pos) == BoardConstants.WHITE) {
                    lightsSquareBishopCount++;
                } else {
                    darkSquareBishopCount++;
                }
            }

            if (Math.abs(lightsSquareBishopCount - darkSquareBishopCount) > 1) {
                return false;
            }
        }
        return true;
    }

    public void initBoard() {
        gameApi.resetToStandardPositionWithoutHistory();
        showPositionOptions();
        rebuildAndDispatch();
    }

    public void rebuildAndDispatch() {
        rebuildBoard();
        OnState();
    }

    public void addPiece(final int pos, final int piece, final int turn) {
        Log.d(TAG, "addPiece " + pos + " " + piece + " " + turn);
        if (piece == BoardConstants.DUCK) {
            gameApi.setVariant(Variant.STANDARD); // resets duck
            gameApi.setVariant(Variant.DUCK);
            gameApi.placeDuck(pos);
        } else {
            gameApi.putPiece(pos, piece, turn);
        }
    }

    public void removePiece(final int pos) {
        Log.d(TAG, "removePiece " + pos);
        if (gameApi.getDuckPos() == pos) {
            gameApi.setVariant(Variant.STANDARD);
        } else {
            final int whitePiece = gameApi.pieceAt(BoardConstants.WHITE, pos);
            if (whitePiece != BoardConstants.FIELD) {
                Log.d(TAG, "removePiece white " + pos + " " + whitePiece);
                gameApi.removePiece(BoardConstants.WHITE, pos);
            }
            final int blackPiece = gameApi.pieceAt(BoardConstants.BLACK, pos);
            if (blackPiece != BoardConstants.FIELD) {
                Log.d(TAG, "removePiece black " + pos + " " + blackPiece);
                gameApi.removePiece(BoardConstants.BLACK, pos);
            }
        }
    }

    protected void selectPosition(int pos) {
        Log.d(
                TAG,
                "selectPosition!"
                        + pos
                        + " "
                        + isPosOfKing(pos)
                        + " "
                        + selectedColor
                        + " "
                        + selectedPosition);
        if (selectedColor == -1) {
            if (selectedPosition == -1) {
                selectedPosition = pos;
                updateSelectedSquares();
            } else if (selectedPosition == pos) {
                selectedPosition = -1;
                updateSelectedSquares();
            } else {
                movePiece(selectedPosition, pos);
            }
        } else {
            addPieceFromStack(pos);
        }
    }

    protected void movePiece(int from, int to) {
        if (!isPosOfKing(to)) {
            int whitePieceFrom = gameApi.pieceAt(BoardConstants.WHITE, from);
            int blackPieceFrom = gameApi.pieceAt(BoardConstants.BLACK, from);

            removePiece(from);
            removePiece(to);

            if (whitePieceFrom != BoardConstants.FIELD) {
                addPiece(to, whitePieceFrom, BoardConstants.WHITE);
            } else if (blackPieceFrom != BoardConstants.FIELD) {
                addPiece(to, blackPieceFrom, BoardConstants.BLACK);
            }

            selectedPosition = -1;
            rebuildAndDispatch();
        } else {
            Log.d(TAG, "movePiece on king " + from + " " + to);
        }
    }

    protected void addPieceFromStack(int to) {
        if (!isPosOfKing(to) && selectedPiece != -1 && selectedColor != -1) {
            removePiece(to);
            addPiece(to, selectedPiece, selectedColor);
            selectedPosition = -1;

            rebuildAndDispatch();
        } else {
            Log.d(
                    TAG,
                    "can not addPieceFromStack " + to + " " + selectedPiece + " " + selectedColor);
            selectedPiece = -1;
            selectedColor = -1;
            selectedPosition = to;

            updateSelectedSquares();
        }
    }

    @Override
    public void updateSelectedSquares() {
        Log.d(TAG, "updateSelectedSquares");
        super.updateSelectedSquares();

        final int count = whitePieces.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = whitePieces.getChildAt(i);
            ChessSquareView squareView;
            int piece;

            if (child instanceof ChessSquareView) {
                squareView = (ChessSquareView) child;
                piece = squareView.getPos();
                squareView.setSelected(
                        selectedColor == BoardConstants.WHITE && selectedPiece == piece);
                squareView.setFocussed(squareView.getPos() == dpadPosWhitePieces);

                squareView.setContentDescription(
                        getPieceDescription(
                                piece,
                                BoardConstants.WHITE,
                                selectedPiece == piece && selectedColor == BoardConstants.WHITE));
            }

            child = blackPieces.getChildAt(i);

            if (child instanceof ChessSquareView) {
                squareView = (ChessSquareView) child;
                piece = squareView.getPos();
                squareView.setSelected(
                        selectedColor == BoardConstants.BLACK && selectedPiece == piece);
                squareView.setFocussed(squareView.getPos() == dpadPosBlackPieces);

                squareView.setContentDescription(
                        getPieceDescription(
                                piece,
                                BoardConstants.BLACK,
                                selectedPiece == piece && selectedColor == BoardConstants.BLACK));
            }
        }

        ChessSquareView duckSquare = (ChessSquareView) duckStack.getChildAt(0);
        duckSquare.setFocussed(duckStack.hasFocus());
        boolean duckSelected = selectedPiece == BoardConstants.DUCK;
        duckSquare.setSelected(duckSelected);
        duckSquare.setContentDescription(
                getPieceDescription(BoardConstants.DUCK, BoardConstants.WHITE, duckSelected));
    }

    protected void commitFEN() {
        Log.d(TAG, "commitFEN");

        SharedPreferences.Editor editor = this.getPrefs().edit();
        editor.putString("FEN", gameApi.getFEN());
        editor.putString("game_pgn", null);
        editor.putInt("boardNum", 0);
        editor.putLong("game_id", 0);
        ClockPrefs.restart(getPrefs(), editor);
        editor.commit();

        saved = true;
    }

    protected String getPieceDescription(int piece, int color, boolean selected) {
        String sSelected = selected ? getString(R.string.tts_selected) + " " : "";
        if (piece == BoardConstants.DUCK) {
            return sSelected + getString(Piece.toResource(piece));
        }
        return sSelected
                + (getString(
                                color == BoardConstants.WHITE
                                        ? R.string.piece_white
                                        : R.string.piece_black)
                        + " "
                        + getString(Piece.toResource(piece)));
    }

    protected void dpadPieceFocus(boolean hasFocus, int color) {
        if (hasFocus) {
            dpadPosBlackPieces = color == BoardConstants.BLACK ? 0 : -1;
            dpadPosWhitePieces = color == BoardConstants.WHITE ? 0 : -1;
        } else {
            dpadPosBlackPieces = color == BoardConstants.BLACK ? -1 : dpadPosBlackPieces;
            dpadPosWhitePieces = color == BoardConstants.WHITE ? -1 : dpadPosWhitePieces;
        }
        updateSelectedSquares();
    }

    protected boolean dpadPieceKeyDown(int keyCode, int color) {
        Log.d(TAG, "dpadPieceKeyDown " + keyCode + " " + color);
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                selectPieceInStack(
                        color,
                        color == BoardConstants.WHITE ? dpadPosWhitePieces : dpadPosBlackPieces);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (color == BoardConstants.WHITE && dpadPosWhitePieces > 0) {
                    dpadPosWhitePieces--;
                    updateSelectedSquares();
                    return true;
                }
                if (color == BoardConstants.BLACK && dpadPosBlackPieces > 0) {
                    dpadPosBlackPieces--;
                    updateSelectedSquares();
                    return true;
                }
                return false;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (color == BoardConstants.WHITE && dpadPosWhitePieces < BoardConstants.QUEEN) {
                    dpadPosWhitePieces++;
                    updateSelectedSquares();
                    return true;
                }
                if (color == BoardConstants.BLACK && dpadPosBlackPieces < BoardConstants.QUEEN) {
                    dpadPosBlackPieces++;
                    updateSelectedSquares();
                    return true;
                }
                return false;
        }
        return false;
    }

    protected void selectPieceInStackByViews(ChessPieceView pieceView) {
        if (pieceView.getParent() == whitePieces) {
            selectPieceInStack(BoardConstants.WHITE, pieceView.getPiece());
        } else if (pieceView.getParent() == blackPieces) {
            selectPieceInStack(BoardConstants.BLACK, pieceView.getPiece());
        } else if (pieceView.getParent() == duckStack) {
            selectPieceInStack(BoardConstants.BLACK, pieceView.getPiece());
        }
    }

    protected void selectPieceInStack(int color, int piece) {
        Log.d(TAG, "selectPieceInStack " + color + " " + piece);
        if (selectedColor == color && selectedPiece == piece) {
            selectedColor = -1;
            selectedPiece = -1;
            selectedPosition = -1;
            updateSelectedSquares();
        } else {
            if (selectedPosition != -1 && !isPosOfKing(selectedPosition)) {
                removePiece(selectedPosition);
            }
            selectedColor = color;
            selectedPiece = piece;
            selectedPosition = -1;
            rebuildAndDispatch();
        }
    }

    protected boolean isPosOfKing(int toPos) {
        return gameApi.pieceAt(BoardConstants.WHITE, toPos) == BoardConstants.KING
                || gameApi.pieceAt(BoardConstants.BLACK, toPos) == BoardConstants.KING;
    }

    protected int getEpSquare(int turn) {
        int iEP = -1;
        switch (spinnerEPFile.getSelectedItemPosition()) {
            case 1:
                iEP = turn == 1 ? 16 : 40;
                break;
            case 2:
                iEP = turn == 1 ? 17 : 41;
                break;
            case 3:
                iEP = turn == 1 ? 18 : 42;
                break;
            case 4:
                iEP = turn == 1 ? 19 : 43;
                break;
            case 5:
                iEP = turn == 1 ? 20 : 44;
                break;
            case 6:
                iEP = turn == 1 ? 21 : 45;
                break;
            case 7:
                iEP = turn == 1 ? 22 : 46;
                break;
            case 8:
                iEP = turn == 1 ? 23 : 47;
                break;
        }
        return iEP;
    }

    protected void setEpPosition(int ep) {
        Log.d(TAG, "ep " + ep);
        int position = 0;
        switch (ep) {
            case 16:
            case 40:
                position = 1;
                break;
            case 17:
            case 41:
                position = 2;
                break;
            case 18:
            case 42:
                position = 3;
                break;
            case 19:
            case 43:
                position = 4;
                break;
            case 20:
            case 44:
                position = 5;
                break;
            case 21:
            case 45:
                position = 6;
                break;
            case 22:
            case 46:
                position = 7;
                break;
            case 23:
            case 47:
                position = 8;
                break;
        }
        spinnerEPFile.setSelection(position);
    }

    protected class MyDragListener extends ChessBoardActivity.MyDragListener {

        @Override
        public boolean onDrag(View view, DragEvent event) {
            int action = event.getAction();
            if (view instanceof ChessSquareView) {
                final ChessSquareView droppedOnSquare = (ChessSquareView) view;
                final int toPos = droppedOnSquare.getPos();
                boolean onChessBoard = droppedOnSquare.getParent() instanceof ChessBoardView;

                switch (action) {
                    case DragEvent.ACTION_DROP:
                        Log.i(TAG, "onDrag DROP " + toPos);
                        // Dropped, reassign View to ViewGroup
                        View fromView = (View) event.getLocalState();
                        if (fromView != null) {
                            boolean fromPieceStack =
                                    fromView.getParent() instanceof ChessPiecesStackView;
                            if (fromView instanceof ChessPieceView) {
                                final ChessPieceView pieceView = (ChessPieceView) fromView;
                                final int fromPos = pieceView.getPos();

                                if (toPos == fromPos) {
                                    if (onChessBoard) {
                                        selectPosition(toPos);
                                    } else {
                                        selectPieceInStackByViews(pieceView);
                                    }
                                } else if (onChessBoard) {
                                    // drop on board
                                    if (fromPieceStack) {
                                        selectPieceInStackByViews(pieceView);
                                        addPieceFromStack(toPos);
                                    } else {
                                        movePiece(fromPos, toPos);
                                    }
                                } else {
                                    // dropped back
                                    if (pieceView.getParent() instanceof ChessBoardView) {
                                        removePiece(fromPos);
                                        rebuildAndDispatch();
                                    } else {
                                        selectPieceInStackByViews(pieceView);
                                    }
                                }

                                pieceView.setVisibility(View.VISIBLE);
                            }
                        }

                        break;

                    case DragEvent.ACTION_DRAG_ENDED:
                        {
                            final View droppedView = (View) event.getLocalState();
                            if (!event.getResult()
                                    && droppedView instanceof ChessPieceView
                                    && droppedView.getParent() instanceof ChessBoardView) {
                                final int fromPos = ((ChessPieceView) droppedView).getPos();
                                removePiece(fromPos);
                                rebuildAndDispatch();
                            }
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

    protected class MyTouchListener extends ChessBoardActivity.MyTouchListener {
        public boolean onTouch(View view, MotionEvent motionEvent) {
            int action = motionEvent.getAction();
            if (view instanceof ChessPieceView) {
                final int pos = ((ChessPieceView) view).getPos();

                if (action == MotionEvent.ACTION_DOWN) {
                    Log.i(TAG, "onTouch DOWN " + pos);

                    ClipData data = ClipData.newPlainText("", "");
                    View.DragShadowBuilder shadowBuilder = new MagnifyingDragShadowBuilder(view);
                    view.startDragAndDrop(data, shadowBuilder, view, 0);

                    view.setVisibility(View.INVISIBLE);
                    return true;
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    Log.i(TAG, "onTouch UP " + pos);

                    view.setVisibility(View.VISIBLE);
                    view.invalidate();
                    return true;
                }
            }
            return false;
        }
    }

    protected class MyClickListener extends ChessBoardActivity.MyClickListener {

        @Override
        public void onClick(View view) {
            if (view instanceof ChessSquareView) {
                final int toPos = ((ChessSquareView) view).getPos();
                if (view.getParent() instanceof ChessBoardView) {
                    selectPosition(toPos);
                } else {
                    if (view.getParent() == duckStack) {
                        selectPieceInStack(BoardConstants.BLACK, BoardConstants.DUCK);
                    } else {
                        selectPieceInStack(
                                view.getParent() == whitePieces
                                        ? BoardConstants.WHITE
                                        : BoardConstants.BLACK,
                                ((ChessSquareView) view).getPos());
                    }
                }
            }
        }
    }
}
