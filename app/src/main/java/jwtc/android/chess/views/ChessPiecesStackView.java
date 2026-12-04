package jwtc.android.chess.views;

import android.content.Context;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import jwtc.android.chess.R;

public class ChessPiecesStackView extends ViewGroup {
    private static final String TAG = "ChessPiecesStackView";

    public ChessPiecesStackView(Context context) {
        super(context);
        setBackgroundResource(R.color.pieceStackBackground);
    }

    public ChessPiecesStackView(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        setBackgroundResource(R.color.pieceStackBackground);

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
                layoutChild(child, pos, height);
            }
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);
        int numChilds = getId() == R.id.duckStack ? 1 : 5; // hack, an attr is another solution

        setMeasuredDimension(height * numChilds, height);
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
