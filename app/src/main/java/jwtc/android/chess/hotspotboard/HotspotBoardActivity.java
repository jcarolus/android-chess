package jwtc.android.chess.hotspotboard;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.util.ArrayList;
import java.util.EnumSet;
import jwtc.android.chess.R;
import jwtc.android.chess.activities.ChessBoardActivity;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.helpers.Clipboard;
import jwtc.android.chess.links.AppLink;
import jwtc.android.chess.links.LinkActivity;
import jwtc.android.chess.links.LinkSharing;
import jwtc.android.chess.moveintake.MoveIntake;
import jwtc.android.chess.play.MoveEntry;
import jwtc.android.chess.services.NetworkAddressHelper;
import jwtc.chess.Move;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;

public class HotspotBoardActivity extends ChessBoardActivity {
    private final Messenger messengerToService = new Messenger(new IncomingHandler());
    private final String TAG = "HotspotBoardActivity";
    private Messenger messengerFromService;
    private MaterialButtonToggleGroup colorToggleGroup;
    private MaterialButton buttonConnect, buttonDisconnect, buttonCopyIp, buttonShareInvitation;
    private AlertDialog connectionDialog;
    private AlertDialog newGameDialog;
    private LinearLayout layoutConnect;
    private LinearLayout layoutSessionSummary;
    private boolean isHost = true, isPlayAsWhite = true;
    private boolean isShareMode = false;
    private boolean isObserving = false;
    private boolean isListening = false;
    private boolean hasReceivedGameUpdate = false;
    private EnumSet<Variant> peerVariants = EnumSet.of(Variant.STANDARD);
    private int connectionMode = HotspotBoardService.CONNECTION_MODE_HOTSPOT;
    private MaterialButton buttonResign, buttonDraw, buttonNew;
    private LinearLayout layoutGameButtons, layoutNewGameButtons;
    private TextView textPlayer, textOpponent;
    private TextView textStatus, textSessionSummary, textViewLastMove;
    private ImageView imageBottomTurn, imageTopTurn, imageTurnWhite, imageTurnBlack;
    private final Handler statusHandler = new Handler(Looper.getMainLooper());
    private int overrideGameState = 0; // @TODO
    private boolean isServiceBound = false;
    private boolean hasActiveSession = false;
    private boolean isConnected = false;
    private Bundle pendingSavedState;
    private boolean restoringState;

    /** The board is rebuilt more often than its state changes; a result is shown only once. */
    private int lastBoardState;

    private String configuredName = "";
    private String configuredHostIp = "";
    private MoveEntry moveEntry;

    private ServiceConnection connection =
            new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder service) {
                    Log.d(TAG, "onServiceConnected");
                    messengerFromService = new Messenger(service);
                    isServiceBound = true;
                    // Send our messenger so service can talk to us
                    Message msg = Message.obtain(null, HotspotBoardService.MSG_ACTIVITY_CONNECTED);
                    msg.replyTo = messengerToService;
                    try {
                        messengerFromService.send(msg);
                        syncRestoredSessionUi();
                    } catch (RemoteException e) {
                        e.printStackTrace();
                    }
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    Log.d(TAG, "onServiceDisconnected");
                    messengerFromService = null;
                    isServiceBound = false;
                    updateMoveEntry();
                }
            };

    @Override
    public void onMoveApplied(int move) {
        super.onMoveApplied(move);
        if (!gameApi.hasPendingDuckMove()) {
            sendCompletedMove(move);
        }
    }

    @Override
    public void onDuckMoveApplied(int duckMove) {
        super.onDuckMoveApplied(duckMove);
        sendCompletedMove(gameApi.getMyMove());
    }

    private void sendCompletedMove(int move) {
        String description = getLastMoveDescription(false);
        updateLastMove(description);
        sendGameMessage(GameMessage.TYPE_MOVE, move, description);
    }

    @Override
    protected MoveIntake moveIntake() {
        HotspotBoardApi game = (HotspotBoardApi) gameApi;
        return new HotspotMoveIntake(
                game,
                canPlayMoves() && messengerFromService != null,
                game.isPlayingAsWhite() ? BoardConstants.WHITE : BoardConstants.BLACK);
    }

    private boolean canPlayMoves() {
        return isConnected
                && hasReceivedGameUpdate
                && overrideGameState == 0
                && !isObserving
                && !isShareMode;
    }

    private void updateMoveEntry() {
        if (isObserving || isShareMode) {
            moveEntry.update(null, null);
            return;
        }
        moveEntry.update(gameApi, gameApi.getCurrentNode());
    }

    public void startSession() {
        Log.d(TAG, "startSession called " + isHost);
        isObserving = false;
        hasActiveSession = true;
        isConnected = false;
        forgetOpponent();
        peerVariants = EnumSet.of(Variant.STANDARD);
        isListening = isHost;
        updateConnectedState(false);
        if (!isHost) {
            updateStatus(getString(R.string.hotspot_status_connecting));
        }
        try {
            if (messengerFromService != null) {
                Message startMsg = Message.obtain(null, HotspotBoardService.MSG_START_SESSION);
                Log.d(TAG, "startMsg " + (startMsg == null ? "null" : "object"));
                startMsg.arg1 = isHost ? 1 : 0; // boolean isHost
                Bundle sessionData = new Bundle();
                sessionData.putString("name", configuredName);
                sessionData.putInt(HotspotBoardService.KEY_CONNECTION_MODE, connectionMode);
                sessionData.putString(HotspotBoardService.KEY_HOST_IP, configuredHostIp);
                sessionData.putInt(
                        HotspotBoardService.KEY_HOST_MODE,
                        isShareMode
                                ? HotspotBoardService.HOST_MODE_SHARE
                                : HotspotBoardService.HOST_MODE_PLAY);
                startMsg.setData(sessionData);
                messengerFromService.send(startMsg);

            } else {
                Log.d(TAG, "messengerFromService is null");
            }
        } catch (RemoteException e) {
            Log.d(TAG, "startSession failed");
            e.printStackTrace();
        }
    }

    /** The next opponent starts without the name and the Game of the previous one. */
    private void forgetOpponent() {
        hasReceivedGameUpdate = false;
        ((HotspotBoardApi) gameApi).forgetOpponent();
        textOpponent.setText(R.string.lichess_create_challenge_player);
    }

    private void sendGameMessage(int type, int lastMove, String lastMovePgn) {
        if (messengerFromService == null) {
            return;
        }
        try {
            Variant variant = gameApi.variant();
            boolean playingAsWhite = ((HotspotBoardApi) gameApi).isPlayingAsWhite();
            GameMessage message =
                    new GameMessage(
                            type,
                            gameApi.getFEN(),
                            ((HotspotBoardApi) gameApi).getWhite(),
                            ((HotspotBoardApi) gameApi).getBlack(),
                            lastMove,
                            lastMovePgn,
                            variant == Variant.STANDARD ? null : variant,
                            isHost == playingAsWhite,
                            gameApi.exportFullPGN());
            Message msg = Message.obtain(null, HotspotBoardService.MSG_SEND_GAME_UPDATE);
            Bundle bundle = new Bundle();
            bundle.putString("data", message.toJsonString());
            msg.setData(bundle);
            messengerFromService.send(msg);
        } catch (Exception e) {
            Log.e(TAG, "sendGameMessage failed", e);
        }
    }

    private class IncomingHandler extends Handler {
        public IncomingHandler() {
            super(Looper.getMainLooper());
        }

        @Override
        public void handleMessage(Message msg) {
            if (msg.what == HotspotBoardService.MSG_SESSION_STATE) {
                restoreSessionState(msg.getData());
                showLinkedConnection();
            } else if (msg.what == HotspotBoardService.MSG_PEER_VARIANTS) {
                updatePeerVariants(msg.getData());
                if (newGameDialog != null && newGameDialog.isShowing()) {
                    newGameDialog.dismiss();
                    showNewGameDialog();
                }
            } else if (msg.what == HotspotBoardService.MSG_RECEIVED_GAME_UPDATE) {
                String data = msg.getData().getString("data");
                Log.d(TAG, "Received from service: " + data);
                // Update UI here
                if (data != null) {
                    try {

                        GameMessage message = GameMessage.fromJson(data);

                        if (!hasReceivedGameUpdate
                                && message.type != GameMessage.TYPE_SHARE_SNAPSHOT) {
                            hasReceivedGameUpdate = true;
                        }

                        if (message.type == GameMessage.TYPE_MOVE) {
                            overrideGameState = 0;
                            isObserving = false;
                        } else if (message.type == GameMessage.TYPE_SHARE_SNAPSHOT) {
                            isObserving = true;
                        }
                        if (message.type == GameMessage.TYPE_SHARE_SNAPSHOT
                                || message.type == GameMessage.TYPE_MOVE && message.lastMove == 0) {
                            textToSpeech.cancelRequestedSpeech();
                        }
                        ((HotspotBoardApi) gameApi).onGameUpdate(message, isHost);

                        switch (message.type) {
                            case GameMessage.TYPE_SHARE_SNAPSHOT:
                                clearLastMove();
                                isObserving = true;
                                updateObservingState(true);
                                break;
                            case GameMessage.TYPE_MOVE:
                                isObserving = false;
                                updateObservingState(false);
                                if (message.lastMove > 0) {
                                    moveToPositions.clear();
                                    highlightedPositions.clear();
                                    highlightedPositions.add(Move.getFrom(message.lastMove));
                                    highlightedPositions.add(Move.getTo(message.lastMove));
                                    updateSelectedSquares();

                                    // Loading a FEN resets engine move history, so use the
                                    // transmitted description.
                                    updateLastMove(message.lastMovePgn);
                                } else {
                                    clearLastMove();
                                }
                                buttonDraw.setEnabled(true);
                                break;
                            case GameMessage.TYPE_RESIGN:
                                if (((HotspotBoardApi) gameApi).isPlayingAsWhite()) {
                                    overrideGameState = BoardConstants.BLACK_RESIGNED;
                                } else {
                                    overrideGameState = BoardConstants.WHITE_RESIGNED;
                                }
                                showGameResult(
                                        getString(R.string.hotspot_result_victory),
                                        getString(
                                                R.string.hotspot_result_opponent_resigned,
                                                ((HotspotBoardApi) gameApi).getOpponentName()));
                                break;
                            case GameMessage.TYPE_DRAW_OFFER:
                                openConfirmDialog(
                                        getString(R.string.title_offers_draw),
                                        getString(R.string.lichess_challenge_dialog_button_accept),
                                        getString(R.string.lichess_challenge_dialog_button_decline),
                                        () -> {
                                            overrideGameState = BoardConstants.DRAW_AGREEMENT;
                                            sendGameMessage(GameMessage.TYPE_DRAW_ACCEPT, 0, "");
                                            showGameResult(
                                                    getString(R.string.hotspot_result_game_over),
                                                    getString(R.string.hotspot_result_draw));
                                        },
                                        () -> {
                                            sendGameMessage(GameMessage.TYPE_DRAW_DECLINE, 0, "");
                                        });
                                break;
                            case GameMessage.TYPE_DRAW_ACCEPT:
                                overrideGameState = BoardConstants.DRAW_AGREEMENT;
                                showGameResult(
                                        getString(R.string.hotspot_result_game_over),
                                        getString(R.string.hotspot_result_draw));
                                break;
                            case GameMessage.TYPE_DRAW_DECLINE:
                                updateStatus(getString(R.string.hotspot_status_draw_declined));
                                break;
                        }

                    } catch (Exception ex) {
                        Log.d(TAG, "Could not parse game message: " + ex.toString());
                    }
                }
            } else if (msg.what == HotspotBoardService.MSG_SOCKET_LISTENING) {
                dismissNewGameDialog();
                hasActiveSession = true;
                isConnected = false;
                isListening = true;
                forgetOpponent();
                peerVariants = EnumSet.of(Variant.STANDARD);
                updateConnectedState(false);
                updateStatus(
                        getString(
                                isShareMode
                                        ? R.string.hotspot_status_waiting_observer
                                        : R.string.hotspot_status_waiting));
            } else if (msg.what == HotspotBoardService.MSG_SOCKET_CONNECTED) {
                hasActiveSession = true;
                isConnected = true;
                isListening = false;
                updateConnectedState(true);

                updateStatus(
                        getString(
                                isHost
                                        ? (isShareMode
                                                ? R.string.hotspot_status_observer_connected_host
                                                : R.string.hotspot_status_opponent_connected_host)
                                        : R.string.hotspot_status_opponent_connected_client));
            } else if (msg.what == HotspotBoardService.MSG_SOCKET_DISCONNECTED
                    || msg.what == HotspotBoardService.MSG_HOSTING_FAILED) {
                dismissNewGameDialog();
                hasActiveSession = false;
                isConnected = false;
                isListening = false;
                isObserving = false;
                hasReceivedGameUpdate = false;
                peerVariants = EnumSet.of(Variant.STANDARD);
                updateObservingState(false);
                updateConnectedState(false);

                if (msg.what == HotspotBoardService.MSG_HOSTING_FAILED) {
                    // Stays visible, because the user has to do something about it.
                    showStatus(getString(R.string.hotspot_status_hosting_failed));
                } else {
                    updateStatus(getString(R.string.hotspot_status_disconnected));
                }
            }
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        Log.d(TAG, "onStart, call bindService");
        bindHotspotBoardService();
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(TAG, "onStop");
        // if game is on, opponent wins
        if (messengerFromService != null
                && ((HotspotBoardApi) gameApi).getOpponentName().length() > 0) {
            // This might not be sent if the service is already disconnected.
            // The opponent will see a socket disconnection message.
        }
        if (messengerFromService != null) {
            Message detach = Message.obtain(null, HotspotBoardService.MSG_ACTIVITY_DISCONNECTED);
            detach.replyTo = messengerToService;
            try {
                messengerFromService.send(detach);
            } catch (RemoteException e) {
                Log.w(TAG, "Could not detach activity", e);
            }
        }
        if (isServiceBound) {
            unbindService(connection);
            isServiceBound = false;
        }
        messengerFromService = null;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            getIntent().removeExtra(LinkActivity.EXTRA_HOST);
            String host = savedInstanceState.getString(LinkActivity.EXTRA_HOST);
            if (host != null) {
                getIntent().putExtra(LinkActivity.EXTRA_HOST, host);
            }
        }

        Log.d(TAG, "onCreate");
        SharedPreferences prefs = getPrefs();
        isHost = prefs.getBoolean("hostpotboardIsHost", true);
        isShareMode = prefs.getBoolean("hotspotboardShareMode", false);
        connectionMode =
                prefs.getInt(
                        "hotspotboardConnectionMode", HotspotBoardService.CONNECTION_MODE_HOTSPOT);
        configuredName = prefs.getString("hotspotboardName", "");
        configuredHostIp = prefs.getString("hotspotboardHostIp", "");
        gameApi = new HotspotBoardApi();
        pendingSavedState = savedInstanceState;
        HotspotBoardApi api = (HotspotBoardApi) gameApi;
        api.setMyName(configuredName);
        if (savedInstanceState != null) {
            api.restorePlayers(
                    configuredName,
                    savedInstanceState.getString("opponent", ""),
                    savedInstanceState.getBoolean("playingWhite", true));
            isObserving = savedInstanceState.getBoolean("observing");
            hasReceivedGameUpdate = savedInstanceState.getBoolean("receivedGame");
            overrideGameState = savedInstanceState.getInt("result");
        }
        setContentView(R.layout.hotspotboard);

        ActivityHelper.fixPaddings(this, findViewById(R.id.root_layout));

        // init shared views before aftercreate
        switchSound = findViewById(R.id.SwitchSound);
        switchMoveToSpeech = findViewById(R.id.SwitchSpeech);
        switchAccessibilityDrag = findViewById(R.id.SwitchAccessibilityDrag);

        afterCreate();
        moveEntry = new MoveEntry(this);
        View boardAreaLayout = findViewById(R.id.board_area);
        if (boardAreaLayout == null) {
            boardAreaLayout = findViewById(R.id.includeboard);
        }
        initBoardLayoutSizing(
                findViewById(R.id.root_layout),
                boardAreaLayout,
                findViewById(R.id.play_controls),
                findViewById(R.id.board_top),
                findViewById(R.id.play_board_bottom));

        colorToggleGroup = findViewById(R.id.colorToggleGroup);

        isPlayAsWhite =
                savedInstanceState == null || savedInstanceState.getBoolean("selectedWhite", true);
        colorToggleGroup.check(isPlayAsWhite ? R.id.buttonWhite : R.id.buttonBlack);
        colorToggleGroup.addOnButtonCheckedListener(
                (group, checkedId, isChecked) -> {
                    if (isChecked) {
                        isPlayAsWhite = checkedId == R.id.buttonWhite;
                    }
                });

        imageBottomTurn = findViewById(R.id.ImageBottomTurn);
        imageTopTurn = findViewById(R.id.ImageTopTurn);
        textPlayer = findViewById(R.id.TextPlayer);
        textOpponent = findViewById(R.id.TextOpponent);
        layoutConnect = findViewById(R.id.LayoutConnect);
        layoutSessionSummary = findViewById(R.id.LayoutSessionSummary);
        layoutGameButtons = findViewById(R.id.LayoutGameButtons);
        layoutNewGameButtons = findViewById(R.id.LayoutNewGame);
        buttonResign = findViewById(R.id.ButtonResign);
        buttonDraw = findViewById(R.id.ButtonDraw);
        buttonNew = findViewById(R.id.ButtonNew);
        buttonDisconnect = findViewById(R.id.ButtonDisconnect);
        buttonCopyIp = findViewById(R.id.ButtonCopyIp);
        buttonShareInvitation = findViewById(R.id.ButtonShareInvitation);
        buttonShareInvitation.setOnClickListener(
                v -> {
                    String ip = getCurrentLocalIp();
                    if (ip != null) {
                        LinkSharing.share(this, AppLink.join(ip));
                    } else {
                        doToast(getString(R.string.hotspot_local_ip_unavailable));
                    }
                });
        textStatus = findViewById(R.id.TextStatus);
        textSessionSummary = findViewById(R.id.TextSessionSummary);
        textViewLastMove = findViewById(R.id.TextViewLastMove);
        if (savedInstanceState != null) {
            textViewLastMove.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
            textViewLastMove.setText(savedInstanceState.getString("hotspotLastMove", ""));
        }
        textViewWhitePieces = findViewById(R.id.TextViewWhitePieces);
        textViewBlackPieces = findViewById(R.id.TextViewBlackPieces);

        // default rotation
        imageTurnWhite = imageBottomTurn;
        imageTurnBlack = imageTopTurn;

        buttonNew.setOnClickListener(v -> showNewGameDialog());

        buttonConnect = findViewById(R.id.ButtonConnect);
        buttonConnect.setOnClickListener(arg0 -> showConnectionDialog());
        buttonDisconnect.setOnClickListener(v -> stopSharing());
        buttonCopyIp.setOnClickListener(v -> copyLocalIp());

        buttonResign.setOnClickListener(
                v -> {
                    openConfirmDialog(
                            getString(R.string.lichess_confirm_resign),
                            getString(R.string.alert_yes),
                            getString(R.string.alert_no),
                            () -> {
                                sendGameMessage(GameMessage.TYPE_RESIGN, 0, "");
                                if (((HotspotBoardApi) gameApi).isPlayingAsWhite()) {
                                    overrideGameState = BoardConstants.WHITE_RESIGNED;
                                } else {
                                    overrideGameState = BoardConstants.BLACK_RESIGNED;
                                }
                                showGameResult(
                                        getString(R.string.hotspot_result_defeat),
                                        getString(R.string.hotspot_result_you_resigned));
                            },
                            null);
                });

        buttonDraw.setOnClickListener(
                v -> {
                    sendGameMessage(GameMessage.TYPE_DRAW_OFFER, 0, "");
                    updateStatus(getString(R.string.hotspot_status_draw_sent));
                    buttonDraw.setEnabled(false);
                });

        refreshConnectionControls();
        refreshRestoredBoard();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(
                LinkActivity.EXTRA_HOST, getIntent().getStringExtra(LinkActivity.EXTRA_HOST));
        outState.putString("hotspotLastMove", textViewLastMove.getText().toString());
        outState.putString("hotspotPosition", gameApi.getFEN());
        outState.putString("hotspotVariant", gameApi.variant().name());
        outState.putString("hotspotPgn", gameApi.exportFullPGN());
        HotspotBoardApi api = (HotspotBoardApi) gameApi;
        outState.putString("opponent", api.getOpponentName());
        outState.putBoolean("playingWhite", api.isPlayingAsWhite());
        outState.putBoolean("selectedWhite", isPlayAsWhite);
        outState.putBoolean("observing", isObserving);
        outState.putBoolean("receivedGame", hasReceivedGameUpdate);
        outState.putInt("result", overrideGameState);
    }

    @Override
    public void onResume() {
        super.onResume();

        Log.d(TAG, "messengerFromService " + (messengerFromService == null));

        SharedPreferences prefs = getPrefs();
        configuredName = prefs.getString("hotspotboardName", configuredName);
        configuredHostIp = prefs.getString("hotspotboardHostIp", configuredHostIp);
        syncRestoredSessionUi();
        refreshRestoredBoard();
        showLinkedConnection();
    }

    @Override
    protected void onPause() {
        moveEntry.reset();
        SharedPreferences.Editor editor = this.getPrefs().edit();

        editor.putString("hotspotboardName", configuredName);
        editor.putString("hotspotboardHostIp", configuredHostIp);
        editor.putBoolean("hostpotboardIsHost", isHost);
        editor.putBoolean("hotspotboardShareMode", isShareMode);
        editor.putInt("hotspotboardConnectionMode", connectionMode);

        editor.commit();

        super.onPause();
    }

    private void updatePeerVariants(Bundle state) {
        peerVariants = EnumSet.of(Variant.STANDARD);
        ArrayList<String> variants =
                state.getStringArrayList(HotspotBoardService.KEY_PEER_VARIANTS);
        if (variants != null) {
            for (String variant : variants) {
                peerVariants.add(Variant.valueOf(variant));
            }
        }
    }

    private void showNewGameDialog() {
        ArrayList<Variant> choices = new ArrayList<>(peerVariants);
        CharSequence[] labels = new CharSequence[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            labels[i] = getString(variantLabel(choices.get(i)));
        }
        newGameDialog =
                new ChessAlertDialogBuilder(this)
                        .setTitle(R.string.menu_new)
                        .setItems(labels, (dialog, which) -> newGame(choices.get(which)))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
    }

    private void dismissNewGameDialog() {
        if (newGameDialog != null) {
            newGameDialog.dismiss();
            newGameDialog = null;
        }
    }

    private static int variantLabel(Variant variant) {
        switch (variant) {
            case CHESS_960:
                return R.string.new_game_variant_chess960;
            case DUCK:
                return R.string.new_game_variant_duck;
            case KING_OF_THE_HILL:
                return R.string.new_game_variant_king_of_the_hill;
            default:
                return R.string.new_game_variant_standard;
        }
    }

    private void newGame(Variant variant) {
        if (!isConnected || !isHost || isShareMode || !peerVariants.contains(variant)) {
            return;
        }
        clearLastMove();
        hasReceivedGameUpdate = true;
        overrideGameState = 0;
        ((HotspotBoardApi) gameApi).setPlayingAsWhite(isPlayAsWhite);
        gameApi.newGame(variant);
        sendGameMessage(GameMessage.TYPE_MOVE, 0, "");

        rebuildBoard();
        updateNewGameButtonVisibility(false);
        updateGameButtonsVisibility(true);
    }

    private void clearLastMove() {
        textViewLastMove.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        textViewLastMove.setText("");
    }

    private void updateLastMove(String description) {
        updateLastMove(description, true);
    }

    private void updateLastMove(String description, boolean announce) {
        if (description == null || description.isEmpty()) {
            clearLastMove();
            return;
        }

        String message = description;
        if (!gameApi.isEnded()) {
            message =
                    getString(
                            gameApi.getTurn() == BoardConstants.BLACK
                                    ? R.string.last_white_move_description
                                    : R.string.last_black_move_description,
                            description);
        }
        final int state = chessStateToR(gameApi.getState());
        if (state != R.string.state_play
                && state != R.string.state_mate
                && state != R.string.state_check) {
            message += ". " + getString(state);
        }
        if (announce) {
            updateTextViewOrSpeech(textViewLastMove, message, protectLastMoveSpeech);
        } else {
            textViewLastMove.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
            textViewLastMove.setText(message);
        }
    }

    private void updateStatus(String status) {
        showStatus(status);
        statusHandler.postDelayed(() -> textStatus.setVisibility(View.INVISIBLE), 3000);
    }

    /** Announces a new message once, after the speech about the moves. */
    private void showStatus(String status) {
        statusHandler.removeCallbacksAndMessages(null);
        if (textStatus.getVisibility() == View.VISIBLE
                && status.contentEquals(textStatus.getText())) {
            return;
        }
        textStatus.setAccessibilityLiveRegion(
                textToSpeech.isEnabled()
                        ? View.ACCESSIBILITY_LIVE_REGION_NONE
                        : View.ACCESSIBILITY_LIVE_REGION_POLITE);
        textStatus.setVisibility(View.VISIBLE);
        textStatus.setText(status);
        textToSpeech.queueSpeech(status);
    }

    private void updateConnectedState(boolean isConnected) {
        updateMoveEntry();
        boolean effectiveListening = isListeningSessionRestored();
        boolean effectiveConnected =
                isConnected
                        || this.isConnected
                        || isShareHostSessionRestored()
                        || isObservingSessionRestored();
        boolean showSessionSummary = hasActiveSession || effectiveConnected || effectiveListening;
        layoutConnect.setVisibility(showSessionSummary ? View.GONE : View.VISIBLE);
        layoutSessionSummary.setVisibility(showSessionSummary ? View.VISIBLE : View.GONE);
        updateSessionSummary(showSessionSummary);

        updateNewGameButtonVisibility(
                effectiveConnected
                        && (!hasReceivedGameUpdate || overrideGameState != 0 || gameApi.isEnded()));

        if (!effectiveConnected) {
            textOpponent.setText(R.string.lichess_create_challenge_player);
            updateGameButtonsVisibility(false);
        }
    }

    private void updateNewGameButtonVisibility(boolean isVisible) {
        layoutNewGameButtons.setVisibility(
                isHost && !isShareMode && isVisible ? View.VISIBLE : View.GONE);
    }

    private void updateGameButtonsVisibility(boolean isVisible) {
        layoutGameButtons.setVisibility(isVisible ? View.VISIBLE : View.GONE);
    }

    private void refreshConnectionControls() {
        updateConnectedState(false);
        updateObservingState(false);
    }

    private void updateSessionSummary(boolean showSessionSummary) {
        if (!showSessionSummary) {
            textSessionSummary.setText("");
            buttonCopyIp.setVisibility(View.GONE);
            return;
        }

        StringBuilder summary = new StringBuilder();
        appendSummaryPart(
                summary,
                isHost ? getString(R.string.hotspot_host) : getString(R.string.hotspot_client));
        if (isHost && isShareMode) {
            appendSummaryPart(summary, getString(R.string.hotspot_share));
        }
        appendSummaryPart(
                summary,
                connectionMode == HotspotBoardService.CONNECTION_MODE_LOCAL_WIFI
                        ? getString(R.string.hotspot_mode_local_wifi)
                        : getString(R.string.hotspot_mode_hotspot));
        appendSummaryPart(summary, getConfiguredPlayerName());

        String localIp = getCurrentLocalIp();
        boolean showCopyIp =
                isHost
                        && connectionMode == HotspotBoardService.CONNECTION_MODE_LOCAL_WIFI
                        && localIp != null;
        if (showCopyIp) {
            appendSummaryPart(summary, localIp);
        }

        textSessionSummary.setText(summary.toString());
        buttonCopyIp.setVisibility(showCopyIp ? View.VISIBLE : View.GONE);
        buttonShareInvitation.setVisibility(isHost && localIp != null ? View.VISIBLE : View.GONE);
    }

    private void appendSummaryPart(StringBuilder summary, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        if (summary.length() > 0) {
            summary.append(" \u2022 ");
        }
        summary.append(value.trim());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (connectionDialog != null) {
            connectionDialog.dismiss();
            // The dismiss listener runs later and only cleans up after its own link.
            connectionDialog = null;
        }
        setIntent(intent);
        showLinkedConnection();
    }

    private void showLinkedConnection() {
        if (isServiceBound
                && connectionDialog == null
                && getIntent().hasExtra(LinkActivity.EXTRA_HOST)) {
            showConnectionDialog();
        }
    }

    private void showConnectionDialog() {
        final String invitedHost = getIntent().getStringExtra(LinkActivity.EXTRA_HOST);
        View dialogView =
                LayoutInflater.from(this).inflate(R.layout.hotspotboard_connection_dialog, null);
        SwitchMaterial dialogSwitchHost = dialogView.findViewById(R.id.SwitchHost);
        SwitchMaterial dialogSwitchShare = dialogView.findViewById(R.id.SwitchShare);
        MaterialButtonToggleGroup dialogNetworkToggleGroup =
                dialogView.findViewById(R.id.networkToggleGroup);
        TextView dialogConnectionHelp = dialogView.findViewById(R.id.TextConnectionHelp);
        TextView dialogLocalIp = dialogView.findViewById(R.id.TextLocalIp);
        TextInputLayout inputName = dialogView.findViewById(R.id.InputName);
        TextInputLayout inputHostIp = dialogView.findViewById(R.id.InputHostIp);
        TextInputEditText dialogEditName = dialogView.findViewById(R.id.EditName);
        TextInputEditText dialogEditHostIp = dialogView.findViewById(R.id.EditHostIp);

        dialogSwitchHost.setChecked(invitedHost == null && isHost);
        dialogSwitchShare.setChecked(isShareMode);
        dialogEditName.setText(configuredName);
        dialogEditHostIp.setText(invitedHost == null ? configuredHostIp : invitedHost);
        dialogNetworkToggleGroup.check(
                invitedHost != null
                                || connectionMode == HotspotBoardService.CONNECTION_MODE_LOCAL_WIFI
                        ? R.id.buttonModeLocalWifi
                        : R.id.buttonModeHotspot);

        final AlertDialog[] dialogHolder = new AlertDialog[1];
        Runnable syncDialogControls =
                () -> {
                    boolean dialogIsHost = dialogSwitchHost.isChecked();
                    boolean dialogIsShareMode = dialogIsHost && dialogSwitchShare.isChecked();
                    int dialogConnectionMode =
                            dialogNetworkToggleGroup.getCheckedButtonId()
                                            == R.id.buttonModeLocalWifi
                                    ? HotspotBoardService.CONNECTION_MODE_LOCAL_WIFI
                                    : HotspotBoardService.CONNECTION_MODE_HOTSPOT;

                    dialogSwitchShare.setVisibility(dialogIsHost ? View.VISIBLE : View.GONE);

                    if (dialogConnectionMode == HotspotBoardService.CONNECTION_MODE_LOCAL_WIFI) {
                        dialogConnectionHelp.setText(
                                dialogIsHost
                                        ? (dialogIsShareMode
                                                ? R.string.hotspot_local_wifi_share_host_help
                                                : R.string.hotspot_local_wifi_host_help)
                                        : R.string.hotspot_local_wifi_client_help);
                    } else {
                        dialogConnectionHelp.setText(
                                dialogIsHost
                                        ? (dialogIsShareMode
                                                ? R.string.hotspot_share_host_help
                                                : R.string.hotspot_host_help)
                                        : R.string.hotspot_client_help);
                    }

                    boolean showLocalIp =
                            dialogIsHost
                                    && dialogConnectionMode
                                            == HotspotBoardService.CONNECTION_MODE_LOCAL_WIFI;
                    dialogLocalIp.setVisibility(showLocalIp ? View.VISIBLE : View.GONE);
                    if (showLocalIp) {
                        String localIp = getCurrentLocalIp();
                        dialogLocalIp.setText(
                                localIp == null
                                        ? getString(R.string.hotspot_local_ip_unavailable)
                                        : getString(R.string.hotspot_local_ip_value, localIp));
                    }

                    inputHostIp.setVisibility(
                            !dialogIsHost
                                            && dialogConnectionMode
                                                    == HotspotBoardService
                                                            .CONNECTION_MODE_LOCAL_WIFI
                                    ? View.VISIBLE
                                    : View.GONE);

                    AlertDialog alertDialog = dialogHolder[0];
                    if (alertDialog != null) {
                        alertDialog
                                .getButton(AlertDialog.BUTTON_POSITIVE)
                                .setText(
                                        dialogIsHost
                                                ? R.string.hotspot_start_hosting
                                                : R.string.hotspot_connect);
                    }
                };

        dialogSwitchHost.setOnCheckedChangeListener(
                (buttonView, isChecked) -> syncDialogControls.run());
        dialogSwitchShare.setOnCheckedChangeListener(
                (buttonView, isChecked) -> syncDialogControls.run());
        dialogNetworkToggleGroup.addOnButtonCheckedListener(
                (group, checkedId, isChecked) -> {
                    if (isChecked) {
                        syncDialogControls.run();
                    }
                });

        AlertDialog dialog =
                new ChessAlertDialogBuilder(this)
                        .setTitle(R.string.hotspot_connection_settings)
                        .setView(dialogView)
                        .setNegativeButton(R.string.button_cancel, null)
                        .setPositiveButton(
                                isHost ? R.string.hotspot_start_hosting : R.string.hotspot_connect,
                                null)
                        .show();
        connectionDialog = dialog;
        final Intent linkIntent = getIntent();
        dialog.setOnDismissListener(
                d -> {
                    if (!isChangingConfigurations()) {
                        linkIntent.removeExtra(LinkActivity.EXTRA_HOST);
                    }
                    if (connectionDialog == dialog) {
                        connectionDialog = null;
                    }
                });
        dialogHolder[0] = dialog;
        syncDialogControls.run();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                        v -> {
                            inputName.setError(null);
                            inputHostIp.setError(null);

                            String name = getTextValue(dialogEditName);
                            boolean dialogIsHost = dialogSwitchHost.isChecked();
                            int dialogConnectionMode =
                                    dialogNetworkToggleGroup.getCheckedButtonId()
                                                    == R.id.buttonModeLocalWifi
                                            ? HotspotBoardService.CONNECTION_MODE_LOCAL_WIFI
                                            : HotspotBoardService.CONNECTION_MODE_HOTSPOT;
                            String hostIp = getTextValue(dialogEditHostIp);

                            boolean hasError = false;
                            if (name.isEmpty()) {
                                inputName.setError(
                                        getString(R.string.hotspot_status_name_required));
                                hasError = true;
                            }
                            if (!dialogIsHost
                                    && dialogConnectionMode
                                            == HotspotBoardService.CONNECTION_MODE_LOCAL_WIFI
                                    && hostIp.isEmpty()) {
                                inputHostIp.setError(
                                        getString(R.string.hotspot_status_host_ip_required));
                                hasError = true;
                            }
                            if (hasError) {
                                return;
                            }

                            configuredName = name;
                            configuredHostIp = hostIp;
                            isHost = dialogIsHost;
                            isShareMode = dialogIsHost && dialogSwitchShare.isChecked();
                            connectionMode = dialogConnectionMode;

                            ((HotspotBoardApi) gameApi).setMyName(configuredName);
                            textPlayer.setText(configuredName);
                            dialog.dismiss();
                            refreshConnectionControls();
                            startSession();
                        });
    }

    private String getTextValue(TextInputEditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }

    private String getConfiguredPlayerName() {
        String currentName = ((HotspotBoardApi) gameApi).getMyName();
        return currentName == null || currentName.trim().isEmpty()
                ? configuredName
                : currentName.trim();
    }

    private String getCurrentLocalIp() {
        return NetworkAddressHelper.getLikelyWifiIpv4Address(this);
    }

    private void copyLocalIp() {
        String localIp = getCurrentLocalIp();
        if (localIp == null) {
            return;
        }
        Clipboard.stringToClipboard(this, localIp, getString(R.string.hotspot_copy_ip_success));
        doToast(getString(R.string.hotspot_copy_ip_success));
    }

    private void updateObservingState(boolean observing) {
        updateMoveEntry();
        boolean effectiveObserving = observing || isObservingSessionRestored();
        if (effectiveObserving) {
            showStatus(getString(R.string.hotspot_status_observing));
            updateGameButtonsVisibility(false);
            updateNewGameButtonVisibility(false);
        } else if (textStatus.getVisibility() == View.VISIBLE
                && getString(R.string.hotspot_status_observing)
                        .contentEquals(textStatus.getText())) {
            textStatus.setVisibility(View.INVISIBLE);
        }
    }

    private void bindHotspotBoardService() {
        if (isServiceBound) {
            return;
        }

        Intent serviceIntent = new Intent(this, HotspotBoardService.class);
        startService(serviceIntent);
        isServiceBound = bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE);
    }

    private void restoreSessionState(Bundle state) {
        updatePeerVariants(state);
        isConnected = state.getBoolean("connected");
        isListening = state.getBoolean("listening");
        hasActiveSession = isConnected || isListening;
        isObserving = hasActiveSession && state.getBoolean("observing");
        if (hasActiveSession) {
            isHost = state.getBoolean("host");
            isShareMode = state.getBoolean("share");
            configuredName = state.getString("name", configuredName);
            configuredHostIp = state.getString(HotspotBoardService.KEY_HOST_IP, "");
            connectionMode = state.getInt(HotspotBoardService.KEY_CONNECTION_MODE);
        }
        HotspotBoardApi api = (HotspotBoardApi) gameApi;
        api.setMyName(configuredName);
        String position = state.getString("position");
        if (position != null) {
            try {
                GameMessage message = GameMessage.fromJson(position);
                hasReceivedGameUpdate = message.type != GameMessage.TYPE_SHARE_SNAPSHOT;
                overrideGameState = state.getInt("result");
                restoringState = true;
                try {
                    api.onGameUpdate(message, isHost);
                } finally {
                    restoringState = false;
                }
                highlightedPositions.clear();
                if (message.lastMove != 0) {
                    highlightedPositions.add(Move.getFrom(message.lastMove));
                    highlightedPositions.add(Move.getTo(message.lastMove));
                }
                updateSelectedSquares();
                updateLastMove(message.lastMovePgn, false);
            } catch (org.json.JSONException e) {
                Log.w(TAG, "Cannot restore game", e);
            }
        }
        if (position == null && hasActiveSession) {
            // The opponent can have left, and another one joined, while this screen was hidden.
            forgetOpponent();
        }
        if (position == null && !hasActiveSession && pendingSavedState != null) {
            String fen = pendingSavedState.getString("hotspotPosition");
            if (fen != null) {
                restoringState = true;
                try {
                    String variant = pendingSavedState.getString("hotspotVariant");
                    api.restorePosition(
                            fen,
                            variant == null ? null : Variant.valueOf(variant),
                            pendingSavedState.getString("hotspotPgn"));
                } finally {
                    restoringState = false;
                }
            }
        }
        pendingSavedState = null;
        syncRestoredSessionUi();
        refreshRestoredBoard();
    }

    private void refreshRestoredBoard() {
        restoringState = true;
        try {
            rebuildBoard();
            updatePieceDescriptions();
        } finally {
            restoringState = false;
        }
    }

    private void syncRestoredSessionUi() {
        if (isConnected && !isObserving && !isShareMode) {
            updateConnectedState(true);
            updateObservingState(false);
            updateGameButtonsVisibility(
                    hasReceivedGameUpdate && overrideGameState == 0 && !gameApi.isEnded());
            return;
        }
        if (isShareHostSessionRestored()) {
            updateConnectedState(true);
            updateObservingState(false);
            return;
        }

        if (isListeningSessionRestored()) {
            updateConnectedState(false);
            updateObservingState(false);
            return;
        }

        if (isObservingSessionRestored()) {
            updateConnectedState(true);
            updateObservingState(true);
            return;
        }

        updateConnectedState(false);
        updateObservingState(false);
        updateGameButtonsVisibility(false);
    }

    private boolean isShareHostSessionRestored() {
        return hasActiveSession && !isListening && isHost && isShareMode;
    }

    private boolean isListeningSessionRestored() {
        return hasActiveSession && isListening && isHost;
    }

    private boolean isObservingSessionRestored() {
        return !isHost && isObserving;
    }

    private void stopSharing() {
        isConnected = false;
        hasActiveSession = false;
        isListening = false;
        isObserving = false;
        try {
            if (messengerFromService != null) {
                messengerFromService.send(
                        Message.obtain(null, HotspotBoardService.MSG_STOP_SESSION));
            }
        } catch (RemoteException e) {
            Log.e(TAG, "stopSharing failed", e);
        }
        updateObservingState(false);
        updateConnectedState(false);
    }

    protected void updateTurnSwitchers() {
        final int currentTurn = gameApi.getTurn();
        showTurn(imageTurnWhite, BoardConstants.WHITE, currentTurn == BoardConstants.WHITE);
        showTurn(imageTurnBlack, BoardConstants.BLACK, currentTurn == BoardConstants.BLACK);
    }

    private void showGameResult(String title, String message) {
        updateMoveEntry();
        if (isFinishing() || isDestroyed()) {
            return;
        }

        new ChessAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(
                        android.R.string.ok,
                        (dialog, which) -> {
                            updateGameButtonsVisibility(false);
                            updateNewGameButtonVisibility(true);
                        })
                .setCancelable(false)
                .setIcon(android.R.drawable.ic_dialog_info)
                .show();
    }

    @Override
    public void rebuildBoard() {
        super.rebuildBoard();
        updateMoveEntry();

        final int state = gameApi.getState();
        int turn = gameApi.getTurn();
        boolean amIWhite = ((HotspotBoardApi) gameApi).isPlayingAsWhite();
        chessBoardView.setRotated(!amIWhite);

        imageTurnWhite = !amIWhite ? imageTopTurn : imageBottomTurn;
        imageTurnBlack = !amIWhite ? imageBottomTurn : imageTopTurn;

        updateTurnSwitchers();

        if (((HotspotBoardApi) gameApi).getOpponentName().length() > 0) {
            textPlayer.setText(((HotspotBoardApi) gameApi).getMyName());
            textOpponent.setText(((HotspotBoardApi) gameApi).getOpponentName());
        }

        if (!isObserving && !isShareMode && hasReceivedGameUpdate) {
            boolean showResult = !restoringState && state != lastBoardState;
            if (!gameApi.hasPendingDuckMove()) {
                lastBoardState = state;
            }
            if (showResult
                    && !gameApi.hasPendingDuckMove()
                    && (state == BoardConstants.MATE
                            || state == BoardConstants.HILL_WIN
                            || state == BoardConstants.DUCK_STALEMATE_WIN)) {
                boolean won = (turn == BoardConstants.WHITE) == amIWhite;
                if (state != BoardConstants.DUCK_STALEMATE_WIN) {
                    won = !won;
                }
                int reason =
                        state == BoardConstants.MATE && gameApi.variant() != Variant.DUCK
                                ? (won
                                        ? R.string.hotspot_result_mate_won
                                        : R.string.hotspot_result_mate_lost)
                                : chessStateToR(state);
                showGameResult(
                        getString(
                                won
                                        ? R.string.hotspot_result_victory
                                        : R.string.hotspot_result_defeat),
                        getString(reason));
            } else if (showResult && state == BoardConstants.STALEMATE) {
                showGameResult(
                        getString(R.string.hotspot_result_game_over),
                        getString(R.string.hotspot_result_stalemate));
            } else if (showResult && state == BoardConstants.DRAW_REPEAT) {
                showGameResult(
                        getString(R.string.hotspot_result_game_over),
                        getString(R.string.hotspot_result_repetition));
            } else if (showResult && state == BoardConstants.DRAW_50) {
                showGameResult(
                        getString(R.string.hotspot_result_game_over),
                        getString(R.string.hotspot_result_fifty_moves));
            } else if (showResult && state == BoardConstants.DRAW_MATERIAL) {
                showGameResult(
                        getString(R.string.hotspot_result_game_over),
                        getString(R.string.hotspot_result_insufficient_material));
            }

            updateGameButtonsVisibility(
                    isConnected
                            && overrideGameState == 0
                            && !gameApi.hasPendingDuckMove()
                            && (state == BoardConstants.PLAY || state == BoardConstants.CHECK));
        } else {
            updateGameButtonsVisibility(false);
        }
    }
}
