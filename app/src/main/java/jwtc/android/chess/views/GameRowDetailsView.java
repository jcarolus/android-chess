package jwtc.android.chess.views;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import androidx.constraintlayout.widget.ConstraintLayout;
import java.util.ArrayList;
import java.util.Comparator;

/** Keeps the game details in semantic order while constraints control their visual positions. */
public class GameRowDetailsView extends ConstraintLayout {
    public GameRowDetailsView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public void addChildrenForAccessibility(ArrayList<View> children) {
        int start = children.size();
        super.addChildrenForAccessibility(children);
        // Grouped announcements use child order rather than accessibility traversal hints.
        children.subList(start, children.size()).sort(Comparator.comparingInt(this::indexOfChild));
    }
}
