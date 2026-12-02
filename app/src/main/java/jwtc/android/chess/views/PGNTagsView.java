package jwtc.android.chess.views;

import android.content.Context;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.Nullable;
import java.util.Map;
import jwtc.android.chess.R;
import jwtc.chess.Pgn;

/** Displays the PGN header in source order without formatting or overriding its values. */
public class PGNTagsView extends LinearLayout {
    public PGNTagsView(Context context) {
        this(context, null);
    }

    public PGNTagsView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public PGNTagsView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(VERTICAL);
    }

    public void setPgn(String pgn) {
        removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(getContext());
        for (Map.Entry<String, String> tag : Pgn.readHeaderTags(pgn).entrySet()) {
            LinearLayout row = (LinearLayout) inflater.inflate(R.layout.pgn_tag_row, this, false);
            ((TextView) row.findViewById(R.id.TextViewTagName)).setText(tag.getKey());
            ((TextView) row.findViewById(R.id.TextViewTagValue)).setText(tag.getValue());
            addView(row);
        }
        if (getChildCount() == 0) {
            TextView empty = new TextView(getContext());
            empty.setText(R.string.pgn_tags_empty);
            addView(empty);
        }
    }
}
