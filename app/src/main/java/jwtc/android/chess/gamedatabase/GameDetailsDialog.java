package jwtc.android.chess.gamedatabase;

import android.app.Dialog;
import android.content.Context;
import android.view.ViewGroup;
import android.view.Window;
import androidx.annotation.NonNull;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.EinkMode;
import jwtc.android.chess.views.PGNTagsView;

public class GameDetailsDialog extends Dialog {
    public interface OnActionListener {
        void onAction(int buttonId);
    }

    public GameDetailsDialog(
            @NonNull Context context, String pgn, boolean loaded, OnActionListener onAction) {
        super(
                context,
                EinkMode.isThemeEnabled()
                        ? R.style.ChessDialogThemeEink
                        : R.style.ChessDialogTheme);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.game_details);
        setTitle(R.string.gameslist_details);
        getWindow()
                .setLayout(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        ActivityHelper.constrainDialogToTvSafeArea(this);

        ((PGNTagsView) findViewById(R.id.PGNTagsView)).setPgn(pgn);
        findViewById(R.id.ButtonClose).setOnClickListener(view -> dismiss());
        for (int id :
                new int[] {
                    R.id.ButtonOpen, R.id.ButtonAnalyze, R.id.ButtonEdit, R.id.ButtonDelete
                }) {
            findViewById(id).setEnabled(loaded || id == R.id.ButtonDelete);
            findViewById(id)
                    .setOnClickListener(
                            view -> {
                                dismiss();
                                onAction.onAction(id);
                            });
        }
    }
}
