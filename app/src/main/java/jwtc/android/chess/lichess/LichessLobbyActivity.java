package jwtc.android.chess.lichess;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SimpleAdapter;
import android.widget.TextView;
import android.widget.ViewAnimator;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.snackbar.Snackbar;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.helpers.ResultDialogListener;
import jwtc.android.chess.lichess.models.Challenge;
import jwtc.android.chess.lichess.models.Game;
import jwtc.android.chess.links.AppLink;
import jwtc.android.chess.links.LinkActivity;
import jwtc.android.chess.links.LinkSharing;

/**
 * Login + lobby: the OAuth entry point and the game list. This is the only Lichess activity that
 * runs the login flow (it keeps the oauth2redirect intent-filter and {@code singleTask}); the game
 * and swiss activities assume the shared api is already authenticated. Navigates to {@link
 * LichessGameActivity} (a game/puzzle) and {@link LichessSwissActivity} via startActivity.
 */
public class LichessLobbyActivity extends LichessBaseActivity
        implements ResultDialogListener<Map<String, Object>> {
    private static final String TAG = "LichessLobbyActivity";
    private static final int VIEW_WAITING = 0, VIEW_LOGIN = 1, VIEW_LOBBY = 2;
    private static final int REQUEST_LOGIN = 1001;
    private static final String EXTRA_LOGIN_REQUIRED = "lichessLoginRequired";
    private static final String EXTRA_WATCH_AFTER_LOGIN = "lichessWatchAfterLogin";
    private static final long LOBBY_REFRESH_INTERVAL_MS = 60_000L;

    private boolean loginRequired;
    private boolean openWatchAfterLogin;
    private ChallengeDialog linkedChallengeDialog;
    private ViewAnimator viewAnimatorRoot;
    private TextView textViewHandle, textViewConnectionError;
    private Snackbar lobbySnackbar;
    private View buttonSeek, buttonChallenge, buttonCancelChallenges, buttonCancelSeek;
    private LinearLayout gamesContainer;
    private SimpleAdapter adapterGames;
    private final ArrayList<HashMap<String, String>> mapGames = new ArrayList<>();

    private final Handler lobbyRefreshHandler = new Handler(Looper.getMainLooper());
    private final Runnable lobbyRefreshRunnable =
            new Runnable() {
                @Override
                public void run() {
                    if (!isLobbyVisible()) {
                        return;
                    }
                    // After a failure only the retry sends requests.
                    if (!gamesUnavailable) {
                        lichessApi.playing();
                        lichessApi.refreshChallenges();
                        lichessApi.refreshIncomingChallenges();
                    }
                    lobbyRefreshHandler.postDelayed(this, LOBBY_REFRESH_INTERVAL_MS);
                }
            };
    private final RetryDelay gamesRetryDelay = new RetryDelay();
    private boolean gamesUnavailable;
    private boolean gamesRetryPending;
    private final Runnable gamesRetryRunnable =
            () -> {
                gamesRetryPending = false;
                if (isLobbyVisible()) {
                    lichessApi.playing();
                }
            };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            Intent loginData = savedInstanceState.getParcelable("pendingLoginData");
            if (loginData != null) {
                session.setPendingData(loginData);
            }
            getIntent().removeExtra(LinkActivity.EXTRA_USER);
            String user = savedInstanceState.getString(LinkActivity.EXTRA_USER);
            if (user != null) {
                getIntent().putExtra(LinkActivity.EXTRA_USER, user);
            }
        }
        loginRequired =
                savedInstanceState != null && savedInstanceState.getBoolean("loginRequired");
        openWatchAfterLogin =
                savedInstanceState != null && savedInstanceState.getBoolean("openWatchAfterLogin");
        consumeLoginRequest(getIntent());
        Log.d(TAG, "onCreate");
        setContentView(R.layout.lichess_lobby_activity);
        ActivityHelper.fixPaddings(this, findViewById(R.id.ViewAnimatorRoot));

        viewAnimatorRoot = findViewById(R.id.ViewAnimatorRoot);
        textViewHandle = findViewById(R.id.TextViewHandle);
        textViewConnectionError = findViewById(R.id.TextViewLobbyConnectionError);

        bindLobbyTile(
                R.id.ButtonChallenge,
                R.string.lichess_lobby_button_challenge,
                R.drawable.person_plus);
        bindLobbyTile(R.id.ButtonSeek, R.string.lichess_lobby_button_seek, R.drawable.ic_search);
        bindLobbyTile(R.id.ButtonPuzzle, R.string.lichess_lobby_button_puzzle, R.drawable.puzzle);
        bindLobbyTile(R.id.ButtonWatchGames, R.string.watch_games, R.drawable.tv);
        findViewById(R.id.ButtonWatchGames).setOnClickListener(v -> openWatchGames());
        bindLobbyTile(R.id.ButtonTeams, R.string.lichess_lobby_button_teams, R.drawable.people);
        bindLobbyTile(
                R.id.ButtonShareProfile, R.string.share_lichess_profile, R.drawable.ic_share_fill);
        bindLobbyTile(
                R.id.ButtonLogout,
                R.string.lichess_lobby_button_logout,
                R.drawable.box_arrow_right);

        MaterialButton buttonLogin = findViewById(R.id.ButtonLogin);
        buttonLogin.setOnClickListener(
                v -> {
                    if (lichessApi != null) {
                        try {
                            lichessApi.login(LichessLobbyActivity.this);
                        } catch (ActivityNotFoundException e) {
                            Log.w(TAG, "No browser available for login", e);
                            showLobbyUpdate(R.string.website_open_failed);
                        }
                    }
                });

        View buttonLogout = findViewById(R.id.ButtonLogout);
        buttonLogout.setOnClickListener(
                v -> {
                    if (lichessApi != null) {
                        lichessApi.logout();
                    }
                    finish();
                });

        findViewById(R.id.ButtonShareProfile)
                .setOnClickListener(
                        v -> {
                            if (lichessApi != null && lichessApi.getUser() != null) {
                                LinkSharing.share(this, AppLink.online(lichessApi.getUser()));
                            }
                        });
        buttonChallenge = findViewById(R.id.ButtonChallenge);
        buttonChallenge.setOnClickListener(
                v -> openChallengeDialog(ChallengeDialog.REQUEST_CHALLENGE));
        buttonSeek = findViewById(R.id.ButtonSeek);
        buttonSeek.setOnClickListener(v -> openChallengeDialog(ChallengeDialog.REQUEST_SEEK));
        buttonCancelChallenges = findViewById(R.id.ButtonCancelChallenges);
        buttonCancelChallenges.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        buttonCancelChallenges.setOnClickListener(
                v -> {
                    if (lichessApi != null) {
                        lichessApi.cancelChallenges();
                    }
                });
        buttonCancelSeek = findViewById(R.id.ButtonCancelSeek);
        buttonCancelSeek.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        buttonCancelSeek.setOnClickListener(
                v -> {
                    if (lichessApi != null) {
                        lichessApi.cancelSeek();
                    }
                });

        View buttonPuzzle = findViewById(R.id.ButtonPuzzle);
        buttonPuzzle.setOnClickListener(v -> openPuzzleDialog());

        View buttonTeams = findViewById(R.id.ButtonTeams);
        buttonTeams.setOnClickListener(
                v -> startActivity(new Intent(this, LichessSwissActivity.class)));

        adapterGames =
                new SimpleAdapter(
                        this,
                        mapGames,
                        R.layout.lichess_game_row,
                        new String[] {
                            "image_turn_white", "text_white", "image_turn_black", "text_black"
                        },
                        new int[] {
                            R.id.image_turn_white,
                            R.id.text_white,
                            R.id.image_turn_black,
                            R.id.text_black
                        });
        gamesContainer = findViewById(R.id.LobbyGames);
    }

    /** All reauthorization uses the existing login screen; only its Login button opens OAuth. */
    public static void requestLogin(Activity activity, boolean watchAfterLogin) {
        activity.startActivity(
                new Intent(activity, LichessLobbyActivity.class)
                        .putExtra(EXTRA_LOGIN_REQUIRED, true)
                        .putExtra(EXTRA_WATCH_AFTER_LOGIN, watchAfterLogin)
                        .addFlags(
                                Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private boolean consumeLoginRequest(Intent intent) {
        if (!intent.getBooleanExtra(EXTRA_LOGIN_REQUIRED, false)) {
            return false;
        }
        loginRequired = true;
        openWatchAfterLogin = intent.getBooleanExtra(EXTRA_WATCH_AFTER_LOGIN, false);
        intent.removeExtra(EXTRA_LOGIN_REQUIRED);
        intent.removeExtra(EXTRA_WATCH_AFTER_LOGIN);
        return true;
    }

    private void openWatchGames() {
        if (lichessApi == null) {
            return;
        }
        if (lichessApi.hasWatchScope()) {
            startActivity(new Intent(this, LichessWatchActivity.class));
        } else {
            loginRequired = true;
            openWatchAfterLogin = true;
            displayLogin();
        }
    }

    private void bindLobbyTile(int viewId, int titleId, int iconId) {
        View tile = findViewById(viewId);
        String title = getString(titleId);
        if (!title.contentEquals(
                tile.getContentDescription() == null ? "" : tile.getContentDescription())) {
            ((TextView) tile.findViewById(R.id.start_item_title)).setText(title);
            ((ImageView) tile.findViewById(R.id.start_item_icon)).setImageResource(iconId);
            tile.setContentDescription(title);
        }
        androidx.core.view.ViewCompat.setScreenReaderFocusable(tile, true);
    }

    // The lobby owns OAuth, so it overrides the base auth flow: it must show the login screen (not
    // finish) when unauthenticated, and it may have a pending login redirect to complete.
    @Override
    protected void resumeLichessApi() {
        registerWithoutBoard();
        if (session.hasPendingData()) {
            loginRequired = false;
            viewAnimatorRoot.setDisplayedChild(VIEW_WAITING);
            lichessApi.handleLoginData(session.consumePendingData());
        } else if (lichessApi.isAuthenticating()) {
            viewAnimatorRoot.setDisplayedChild(VIEW_WAITING);
        } else if (loginRequired) {
            displayLogin();
        } else if (lichessApi.getUser() != null) {
            onAuthenticate(lichessApi.getUser());
        } else {
            viewAnimatorRoot.setDisplayedChild(VIEW_WAITING);
            lichessApi.resume();
        }
    }

    @Override
    public void onLichessApiLost() {
        super.onLichessApiLost();
        stopLobbyRefreshLoop();
        viewAnimatorRoot.setDisplayedChild(VIEW_WAITING);
    }

    @Override
    protected void onResume() {
        super.onResume();
        startLobbyRefreshLoop();
        updateRequestButtons();
        if (isLobbyVisible()) {
            showLinkedChallenge();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopLobbyRefreshLoop();
        if (lobbySnackbar != null) {
            lobbySnackbar.dismiss();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_LOGIN) {
            if (data == null || net.openid.appauth.AuthorizationResponse.fromIntent(data) == null) {
                loginRequired = true;
                displayLogin();
                return;
            }
            session.setPendingData(data);
            if (session.isConnected() && lichessApi != null && isLichessResumed()) {
                resumeLichessApi();
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("loginRequired", loginRequired);
        state.putBoolean("openWatchAfterLogin", openWatchAfterLogin);
        state.putParcelable("pendingLoginData", session.getPendingData());
        state.putString(
                LinkActivity.EXTRA_USER, getIntent().getStringExtra(LinkActivity.EXTRA_USER));
    }

    // --- View switching ---

    protected void displayLogin() {
        stopLobbyRefreshLoop();
        viewAnimatorRoot.setDisplayedChild(VIEW_LOGIN);
        if (lichessApi != null && lichessApi.consumeLoginEnded()) {
            showLobbyUpdate(R.string.lichess_login_ended);
        }
    }

    protected void displayLobby() {
        lichessApi.playing();
        viewAnimatorRoot.setDisplayedChild(VIEW_LOBBY);
        startLobbyRefreshLoop();
        updateRequestButtons();
        lichessApi.event();
        lichessApi.refreshChallenges();
        lichessApi.refreshIncomingChallenges();
        openPendingGameStart();
        showLinkedChallenge();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (consumeLoginRequest(intent)) {
            setIntent(intent);
            displayLogin();
        }
        if (intent.hasExtra(LinkActivity.EXTRA_USER)) {
            if (linkedChallengeDialog != null) {
                linkedChallengeDialog.dismiss();
                // The dismiss listener runs later and only cleans up after its own link.
                linkedChallengeDialog = null;
            }
            setIntent(intent);
            showLinkedChallenge();
        }
    }

    private void showLinkedChallenge() {
        String user = getIntent().getStringExtra(LinkActivity.EXTRA_USER);
        if (user == null || !isLobbyVisible() || linkedChallengeDialog != null) {
            return;
        }
        final Intent linkIntent = getIntent();
        final ChallengeDialog challengeDialog =
                new ChallengeDialog(this, this, ChallengeDialog.REQUEST_CHALLENGE, getPrefs());
        ((android.widget.EditText) challengeDialog.findViewById(R.id.EditTextMatchOpponent))
                .setText(user);
        challengeDialog.setOnDismissListener(
                dialog -> {
                    if (!isChangingConfigurations()) {
                        linkIntent.removeExtra(LinkActivity.EXTRA_USER);
                    }
                    if (linkedChallengeDialog == challengeDialog) {
                        linkedChallengeDialog = null;
                    }
                });
        linkedChallengeDialog = challengeDialog;
        challengeDialog.show();
    }

    private boolean isLobbyVisible() {
        return isLichessResumed()
                && session.isConnected()
                && lichessApi != null
                && viewAnimatorRoot != null
                && viewAnimatorRoot.getDisplayedChild() == VIEW_LOBBY;
    }

    private void startLobbyRefreshLoop() {
        stopLobbyRefreshLoop();
        if (!isLobbyVisible()) {
            return;
        }
        lobbyRefreshHandler.postDelayed(lobbyRefreshRunnable, LOBBY_REFRESH_INTERVAL_MS);
    }

    private void stopLobbyRefreshLoop() {
        lobbyRefreshHandler.removeCallbacks(lobbyRefreshRunnable);
        lobbyRefreshHandler.removeCallbacks(gamesRetryRunnable);
        gamesRetryPending = false;
        gamesRetryDelay.reset();
    }

    protected void openChallengeDialog(int requestCode) {
        if (!isLobbyVisible()) {
            return;
        }
        ChallengeDialog dlg = new ChallengeDialog(this, this, requestCode, getPrefs());
        dlg.show();
    }

    protected void openPuzzleDialog() {
        PuzzleDialog dlg = new PuzzleDialog(this, this, getPrefs());
        dlg.show();
    }

    // --- LichessApiListener (auth + lobby callbacks) ---

    @Override
    public void onAuthenticate(String user) {
        if (!isLichessResumed()) {
            return;
        }
        Log.d(TAG, "onAuthenticate " + user);
        if (user != null && !loginRequired) {
            textViewHandle.setText(user);
            displayLobby();
            if (openWatchAfterLogin && lichessApi.hasWatchScope()) {
                openWatchAfterLogin = false;
                startActivity(new Intent(this, LichessWatchActivity.class));
            }
        } else {
            loginRequired = true;
            displayLogin();
        }
    }

    @Override
    public void onGameInit() {
        if (loginRequired) {
            return;
        }
        lichessApi.playing();
        super.onGameInit();
    }

    @Override
    public void onNowPlaying(List<Game> games, String me) {
        Log.d(TAG, "onNowPlaying " + games.size());
        textViewConnectionError.setVisibility(View.GONE);
        textViewConnectionError.setText("");
        gamesContainer.setVisibility(View.VISIBLE);
        lobbyRefreshHandler.removeCallbacks(gamesRetryRunnable);
        gamesRetryPending = false;
        gamesRetryDelay.reset();
        if (gamesUnavailable) {
            gamesUnavailable = false;
            lichessApi.refreshChallenges();
            lichessApi.refreshIncomingChallenges();
        }
        mapGames.clear();
        for (int i = 0; i < games.size(); i++) {
            Game game = games.get(i);
            HashMap<String, String> gameMap = new HashMap<>();
            String opponent = game.opponent.username;
            if (game.opponent.rating > 0) {
                opponent += " (" + game.opponent.rating + ")";
            }
            if (game.color.equals("white")) {
                gameMap.put(
                        "image_turn_white",
                        "" + (game.isMyTurn ? R.drawable.turnwhite : R.drawable.turnempty));
                gameMap.put(
                        "image_turn_black",
                        "" + (game.isMyTurn ? R.drawable.turnempty : R.drawable.turnblack));
                gameMap.put("text_white", me);
                gameMap.put("text_black", opponent);
            } else {
                gameMap.put(
                        "image_turn_white",
                        "" + (game.isMyTurn ? R.drawable.turnempty : R.drawable.turnwhite));
                gameMap.put(
                        "image_turn_black",
                        "" + (game.isMyTurn ? R.drawable.turnblack : R.drawable.turnempty));
                gameMap.put("text_white", opponent);
                gameMap.put("text_black", me);
            }
            mapGames.add(gameMap);
        }
        adapterGames.notifyDataSetChanged();
        gamesContainer.removeAllViews();
        for (int i = 0; i < games.size(); i++) {
            Game game = games.get(i);
            View row = adapterGames.getView(i, null, gamesContainer);
            boolean whiteToMove = game.color.equals("white") == game.isMyTurn;
            row.findViewById(whiteToMove ? R.id.image_turn_white : R.id.image_turn_black)
                    .setContentDescription(
                            getString(
                                    whiteToMove
                                            ? R.string.analysis_white_to_move
                                            : R.string.analysis_black_to_move));
            row.setLayoutParams(
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));
            row.setFocusable(true);
            row.setOnClickListener(v -> openGame(game));
            gamesContainer.addView(row);
        }
    }

    @Override
    public void onConnectionError(int httpStatus) {
        gamesContainer.setVisibility(View.GONE);
        textViewConnectionError.setVisibility(View.VISIBLE);
        textViewConnectionError.setText(R.string.lichess_games_connection_error_retry);
        gamesUnavailable = true;
        if (!gamesRetryPending) {
            gamesRetryPending = true;
            lobbyRefreshHandler.postDelayed(
                    gamesRetryRunnable, gamesRetryDelay.afterFailure(httpStatus));
        }
    }

    @Override
    public void onEventStreamFailed(int httpStatus) {
        // The Games on screen are still valid unless they cannot be fetched either. Asking right
        // after "too many requests" would only make Lichess refuse for longer.
        if (!gamesUnavailable && httpStatus != 429) {
            lichessApi.playing();
        }
    }

    @Override
    public void onChallengeCancelled(Challenge challenge) {
        super.onChallengeCancelled(challenge);
        showLobbyMessage(
                getString(R.string.lichess_challenge_by_cancelled, challenge.challenger.name));
    }

    @Override
    public void onChallengeDeclined(Challenge challenge) {
        super.onChallengeDeclined(challenge);
        showLobbyMessage(
                getString(R.string.lichess_challenge_by_declined, challenge.destUser.name));
    }

    @Override
    public void onLobbyRequestsChanged() {
        updateRequestButtons();
    }

    @Override
    public void onChallengesCancelled(int count) {
        updateRequestButtons();
        showLobbyUpdate(
                count == 1
                        ? R.string.lichess_challenge_cancelled
                        : R.string.lichess_challenges_cancelled);
    }

    @Override
    public void onChallengeCancellationFailed(String error) {
        updateRequestButtons();
        showRequestError(R.string.lichess_challenge_cancel_failed, error);
    }

    @Override
    public void onChallengeRecoveryFailed(String error) {
        updateRequestButtons();
        showRequestError(R.string.lichess_challenge_check_failed, error);
    }

    @Override
    public void onSeekCancelled() {
        updateRequestButtons();
        showLobbyUpdate(R.string.lichess_seek_cancelled);
    }

    @Override
    public void onMySeekCancelled() {
        updateRequestButtons();
        showLobbyUpdate(R.string.lichess_my_seek_closed);
    }

    @Override
    public void onChallengePosted() {
        updateRequestButtons();
        showLobbyUpdate(R.string.lichess_challenge_posted);
    }

    @Override
    public void onSeekPosted() {
        updateRequestButtons();
        showLobbyUpdate(R.string.lichess_seek_posted);
    }

    @Override
    public void onChallengeFailed(String error) {
        updateRequestButtons();
        showRequestError(R.string.lichess_challenge_failed, error);
    }

    @Override
    public void onSeekFailed(String error) {
        updateRequestButtons();
        showRequestError(R.string.lichess_seek_failed, error);
    }

    @Override
    protected void onGameNotPlayable(String message) {
        showLobbyMessage(message);
    }

    private void updateRequestButtons() {
        if (lichessApi == null) {
            return;
        }
        buttonChallenge.setEnabled(true);
        buttonSeek.setEnabled(!lichessApi.isSeekPending());
        int count = lichessApi.pendingChallengeCount();
        boolean checking = lichessApi.isCheckingChallenges();
        boolean cancelling = lichessApi.isCancellingChallenges();
        boolean showCancel = count > 0 || checking || cancelling;
        buttonCancelChallenges.setVisibility(showCancel ? View.VISIBLE : View.GONE);
        if (showCancel) {
            int title;
            if (cancelling) {
                title =
                        count > 1
                                ? R.string.lichess_challenges_cancelling
                                : R.string.lichess_challenge_cancelling;
            } else if (checking) {
                title =
                        count > 1
                                ? R.string.lichess_challenges_checking
                                : R.string.lichess_challenge_checking;
            } else if (lichessApi.needsChallengeCheck()) {
                title = R.string.lichess_challenges_check;
            } else {
                title =
                        count == 1
                                ? R.string.lichess_cancel_challenge
                                : R.string.lichess_cancel_challenges;
            }
            bindLobbyTile(R.id.ButtonCancelChallenges, title, R.drawable.people_minus);
            buttonCancelChallenges.setEnabled(!checking && !cancelling);
        }
        boolean showCancelSeek = lichessApi.isSeekActive() || lichessApi.isSeekCancelling();
        buttonCancelSeek.setVisibility(showCancelSeek ? View.VISIBLE : View.GONE);
        if (showCancelSeek) {
            bindLobbyTile(
                    R.id.ButtonCancelSeek,
                    lichessApi.isSeekCancelling()
                            ? R.string.lichess_seek_cancelling
                            : R.string.lichess_cancel_seek,
                    R.drawable.sign_stop);
            buttonCancelSeek.setEnabled(!lichessApi.isSeekCancelling());
        }
    }

    private void showLobbyUpdate(int messageId) {
        if (lobbySnackbar != null) {
            lobbySnackbar.dismiss();
        }
        lobbySnackbar = Snackbar.make(viewAnimatorRoot, messageId, Snackbar.LENGTH_LONG);
        // Material also extends the timeout according to the user's accessibility settings.
        lobbySnackbar.getView().setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        lobbySnackbar.show();
    }

    private void showRequestError(int messageId, String error) {
        String message = getString(messageId);
        if (error != null && !error.trim().isEmpty()) {
            message += "\n\n" + error;
        }
        showLobbyMessage(message);
    }

    private void showLobbyMessage(String message) {
        if (lobbySnackbar != null) {
            lobbySnackbar.dismiss();
        }
        new ChessAlertDialogBuilder(this)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    // --- Challenge / seek / puzzle dialog results ---

    @Override
    public void OnDialogResult(int requestCode, Map<String, Object> data) {
        if (requestCode == PuzzleDialog.REQUEST_PUZZLE) {
            if (data != null) {
                Intent intent = new Intent(this, LichessGameActivity.class);
                intent.putExtra(LichessGameActivity.EXTRA_PUZZLE_ANGLE, (String) data.get("angle"));
                intent.putExtra(
                        LichessGameActivity.EXTRA_PUZZLE_DIFFICULTY,
                        (String) data.get("difficulty"));
                intent.putExtra(
                        LichessGameActivity.EXTRA_PUZZLE_RATED,
                        data.get("rated") != null && (boolean) data.get("rated"));
                startActivity(intent);
            }
            return;
        }
        if (data == null || !isLobbyVisible()) {
            return;
        }
        if (requestCode == ChallengeDialog.REQUEST_CHALLENGE) {
            showLobbyUpdate(R.string.lichess_challenge_sending);
            lichessApi.challenge(data);
        } else {
            buttonSeek.setEnabled(false);
            showLobbyUpdate(R.string.lichess_seek_sending);
            lichessApi.seek(data);
        }
    }

    private void openGame(Game game) {
        openGame(game.gameId, game.isBoardCompatible(), game.unplayableVariant());
    }
}
