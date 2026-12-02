package jwtc.android.chess.activities;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.widget.Toast;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.util.List;
import jwtc.android.chess.R;
import jwtc.android.chess.gamedatabase.GameSelectionActivity;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.EinkMode;
import jwtc.android.chess.helpers.StartItem;
import jwtc.android.chess.helpers.StartItemAdapter;
import jwtc.android.chess.hotspotboard.HotspotBoardActivity;
import jwtc.android.chess.ics.ICSClient;
import jwtc.android.chess.lichess.LichessLobbyActivity;
import jwtc.android.chess.links.AppLink;
import jwtc.android.chess.links.LinkSharing;
import jwtc.android.chess.play.PlayActivity;
import jwtc.android.chess.practice.PracticeActivity;
import jwtc.android.chess.puzzle.PuzzleActivity;
import jwtc.android.chess.study.StudiesActivity;

public class StartBaseActivity extends AppCompatActivity {
    public static final String TAG = "StartBaseActivity";
    protected RecyclerView list;
    protected StartItemAdapter startItemAdapter;
    protected int layoutResource = R.layout.start;
    private boolean createdWithEinkTheme;

    @Override
    public boolean onCreateOptionsMenu(android.view.Menu menu) {
        menu.add(0, R.id.action_share, 0, R.string.share_chess_link)
                .setIcon(R.drawable.ic_share_fill)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        if (item.getItemId() == R.id.action_share) {
            LinkSharing.share(this, AppLink.HOME);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        SharedPreferences prefs = getSharedPreferences("ChessPlayer", Context.MODE_PRIVATE);

        // Before super.onCreate: AppCompat resolves theme attributes while
        // building its delegate, so a later setTheme leaves widgets styled from
        // the previous theme after a recreate().
        EinkMode.ensureInitialised(prefs);
        EinkMode.load(prefs);
        createdWithEinkTheme = EinkMode.isThemeEnabled();
        if (createdWithEinkTheme) {
            setTheme(R.style.ChessStartEink);
        }

        super.onCreate(savedInstanceState);

        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);

        Resources resources = getResources();
        Configuration configuration = resources.getConfiguration();
        DisplayMetrics displayMetrics = resources.getDisplayMetrics();

        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.N) {
            getApplicationContext().createConfigurationContext(configuration);
        } else {
            resources.updateConfiguration(configuration, displayMetrics);
        }

        if (createdWithEinkTheme) {
            // Following a dark system theme also conflicts with the e-ink palette.
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        } else if (prefs.getBoolean("nightMode", false)) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        } else {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        }

        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            try {
                PackageInfo pInfo = getPackageManager().getPackageInfo(getPackageName(), 0);
                actionBar.setSubtitle(pInfo.versionName);
            } catch (PackageManager.NameNotFoundException e) {
            }
        }

        setContentView(layoutResource);
        // The launcher action bar sits outside the activity's content layout.
        ActivityHelper.padTvContent(
                getWindow()
                        .getDecorView()
                        .findViewById(androidx.appcompat.R.id.decor_content_parent));

        List<StartItem> startItemList =
                List.of(
                        new StartItem(
                                R.drawable.start_play,
                                R.string.start_play,
                                R.string.start_play_description,
                                PlayActivity.class),
                        new StartItem(
                                R.drawable.lichess,
                                R.string.start_lichess,
                                R.string.start_lichess_description,
                                LichessLobbyActivity.class),
                        new StartItem(R.drawable.fics, R.string.start_ics, ICSClient.class),
                        new StartItem(
                                R.drawable.percent,
                                R.string.start_practice,
                                R.string.start_practice_description,
                                PracticeActivity.class),
                        new StartItem(
                                R.drawable.puzzle,
                                R.string.start_puzzles,
                                R.string.start_puzzles_description,
                                PuzzleActivity.class),
                        new StartItem(
                                R.drawable.wifi,
                                R.string.start_wifiboard,
                                R.string.start_wifiboard_description,
                                HotspotBoardActivity.class),
                        new StartItem(
                                R.drawable.start_studies,
                                R.string.studies,
                                R.string.start_studies_description,
                                StudiesActivity.class),
                        new StartItem(
                                R.drawable.database,
                                R.string.start_database,
                                R.string.start_database_description,
                                GameSelectionActivity.class),
                        new StartItem(
                                R.drawable.sliders,
                                R.string.start_boardpreferences,
                                R.string.start_boardpreferences_description,
                                BoardPreferencesActivity.class),
                        new StartItem(
                                R.drawable.eye,
                                R.string.start_accessibility_preferences,
                                R.string.start_accessibility_preferences_description,
                                AccessibilityPreferences.class),
                        new StartItem(
                                R.drawable.link,
                                R.string.start_website,
                                R.string.start_website_description,
                                null));
        startItemAdapter =
                new StartItemAdapter(
                        startItemList,
                        (item, pos) -> {
                            if (item.cls != null) {
                                Intent i = new Intent();
                                i.setClass(StartBaseActivity.this, item.cls);
                                i.setFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                                startActivity(i);
                            } else {
                                try {
                                    startActivity(
                                            new Intent(
                                                    Intent.ACTION_VIEW,
                                                    Uri.parse("https://www.jwtc.nl/")));
                                } catch (ActivityNotFoundException e) {
                                    Toast.makeText(
                                                    StartBaseActivity.this,
                                                    R.string.website_open_failed,
                                                    Toast.LENGTH_LONG)
                                            .show();
                                }
                            }
                        });

        int spanCount = getResources().getInteger(R.integer.start_span_count);
        list = findViewById(R.id.startItemsRecycler);
        list.setLayoutManager(new GridLayoutManager(this, spanCount));
        list.setAdapter(startItemAdapter);
        EinkMode.applyTo(list);
        list.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();

        // The theme is chosen in onCreate, so an e-ink theme switched in board
        // settings needs this screen rebuilt when it comes back to the front.
        EinkMode.load(getSharedPreferences("ChessPlayer", Context.MODE_PRIVATE));
        if (EinkMode.isThemeEnabled() != createdWithEinkTheme) {
            recreate();
        }
    }
}
