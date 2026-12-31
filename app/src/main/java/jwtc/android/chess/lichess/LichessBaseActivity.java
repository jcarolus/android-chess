package jwtc.android.chess.lichess;

import android.content.Intent;
import android.util.Log;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import jwtc.android.chess.R;
import jwtc.android.chess.activities.BaseActivity;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.lichess.models.Challenge;

/**
 * Shared base for the boardless Lichess screens (lobby, swiss). It binds {@link LichessService},
 * adopts the single service-owned {@link LichessApi}, and registers/unregisters itself as the
 * foreground api listener. The board-bearing game screen can't extend this (it needs {@code
 * ChessBoardActivity}), so it reuses the same {@link LichessSession} helper directly.
 *
 * <p>Subclasses receive the connected, authenticated api via {@link #onLichessApiConnected} and
 * override only the {@link LichessApi.LichessApiListener} callbacks they care about (the rest are
 * default no-ops on the interface).
 */
public abstract class LichessBaseActivity extends BaseActivity
        implements LichessApi.LichessApiListener, LichessSession.Callbacks {

    private static final String TAG = "LichessBaseActivity";

    protected final LichessSession session = new LichessSession(this);
    protected LichessApi lichessApi;
    private final LichessRetryDialog retryDialog = new LichessRetryDialog();
    private boolean lichessResumed;
    private final Map<String, AlertDialog> incomingDialogs = new HashMap<>();
    private final Set<String> dismissedIncoming = new HashSet<>();

    protected final boolean isLichessResumed() {
        return lichessResumed;
    }

    /** Adopts the api for a screen without a board, which only shows when no board is open. */
    protected final void registerWithoutBoard() {
        lichessApi.setApiListener(this);
        lichessApi.leaveBoard();
    }

    private void dismissIncomingDialogs() {
        for (AlertDialog dialog : new ArrayList<>(incomingDialogs.values())) {
            dialog.dismiss();
        }
        incomingDialogs.clear();
    }

    @Override
    public void onIncomingChallengeClosed(String id) {
        dismissedIncoming.remove(id);
        AlertDialog dialog = incomingDialogs.remove(id);
        if (dialog != null) {
            dialog.dismiss();
        }
    }

    @Override
    public void onChallengeCancelled(Challenge challenge) {
        onIncomingChallengeClosed(challenge.id);
    }

    @Override
    public void onChallengeDeclined(Challenge challenge) {
        onIncomingChallengeClosed(challenge.id);
    }

    @Override
    public void onChallengeReplyFailed(Challenge challenge, String error) {
        Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        // Ask again if Lichess says that the challenge still stands.
        dismissedIncoming.remove(challenge.id);
        if (lichessApi != null) {
            lichessApi.refreshIncomingChallenges();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!session.bind(this)) {
            Log.e(TAG, "Failed to bind LichessService");
            Toast.makeText(this, R.string.lichess_service_unavailable, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        lichessResumed = true;
        dismissedIncoming.clear();
        if (lichessApi != null) {
            resumeLichessApi();
        }
    }

    @Override
    protected void onPause() {
        lichessResumed = false;
        dismissIncomingDialogs();
        retryDialog.dismiss();
        if (lichessApi != null) {
            lichessApi.clearApiListener(this);
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        session.unbind(this);
        lichessApi = null;
    }

    @Override
    public void onLichessApiReady(LichessApi api) {
        lichessApi = api;
        if (lichessResumed) {
            resumeLichessApi();
        }
    }

    protected void resumeLichessApi() {
        registerWithoutBoard();
        if (lichessApi.getUser() != null) {
            onAuthenticate(lichessApi.getUser());
        } else {
            lichessApi.resume();
        }
    }

    @Override
    public void onAuthenticate(String user) {
        if (!lichessResumed) {
            return;
        }
        if (user != null && lichessApi != null) {
            onLichessApiConnected(lichessApi);
            lichessApi.event();
            lichessApi.refreshIncomingChallenges();
            openPendingGameStart();
        } else {
            // No session; the lobby owns login, so bail back to it.
            finish();
        }
    }

    @Override
    public void onAccountUnreachable() {
        if (!lichessResumed) {
            return;
        }
        retryDialog.show(
                this,
                getString(R.string.lichess_unreachable),
                () -> {
                    if (lichessApi != null) {
                        lichessApi.resume();
                    }
                },
                this::finish);
    }

    @Override
    public void onLichessApiLost() {
        if (lichessApi != null) {
            lichessApi.clearApiListener(this);
        }
        lichessApi = null;
        dismissIncomingDialogs();
    }

    /** The shared api is connected and authenticated. Subclasses load their data here. */
    protected void onLichessApiConnected(LichessApi api) {}

    @Override
    public void onGameInit() {
        openPendingGameStart();
    }

    protected final void openPendingGameStart() {
        if (lichessApi == null) {
            return;
        }
        LichessApi.PendingGameStart gameStart = lichessApi.consumePendingGameStart();
        if (gameStart == null) {
            return;
        }
        openGame(gameStart.gameId, gameStart.boardCompatible, gameStart.unplayableVariant);
    }

    /** Opens the board, or explains why this game can only be played on lichess.org. */
    protected final void openGame(
            String gameId, boolean boardCompatible, String unplayableVariant) {
        if (unplayableVariant != null) {
            onGameNotPlayable(
                    getString(R.string.lichess_game_variant_not_supported, unplayableVariant));
        } else if (!boardCompatible) {
            onGameNotPlayable(getString(R.string.lichess_game_not_board_compatible));
        } else {
            launchGame(gameId);
        }
    }

    protected final void launchGame(String gameId) {
        Intent intent = new Intent(this, LichessGameActivity.class);
        intent.putExtra(LichessGameActivity.EXTRA_GAME_ID, gameId);
        startActivity(intent);
    }

    protected void onGameNotPlayable(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override
    public void onChallenge(Challenge challenge) {
        if (!lichessResumed
                || lichessApi == null
                || incomingDialogs.containsKey(challenge.id)
                || dismissedIncoming.contains(challenge.id)
                || challenge.challenger == null
                || challenge.timeControl == null
                || challenge.variant == null) {
            return;
        }
        final LichessApi api = lichessApi;
        int minutes = challenge.timeControl.limit / 60;
        String message =
                challenge.challenger.name
                        + (challenge.challenger.rating > 0
                                ? " (" + challenge.challenger.rating + ")"
                                : "")
                        + "\n"
                        + getString(
                                R.string.lichess_challenge_dialog_message_variant,
                                challenge.variant.name)
                        + "\n"
                        + getString(
                                R.string.lichess_challenge_dialog_message_time_control,
                                challenge.timeControl.type)
                        + "\n"
                        + (challenge.timeControl.limit > 0
                                ? " " + minutes + "+" + challenge.timeControl.increment
                                : "")
                        + "\n"
                        + (challenge.rated
                                ? getString(R.string.lichess_challenge_dialog_message_rated)
                                : getString(R.string.lichess_challenge_dialog_message_unrated));

        AlertDialog dialog =
                new ChessAlertDialogBuilder(this)
                        .setMessage(message)
                        .setPositiveButton(
                                R.string.lichess_challenge_dialog_button_accept,
                                (ignored, which) -> {
                                    if (lichessResumed
                                            && lichessApi == api
                                            && api.isIncomingChallengePending(challenge.id)) {
                                        api.acceptChallenge(challenge);
                                    }
                                })
                        .setNegativeButton(
                                R.string.lichess_challenge_dialog_button_decline,
                                (ignored, which) -> {
                                    if (lichessResumed
                                            && lichessApi == api
                                            && api.isIncomingChallengePending(challenge.id)) {
                                        api.declineChallenge(challenge);
                                    }
                                })
                        .create();
        dialog.setOnDismissListener(
                ignored -> {
                    if (incomingDialogs.get(challenge.id) == dialog) {
                        incomingDialogs.remove(challenge.id);
                        if (lichessResumed
                                && lichessApi == api
                                && api.isIncomingChallengePending(challenge.id)) {
                            dismissedIncoming.add(challenge.id);
                        }
                    }
                });
        incomingDialogs.put(challenge.id, dialog);
        dialog.show();
    }
}
