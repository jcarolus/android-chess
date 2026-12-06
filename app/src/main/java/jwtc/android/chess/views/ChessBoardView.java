package jwtc.android.chess.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Build;
import android.util.AttributeSet;
import android.view.DragEvent;
import android.view.View;
import android.view.ViewGroup;
import jwtc.android.chess.constants.ColorSchemes;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;

public class ChessBoardView extends ViewGroup {
    public static final String TAG = "ChessBoardView";

    private boolean rotated = false;
    private Variant variant = Variant.STANDARD;
    private View activeDragSource = null;
    private final Paint boardBorderPaint = new Paint();
    private final Paint hillBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public ChessBoardView(Context context) {
        super(context);
        init();
    }

    public ChessBoardView(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        init();
    }

    public void init() {
        boardBorderPaint.setColor(Color.BLACK);
        boardBorderPaint.setStyle(Paint.Style.STROKE);
        boardBorderPaint.setStrokeWidth(1);
        this.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        this.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            setDefaultFocusHighlightEnabled(false);
        }
    }

    @Override
    public boolean dispatchDragEvent(DragEvent event) {
        if (event.getAction() == DragEvent.ACTION_DRAG_ENDED) {
            activeDragSource = null;
        }
        boolean handled = super.dispatchDragEvent(event);
        if (event.getAction() == DragEvent.ACTION_DRAG_STARTED) {
            Object source = event.getLocalState();
            activeDragSource = handled && source instanceof View ? (View) source : null;
        }
        return handled;
    }

    /** Cancels an ongoing local board drag, leaving subsequent Back presses to navigate. */
    public boolean cancelActiveDrag() {
        if (activeDragSource == null) {
            return false;
        }
        View source = activeDragSource;
        activeDragSource = null;
        source.cancelDragAndDrop();
        return true;
    }

    public void removePieces() {
        int i = 0;
        while (i < getChildCount()) {
            final View child = getChildAt(i);
            if (child instanceof ChessPieceView) {
                removeView(child);
                continue;
            }
            i++;
        }
    }

    /** Collects existing pieces by their displayed square after any drag or animation. */
    public ChessPieceView[] piecesBySquare() {
        ChessPieceView[] pieces = new ChessPieceView[64];
        for (int i = getChildCount() - 1; i >= 0; i--) {
            if (getChildAt(i) instanceof ChessPieceView) {
                ChessPieceView piece = (ChessPieceView) getChildAt(i);
                int square = piece.getPos();
                if (pieces[square] == null) {
                    pieces[square] = piece;
                } else {
                    removeViewAt(i);
                }
            }
        }
        return pieces;
    }

    public void removeLabels() {
        int i = 0;
        while (i < getChildCount()) {
            final View child = getChildAt(i);
            if (child instanceof ChessPieceLabelView) {
                removeView(child);
                continue;
            }
            i++;
        }
    }

    public void setRotated(boolean rotated) {
        ColorSchemes.isRotated = rotated;
        if (this.rotated != rotated) {
            this.rotated = rotated;
            final int count = getChildCount();
            for (int i = 0; i < count; i++) {
                final View child = getChildAt(i);
                if (child instanceof ChessSquareView) {
                    // depends on rotated state, so invalidate
                    child.invalidate();
                }
            }

            requestLayout();
        }
    }

    public boolean isRotated() {
        return this.rotated;
    }

    public void setVariant(Variant variant) {
        if (this.variant != variant) {
            this.variant = variant;
            invalidate();
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        final int squareSize = Math.min(getWidth(), getHeight()) / 8;
        final int boardSize = squareSize * 8;
        if (boardSize > 0) {
            // Inset half a pixel to keep the one-pixel border inside the board bounds.
            canvas.drawRect(0.5f, 0.5f, boardSize - 0.5f, boardSize - 0.5f, boardBorderPaint);
        }
        if (variant != Variant.KING_OF_THE_HILL) {
            return;
        }

        // The central four squares occupy the same area in either board orientation.
        final float density = getResources().getDisplayMetrics().density;
        final float inset = 2 * density;
        final float start = 3 * squareSize + inset;
        final float end = 5 * squareSize - inset;
        hillBorderPaint.setStyle(Paint.Style.STROKE);
        hillBorderPaint.setColor(Color.BLACK);
        hillBorderPaint.setStrokeWidth(4 * density);
        canvas.drawRect(start, start, end, end, hillBorderPaint);
        hillBorderPaint.setColor(0xFFFFD54F);
        hillBorderPaint.setStrokeWidth(2 * density);
        canvas.drawRect(start, start, end, end, hillBorderPaint);
    }

    public void invalidatePieces() {
        final int count = getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);
            if (child instanceof ChessPieceView) {
                ((ChessPieceView) child).resetImageResource();
            }
        }
    }

    public void invalidateSquares() {
        final int count = getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);
            if (child instanceof ChessSquareView) {
                ((ChessSquareView) child).invalidate();
            }
        }
    }

    public ChessSquareView findSquareViewAt(float x, float y) {
        for (int i = getChildCount() - 1; i >= 0; i--) {
            View child = getChildAt(i);
            if (child instanceof ChessSquareView && isPointInsideView(x, y, child)) {
                return (ChessSquareView) child;
            }
        }
        return null;
    }

    public ChessPieceView findPieceViewAt(float x, float y) {
        for (int i = getChildCount() - 1; i >= 0; i--) {
            View child = getChildAt(i);
            if (child instanceof ChessPieceView && isPointInsideView(x, y, child)) {
                return (ChessPieceView) child;
            }
        }
        return null;
    }

    /** Any layout manager that doesn't scroll will want this. */
    @Override
    public boolean shouldDelayChildPressedState() {
        return false;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        layoutChildren();
    }

    public void layoutChild(View child) {
        final int pos =
                child instanceof ChessSquareView
                        ? ((ChessSquareView) child).getPos()
                        : (child instanceof ChessPieceView
                                ? ((ChessPieceView) child).getPos()
                                : ((ChessPieceLabelView) child).getPos());

        final int width = Math.min(getWidth(), getHeight()) / 8;
        // rotated
        final int actualPos = rotated ? 63 - pos : pos;
        final int row = BoardConstants.ROW[actualPos];
        final int col = BoardConstants.COL[actualPos];

        if (child instanceof ChessPieceLabelView) {
            child.layout(
                    col * width + width / 2,
                    row * width + width / 2,
                    col * width + width - 4,
                    row * width + width - 4);
        } else {
            child.layout(col * width, row * width, col * width + width, row * width + width);
        }
    }

    protected void layoutChildren() {
        final int count = getChildCount();

        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);

            if (child.getVisibility() != GONE) {
                layoutChild(child);
            }
        }
    }

    private boolean isPointInsideView(float x, float y, View view) {
        float tx = view.getTranslationX();
        float ty = view.getTranslationY();
        return x >= view.getLeft() + tx
                && x <= view.getRight() + tx
                && y >= view.getTop() + ty
                && y <= view.getBottom() + ty;
    }
}
