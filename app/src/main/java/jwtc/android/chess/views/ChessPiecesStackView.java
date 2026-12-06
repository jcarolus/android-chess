package jwtc.android.chess.views;

import android.content.Context;
import android.content.res.TypedArray;
import android.os.Build;
import android.util.AttributeSet;
import android.util.SparseIntArray;
import android.view.View;
import android.view.ViewGroup;
import jwtc.android.chess.R;

public class ChessPiecesStackView extends ViewGroup {
    private final int fixedSlotCount;
    private final SparseIntArray pieceSlots = new SparseIntArray();

    public ChessPiecesStackView(Context context) {
        this(context, null);
    }

    public ChessPiecesStackView(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        setBackgroundResource(R.color.pieceStackBackground);
        TypedArray attributes =
                context.obtainStyledAttributes(attributeSet, R.styleable.ChessPiecesStackView);
        fixedSlotCount = attributes.getInt(R.styleable.ChessPiecesStackView_fixedSlotCount, 0);
        attributes.recycle();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            setDefaultFocusHighlightEnabled(false);
        }
    }

    @Override
    public void onViewAdded(View child) {
        super.onViewAdded(child);
        if (child instanceof ChessSquareView) {
            ((ChessSquareView) child).setDrawBoardBackground(false);
        }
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

    /** Any layout manager that doesn't scroll will want this. */
    @Override
    public boolean shouldDelayChildPressedState() {
        return false;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        final int count = getChildCount();
        final int height = getHeight();

        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);

            if (child.getVisibility() != GONE) {
                final int pos =
                        child instanceof ChessSquareView
                                ? ((ChessSquareView) child).getPos()
                                : (child instanceof ChessPieceView
                                        ? ((ChessPieceView) child).getPos()
                                        : ((CapturedCountView) child).getPiece());
                int slot = fixedSlotCount > 0 ? pos : pieceSlots.get(pos, -1);
                if (slot >= 0) {
                    layoutChild(child, slot, height);
                }
            }
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int height = MeasureSpec.getSize(heightMeasureSpec);
        pieceSlots.clear();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child instanceof ChessPieceView && child.getVisibility() != GONE) {
                int pos = ((ChessPieceView) child).getPos();
                if (pieceSlots.indexOfKey(pos) < 0) {
                    pieceSlots.put(pos, pieceSlots.size());
                }
            }
        }
        int slotCount = fixedSlotCount > 0 ? fixedSlotCount : pieceSlots.size();

        setMeasuredDimension(resolveSize(height * slotCount, widthMeasureSpec), height);
    }

    public void layoutChild(View child, int index, int height) {
        if (child instanceof CapturedCountView) {
            child.layout(
                    index * height + height / 2,
                    height / 2,
                    index * height + height - 4,
                    height - 4);
        } else {
            child.layout(index * height, 0, index * height + height, height);
        }
    }
}
