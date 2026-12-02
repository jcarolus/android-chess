package jwtc.android.chess.views;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.Button;
import android.widget.FrameLayout;
import androidx.annotation.Nullable;

public final class StartTileView extends FrameLayout {
    public StartTileView(Context context) {
        super(context);
    }

    public StartTileView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public StartTileView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return Button.class.getName();
    }
}
