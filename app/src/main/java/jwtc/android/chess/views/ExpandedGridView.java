package jwtc.android.chess.views;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.GridView;

/** Measures all rows so the enclosing scroll container scrolls the complete grid. */
public class ExpandedGridView extends GridView {
    public ExpandedGridView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(
                widthMeasureSpec,
                MeasureSpec.makeMeasureSpec(Integer.MAX_VALUE >> 2, MeasureSpec.AT_MOST));
    }
}
