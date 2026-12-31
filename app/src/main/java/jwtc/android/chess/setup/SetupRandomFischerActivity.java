package jwtc.android.chess.setup;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import com.google.android.material.button.MaterialButton;
import jwtc.android.chess.R;
import jwtc.android.chess.activities.ChessBoardActivity;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.play.ClockPrefs;
import jwtc.android.chess.views.ChessSquareView;

public class SetupRandomFischerActivity extends ChessBoardActivity {
    private static final String TAG = "SetupRandomFischer";
    private SeekBar seekBar;
    private TextView textViewSeed;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.random_fischer);

        ActivityHelper.fixPaddings(this, findViewById(R.id.LayoutMain));

        gameApi = new SetupApi();

        afterCreate();
        View boardAreaLayout = findViewById(R.id.board_area);
        if (boardAreaLayout == null) {
            boardAreaLayout = findViewById(R.id.includeboard);
        }
        initBoardLayoutSizing(
                findViewById(R.id.LayoutMain),
                boardAreaLayout,
                findViewById(R.id.play_controls),
                null,
                null);

        textViewSeed = findViewById(R.id.TextViewSeed);
        seekBar = findViewById(R.id.seekbar);
        textViewWhitePieces = findViewById(R.id.TextViewWhitePieces);
        textViewBlackPieces = findViewById(R.id.TextViewBlackPieces);

        seekBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        // The slider reads its own value; a change by the buttons is announced
                        // from the number.
                        textViewSeed.setAccessibilityLiveRegion(
                                fromUser
                                        ? View.ACCESSIBILITY_LIVE_REGION_NONE
                                        : View.ACCESSIBILITY_LIVE_REGION_POLITE);
                        onUpdateProgress(progress);
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar seekBar) {}

                    @Override
                    public void onStopTrackingTouch(SeekBar seekBar) {}
                });

        MaterialButton butNext = findViewById(R.id.ButtonNext);
        butNext.setOnClickListener(
                v -> {
                    int progress = seekBar.getProgress();
                    if (progress < 959) {
                        seekBar.setProgress(progress + 1);
                    }
                });

        MaterialButton butPrev = findViewById(R.id.ButtonPrevious);
        butPrev.setOnClickListener(
                v -> {
                    int progress = seekBar.getProgress();
                    if (progress > 0) {
                        seekBar.setProgress(progress - 1);
                    }
                });

        MaterialButton buttonOk = findViewById(R.id.ButtonSetupOptionsOk);
        buttonOk.setOnClickListener(v -> commitFEN());

        MaterialButton buttonCancel = findViewById(R.id.ButtonSetupOptionsCancel);
        buttonCancel.setOnClickListener(v -> finish());

        MaterialButton buttonRandom = findViewById(R.id.ButtonSetupOptionsRandom);
        buttonRandom.setOnClickListener(
                v -> {
                    int seed = (int) (Math.random() * 960);
                    seekBar.setProgress(seed);
                    commitFEN();
                });
    }

    @Override
    protected void onResume() {
        SharedPreferences prefs = getPrefs();

        final int seed = prefs.getInt("randomFischerSeed", 0);

        if (seekBar.getProgress() == seed) {
            onUpdateProgress(seed);
        } else {
            seekBar.setProgress(seed);
        }
        super.onResume();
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
    public boolean requestMove(int from, int to) {
        return false;
    }

    protected void commitFEN() {
        Log.d(TAG, "commitFEN");

        SharedPreferences.Editor editor = this.getPrefs().edit();
        editor.putString("FEN", gameApi.getFEN());
        editor.putString("game_pgn", null);
        editor.putInt("boardNum", 0);
        editor.putLong("game_id", 0);
        ClockPrefs.restart(getPrefs(), editor);

        editor.putInt("randomFischerSeed", seekBar.getProgress());

        editor.commit();

        finish();
    }

    protected void onUpdateProgress(int progress) {
        gameApi.newGameRandomFischer(progress);
        textViewSeed.setText(String.valueOf(progress + 1));
        ViewCompat.setStateDescription(
                seekBar, getString(R.string.study_position, progress + 1, seekBar.getMax() + 1));
    }
}
