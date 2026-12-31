package jwtc.android.chess.lichess;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import jwtc.android.chess.constants.Piece;
import jwtc.android.chess.lichess.models.Challenge;
import jwtc.android.chess.lichess.models.Game;
import jwtc.android.chess.lichess.models.GameFull;
import jwtc.android.chess.lichess.models.GameState;
import jwtc.android.chess.lichess.models.LichessVariant;
import jwtc.android.chess.lichess.models.PuzzleAndGame;
import jwtc.android.chess.lichess.models.PuzzleBatchSelectResponse;
import jwtc.android.chess.lichess.models.PuzzleBatchSolveRequest;
import jwtc.android.chess.lichess.models.PuzzleBatchSolveResponse;
import jwtc.android.chess.lichess.models.PuzzleBatchSolveRound;
import jwtc.android.chess.lichess.models.PuzzleGlicko;
import jwtc.android.chess.lichess.models.SwissStanding;
import jwtc.android.chess.lichess.models.SwissTournament;
import jwtc.android.chess.lichess.models.Team;
import jwtc.android.chess.lichess.models.TeamPaginator;
import jwtc.android.chess.moveintake.MoveCandidate;
import jwtc.android.chess.services.GameApi;
import jwtc.chess.LegalMove;
import jwtc.chess.Move;
import jwtc.chess.Pos;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;

public class LichessApi extends GameApi {
    private static final String TAG = "LichessApi";

    /** Longer than {@link Auth#MOVE_REQUEST_TIMEOUT_MS}, so the request has ended when it fires. */
    private static final long MOVE_CONFIRMATION_TIMEOUT_MS = 15000;

    private final Handler moveSubmissionHandler = new Handler(Looper.getMainLooper());
    private Object moveSubmission;
    private LichessGameStateSnapshot submittedPosition;
    private boolean resyncingMove;
    private final PremoveQueue premoves = new PremoveQueue();
    private boolean showPremoves;
    private String preparedPremove;
    private boolean processingGameUpdate;
    private boolean cancelledPremoves;

    public static final String PREF_ALLOW_TAKEBACKS = "lichess_allow_takebacks";
    private boolean allowTakebacks;
    private Object takebackRequest;
    private String declinedTakeback;
    private final TakebackResponseTracker takebackResponseTracker = new TakebackResponseTracker();

    public void setAllowTakebacks(boolean allow) {
        allowTakebacks = allow;
        if (!allow) {
            takebackResponseTracker.reset();
        }
        handleDisabledTakebacks();
    }

    TakebackState takebackState() {
        return TakebackState.from(ongoingGameFull, getMyTurn(), allowTakebacks);
    }

    boolean isTakebackRequestPending() {
        return takebackRequest != null;
    }

    boolean isTakebackDeclined() {
        return takebackResponseTracker.isDeclined();
    }

    boolean isTakebackAccepted() {
        return takebackResponseTracker.isAccepted();
    }

    public void takeback(boolean accept) {
        TakebackState state = takebackState();
        if (!allowTakebacks
                || getViewMode() != VIEW_PLAY
                || isMoveSubmissionPending()
                || gameConnectionLost
                || takebackRequest != null
                || (accept ? !state.canRequest && !state.opponentOffer : !state.opponentOffer)) {
            return;
        }
        sendTakeback(accept, true);
    }

    private void handleDisabledTakebacks() {
        if (ongoingGameFull == null || !isOngoingGameInProgress()) {
            declinedTakeback = null;
            return;
        }
        if (gameConnectionLost) {
            // The offer may be gone by now; the update after reconnecting tells.
            return;
        }
        boolean opponentOffer =
                getMyTurn() == BoardConstants.WHITE
                        ? ongoingGameFull.state.btakeback
                        : ongoingGameFull.state.wtakeback;
        if (!opponentOffer) {
            declinedTakeback = null;
        } else if (!allowTakebacks && takebackRequest == null) {
            String offer = ongoingGameFull.id + ":" + ongoingGameFull.state.moves;
            if (!offer.equals(declinedTakeback)) {
                declinedTakeback = offer;
                sendTakeback(false, false);
            }
        }
    }

    private void sendTakeback(boolean accept, boolean reportError) {
        final String gameId = ongoingGameFull.id;
        final Object request = new Object();
        takebackResponseTracker.clearResponse();
        takebackRequest = request;
        if (apiListener != null) {
            apiListener.onTakebackChanged();
        }
        auth.takeback(
                gameId,
                accept,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    private void complete(boolean failed) {
                        if (takebackRequest != request) {
                            return;
                        }
                        takebackRequest = null;
                        if (!gameId.equals(getOngoingGameId())) {
                            return;
                        }
                        if (apiListener != null) {
                            apiListener.onTakebackChanged();
                            if (failed && reportError && allowTakebacks) {
                                apiListener.onTakebackFailed();
                            }
                        }
                        handleDisabledTakebacks();
                    }

                    @Override
                    public void onSuccess(JsonObject result) {
                        complete(false);
                    }

                    @Override
                    public void onError(JsonObject error) {
                        Log.d(TAG, "Takeback failed " + error);
                        complete(true);
                    }
                });
    }

    private void reportPremovesCancelled() {
        if (processingGameUpdate) {
            cancelledPremoves = true;
        } else if (apiListener != null) {
            apiListener.onPremovesCancelled();
        }
    }

    public int premoveCount() {
        return premoves.count();
    }

    public boolean hasPremoves() {
        return premoves.hasAny();
    }

    public boolean isCollectingPremoves() {
        return getViewMode() == VIEW_PLAY
                && isOngoingGameInProgress()
                && !gameConnectionLost
                && !hasMovePreview()
                && !resyncingMove
                && (!isMoveSubmissionPending() || (premoves.hasAny() && showPremoves))
                && (getTurn() != getMyTurn() || premoves.hasAny() || isMoveSubmissionPending());
    }

    public List<LegalMove> premoveEntryMoves() {
        return PremoveRules.moves(getDisplayedPosition().getFEN(), variant(), getMyTurn());
    }

    PremoveRules.Choice premoveChoice(MoveCandidate candidate) {
        return PremoveRules.choose(
                getDisplayedPosition().getFEN(), variant(), getMyTurn(), candidate);
    }

    boolean appendPremove(MoveCandidate candidate) {
        if (!isCollectingPremoves()
                || !premoves.append(currentGameSnapshot(), premoveChoice(candidate).intent)) {
            return false;
        }
        showPremoves = true;
        refreshPremovePosition();
        return true;
    }

    public void cancelPremoves() {
        premoves.cancel();
        preparedPremove = null;
        showPremoves = false;
        refreshPremovePosition();
    }

    private void discardPremoves() {
        premoves.clear();
        preparedPremove = null;
        showPremoves = false;
        refreshPremovePosition();
    }

    private void refreshPremovePosition() {
        String fen = premoves.hasAny() && showPremoves ? premoves.project(getFEN()) : null;
        if (fen == null && premoves.hasAny() && showPremoves) {
            premoves.clear();
            preparedPremove = null;
            showPremoves = false;
            reportPremovesCancelled();
        }
        PremoveRules.Intent last = premoves.last();
        showPremovePosition(fen, last == null ? 0 : last.packed, last == null ? "" : last.san);
        if (apiListener != null) {
            apiListener.onPremovesChanged();
        }
    }

    /** Full legality is consulted only when the head can actually be played. */
    LegalMove preparePremove() {
        if (!premoves.hasAny()
                || premoves.inFlight()
                || isMoveSubmissionPending()
                || hasMovePreview()
                || !isOngoingGameInProgress()
                || getTurn() != getMyTurn()) {
            return null;
        }
        LegalMove move =
                premoves.sourceMatches(getFEN())
                        ? LichessGameMoveIntake.resolvePreviewMove(
                                legalMoves(), variant(), premoves.head().candidate)
                        : null;
        if (move == null) {
            discardPremoves();
            reportPremovesCancelled();
            return null;
        }
        preparedPremove = move.coordinate;
        return move;
    }

    public boolean isMoveSubmissionPending() {
        return moveSubmission != null;
    }

    LichessGameStateSnapshot currentGameSnapshot() {
        return ongoingGameFull == null ? null : LichessGameStateSnapshot.from(ongoingGameFull);
    }

    private void finishMoveSubmission() {
        moveSubmission = null;
        submittedPosition = null;
        resyncingMove = false;
        moveSubmissionHandler.removeCallbacksAndMessages(null);
    }

    private void resyncSubmittedMove(Object submission) {
        if (moveSubmission != submission || resyncingMove) {
            return;
        }
        resyncingMove = true;
        if (apiListener != null) {
            apiListener.onMoveSubmissionUncertain();
        }
        // A stream that was requested before the move request ended may not know the move yet. When
        // the next attempt to reconnect is still to come, that one is late enough.
        if (gameStreamOpen) {
            openGameStream(submittedPosition.gameId);
        }
    }

    private static final String PUZZLE_ANGLE_DEFAULT = "mix";
    public static final int VIEW_NONE = 0, VIEW_PLAY = 1, VIEW_PUZZLE = 2;

    // Default no-op methods so each screen (lobby / game / swiss) overrides only the callbacks it
    // owns. The single registered listener is always the foreground activity.
    public interface LichessApiListener {
        /** A null user means that there is no account signed in. */
        default void onAuthenticate(String user) {}

        /** There is a token, but Lichess could not be reached to check it. */
        default void onAccountUnreachable() {}

        /** A game has started; see {@link #consumePendingGameStart()}. */
        default void onGameInit() {}

        default void onGameUpdate(GameFull gameFull) {}

        // void onDrawAccepted(boolean accepted);
        default void onGameFinish() {}

        /**
         * The game on the board gets no updates, and is being connected again. Called once until
         * the connection is back; see {@link #isGameConnectionLost()}.
         */
        default void onGameConnectionLost() {}

        /** The game on the board has been updated after a lost connection, and is not over. */
        default void onGameConnectionRestored() {}

        /** Lichess does not give access to the game on the board. */
        default void onGameRefused() {}

        default void onInvalidMove(String reason) {}

        default void onMoveSubmissionUncertain() {}

        default void onMoveSubmissionNotConfirmed() {}

        default void onTakebackChanged() {}

        default void onTakebackFailed() {}

        /** Lichess did not accept the resignation or draw in the game on the board. */
        default void onGameActionFailed(String error) {}

        default void onPremovesChanged() {}

        default void onPremovesCancelled() {}

        default void onNowPlaying(List<Game> games, String me) {}

        /** The ongoing Games could not be fetched; the HTTP status is 0 without an answer. */
        default void onConnectionError(int httpStatus) {}

        /** The event stream ended with an error; the api opens it again by itself. */
        default void onEventStreamFailed(int httpStatus) {}

        default void onChallenge(Challenge challenge) {}

        default void onIncomingChallengeClosed(String id) {}

        default void onChallengeCancelled(Challenge challenge) {}

        default void onChallengeDeclined(Challenge challenge) {}

        /** The answer to an incoming challenge did not reach Lichess or was refused. */
        default void onChallengeReplyFailed(Challenge challenge, String error) {}

        default void onChallengePosted() {}

        default void onChallengeFailed(String error) {}

        default void onSeekPosted() {}

        default void onSeekFailed(String error) {}

        default void onLobbyRequestsChanged() {}

        default void onChallengesCancelled(int count) {}

        default void onChallengeCancellationFailed(String error) {}

        default void onChallengeRecoveryFailed(String error) {}

        default void onSeekCancelled() {}

        default void onMySeekCancelled() {}

        default void onPuzzle(PuzzleAndGame puzzle) {}

        /** No next puzzle; the current one, if any, is unchanged. The error may be null. */
        default void onPuzzleRequestFailed(String error) {}

        /** The result of the last Rated puzzle; the next one, if it loaded, is on the board. */
        /** Lichess has rated a puzzle that the user has finished. */
        default void onPuzzleSolve(PuzzleBatchSolveRound solveRound, PuzzleGlicko glicko) {}

        /** Lichess has rated a puzzle after a mistake, while the user can still finish it. */
        default void onPuzzleRating(PuzzleGlicko glicko) {}

        default void onPuzzleMoveCorrect() {}

        default void onPuzzleMoveFailed() {}

        default void onPuzzleUnexpectedMove(String sMove, int toPos) {}

        default void onPuzzleRetried() {}

        default void onPuzzleCompleted(int toPos) {}

        default void onMyTeams(List<Team> teams) {}

        default void onAllTeams(List<Team> teams, int page, int nbPages) {}

        default void onTeamJoined(String teamId) {}

        default void onTeamLeft(String teamId) {}

        default void onSwissList(List<SwissTournament> tournaments) {}

        /** The list or details could not be loaded; what is on screen is still the last answer. */
        default void onSwissListFailed() {}

        default void onSwissDetail(SwissTournament tournament, List<SwissStanding> standings) {}

        default void onSwissDetailFailed(String error) {}

        default void onSwissJoined(String id) {}

        default void onSwissWithdrawn(String id) {}

        default void onSwissError(String message) {}
    }

    protected int turn = 0;
    private int promotionPiece = BoardConstants.QUEEN;
    private Auth auth;
    private LichessApiListener apiListener;
    private boolean eventStreamOpen = false;

    private final Handler eventRetryHandler = new Handler(Looper.getMainLooper());
    private final RetryDelay eventRetryDelay = new RetryDelay();

    /** An attempt without an answer ends long before the read timeout of the stream. */
    private static final long GAME_CONNECT_TIMEOUT_MS = 15000;

    // Holds either the timeout of the current attempt or the next attempt.
    private final Handler gameStreamHandler = new Handler(Looper.getMainLooper());
    // Shared, so that a rate limit still counts when the service is created again.
    private static final GameStreamRetry gameStreamRetry = new GameStreamRetry();
    // The game whose stream is open or will be opened again.
    private String streamedGameId;
    private boolean gameStreamOpen;
    // From the end of the stream of an unfinished game until the next gameFull.
    private boolean gameConnectionLost;

    private GameFull ongoingGameFull;
    private LichessGameStateSnapshot lastGameStateSnapshot;
    private PuzzleAndGame ongoingPuzzle;
    private int puzzleMoveIndex = 0;
    private String currentPuzzleAngle = PUZZLE_ANGLE_DEFAULT;
    private String currentPuzzleDifficulty, currentPuzzleColor;
    private boolean currentPuzzleRated = true;
    // Whether Lichess has the result of the current puzzle. It must not get it twice, even when
    // the next puzzle fails to load.
    private boolean puzzleResultSent;
    // Identifies the request that is sending the result of the current puzzle.
    private Object puzzleResultRequest;
    // The answer of Lichess, until the user has finished the puzzle and can be told.
    private PuzzleBatchSolveResponse puzzleResult;
    private boolean puzzleSolvedCleanly = true;
    private boolean hasPendingWrongMove = false;
    private boolean puzzleComputerMovePending = false;
    private boolean puzzleMoveFailed;
    // Identifies the puzzle request whose response may still replace the board. This includes a
    // request for the next puzzle that waits until the result of this one has been sent.
    private Object puzzleRequest;
    private Object swissDetailRequest;
    private final Handler puzzleHandler = new Handler(Looper.getMainLooper());
    private String user;
    private boolean destroyed;
    private Object authenticationRequest;
    private Object loginCheckRequest;
    private final LoginCheckLimit loginCheckLimit = new LoginCheckLimit();
    private boolean loginEnded;

    public LichessApi() {
        super();
    }

    public boolean hasWatchScope() {
        return auth != null && auth.hasWatchScope();
    }

    public jwtc.android.chess.lichess.watch.WatchClient watchClient() {
        return auth.watchClient();
    }

    public void setAuth(Auth auth) {
        this.auth = auth;
        auth.setUnauthorizedListener(this::checkLogin);
    }

    public void setApiListener(LichessApiListener apiListener) {
        this.apiListener = apiListener;
    }

    public void clearApiListener(LichessApiListener listener) {
        if (apiListener == listener) {
            apiListener = null;
        }
    }

    public void resume() {
        if (destroyed) {
            return;
        }
        final Object request = new Object();
        authenticationRequest = request;
        Log.d(TAG, "resume");

        auth.restoreTokens();

        if (auth.hasAccessToken()) {
            Log.d(TAG, "hasAccessToken");

            auth.authenticateWithToken(
                    new OAuth2AuthCodePKCE.Callback<String, Exception>() {
                        @Override
                        public void onSuccess(String result) {
                            if (destroyed || authenticationRequest != request) {
                                return;
                            }
                            Log.d(TAG, "Logged in with token");
                            onAuthenticate(result);
                        }

                        @Override
                        public void onError(Exception e) {
                            if (destroyed || authenticationRequest != request) {
                                return;
                            }
                            Log.d(TAG, "Auth failed: " + e.getMessage());
                            onAuthenticationFailed(e);
                        }
                    });
        } else {
            onAuthenticate(null);
        }
    }

    public boolean isAuthenticating() {
        return authenticationRequest != null;
    }

    public void login(Activity activity) {
        this.auth.login(activity);
    }

    void destroy() {
        destroyed = true;
        authenticationRequest = null;
        apiListener = null;
        incomingChallenges = new IncomingChallenges();
        checkingIncomingChallenges = false;
        outgoingChallenges = null;
        seekRequest = null;
        user = null;
        eventRetryHandler.removeCallbacksAndMessages(null);
        stopGameStream();
        finishMoveSubmission();
        discardPremoves();
        clearMovePreview();
        closePuzzle();
    }

    public void logout() {
        authenticationRequest = null;
        finishMoveSubmission();
        discardPremoves();
        clearMovePreview();
        incomingChallenges = new IncomingChallenges();
        checkingIncomingChallenges = false;
        outgoingChallenges = null;
        seekRequest = null;
        checkingChallenges = false;
        cancellingChallenges = false;
        challengeCheckNeeded = false;
        seekPending = false;
        seekActive = false;
        seekCancelling = false;
        user = null;
        eventStreamOpen = false;
        loadingGameId = null;
        stopGameStream();
        this.auth.closeStreams();
        this.auth.logout();
    }

    public void handleLoginData(Intent data) {
        final Object request = new Object();
        authenticationRequest = request;
        auth.handleLoginResponse(
                data,
                new OAuth2AuthCodePKCE.Callback<String, Exception>() {
                    @Override
                    public void onSuccess(String result) {
                        if (destroyed || authenticationRequest != request) {
                            return;
                        }
                        Log.d(TAG, "Logged in!" + result);
                        onAuthenticate(result);
                    }

                    @Override
                    public void onError(Exception e) {
                        if (destroyed || authenticationRequest != request) {
                            return;
                        }
                        Log.d(TAG, "Auth failed: " + e.getMessage());
                        onAuthenticationFailed(e);
                    }
                });
    }

    /**
     * Ensure the account event stream is running. Safe to call after every authentication. A stream
     * that ends is opened again for as long as the account is signed in, whichever screen is shown.
     */
    public void event() {
        if (eventStreamOpen || user == null) {
            return;
        }
        eventRetryHandler.removeCallbacksAndMessages(null);
        eventStreamOpen = true;
        final String account = user;
        this.auth.event(
                new Auth.AuthResponseHandler() {
                    @Override
                    public void onOpen() {
                        eventRetryDelay.reset();
                    }

                    @Override
                    public void onResponse(JsonObject jsonObject) {
                        if (!account.equals(user)) {
                            return;
                        }
                        String type = jsonObject.get("type").getAsString();
                        Log.d(TAG, "event " + jsonObject.get("type").getAsString());
                        if (type.equals("gameStart")) {
                            Game ongoingGame =
                                    (new Gson())
                                            .fromJson(
                                                    jsonObject.get("game").getAsJsonObject(),
                                                    Game.class);

                            // The Board API only streams/plays rapid, classical and correspondence
                            // games;
                            // blitz/bullet (typical for swiss) come through with compat.board ==
                            // false and would
                            // 4xx on the game stream. Treat a missing compat as compatible so
                            // nothing else breaks.
                            closeIncomingChallenge(ongoingGame.gameId);
                            removeOutgoingChallenge(ongoingGame.gameId);
                            if (queuePendingGameStart(ongoingGame) && apiListener != null) {
                                apiListener.onGameInit();
                            }
                        } else if (type.equals("gameFinish")) {
                            // This stream reports every game of the account, not only the one on
                            // the board.
                            Game finishedGame =
                                    (new Gson()).fromJson(jsonObject.get("game"), Game.class);
                            if (finishedGame != null
                                    && finishedGame.gameId != null
                                    && finishedGame.gameId.equals(getOngoingGameId())) {
                                onGameFinish();
                            }
                        } else if (type.equals("challenge")) {
                            Challenge challenge =
                                    (new Gson())
                                            .fromJson(
                                                    jsonObject.get("challenge").getAsJsonObject(),
                                                    Challenge.class);
                            if (challenge != null
                                    && challenge.challenger != null
                                    && !user.equalsIgnoreCase(challenge.challenger.id)
                                    && challenge.variant != null
                                    && LichessVariant.isSupported(challenge.variant.key)) {
                                incomingChallenges.receive(challenge);
                                if (apiListener != null
                                        && incomingChallenges.contains(challenge.id)) {
                                    apiListener.onChallenge(challenge);
                                }
                            }
                        } else if (type.equals("challengeCanceled")) {
                            Challenge challenge =
                                    (new Gson())
                                            .fromJson(
                                                    jsonObject.get("challenge").getAsJsonObject(),
                                                    Challenge.class);
                            closeIncomingChallenge(challenge.id);
                            removeOutgoingChallenge(challenge.id);
                            if (apiListener != null
                                    && user != null
                                    && challenge.challenger != null
                                    && !user.equalsIgnoreCase(challenge.challenger.id)) {
                                apiListener.onChallengeCancelled(challenge);
                            }
                        } else if (type.equals("challengeDeclined")) {
                            Challenge challenge =
                                    (new Gson())
                                            .fromJson(
                                                    jsonObject.get("challenge").getAsJsonObject(),
                                                    Challenge.class);
                            closeIncomingChallenge(challenge.id);
                            removeOutgoingChallenge(challenge.id);
                            if (apiListener != null
                                    && user != null
                                    && challenge.challenger != null
                                    && challenge.destUser != null
                                    && user.equalsIgnoreCase(challenge.challenger.id)) {
                                // Only the sender needs to be notified of the opponent's decline.
                                apiListener.onChallengeDeclined(challenge);
                            }
                        }
                    }

                    @Override
                    public void onClose(boolean success) {
                        onClose(success, 0, null);
                    }

                    @Override
                    public void onClose(boolean success, int httpStatus, String error) {
                        if (!account.equals(user)) {
                            return;
                        }
                        eventStreamOpen = false;
                        Log.d(TAG, "event closed " + success + " " + httpStatus);
                        eventRetryHandler.postDelayed(
                                LichessApi.this::event, eventRetryDelay.afterFailure(httpStatus));
                        if (apiListener != null && !success) {
                            apiListener.onEventStreamFailed(httpStatus);
                        }
                    }
                });
    }

    public void playing() {
        this.auth.playing(
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        Log.d(TAG, "playing");
                        List<Game> gameList = new ArrayList<Game>();

                        JsonArray jsonArray = result.getAsJsonArray("nowPlaying");
                        if (jsonArray == null) {
                            onError(result);
                            return;
                        }
                        for (JsonElement jsonElement : jsonArray) {
                            JsonObject jsonObject = jsonElement.getAsJsonObject();
                            gameList.add((new Gson()).fromJson(jsonObject, Game.class));
                        }
                        if (apiListener != null) {
                            apiListener.onNowPlaying(gameList, user);
                        }
                    }

                    @Override
                    public void onError(JsonObject e) {
                        Log.d(TAG, "playing " + e);
                        if (apiListener != null) {
                            apiListener.onConnectionError(
                                    e.has("httpStatus") ? e.get("httpStatus").getAsInt() : 0);
                        }
                    }
                });
    }

    private IncomingChallenges incomingChallenges = new IncomingChallenges();
    private boolean checkingIncomingChallenges;

    public boolean isIncomingChallengePending(String id) {
        return incomingChallenges.contains(id);
    }

    private void closeIncomingChallenge(String id) {
        if (incomingChallenges.remove(id) && apiListener != null) {
            apiListener.onIncomingChallengeClosed(id);
        }
    }

    public void refreshIncomingChallenges() {
        if (user == null || checkingIncomingChallenges) {
            return;
        }
        final IncomingChallenges current = incomingChallenges;
        final java.util.Iterator<Challenge> pending = current.snapshot().iterator();
        if (!pending.hasNext()) {
            return;
        }
        checkingIncomingChallenges = true;
        class Recovery {
            void next() {
                if (incomingChallenges != current) {
                    return;
                }
                Challenge candidate = null;
                while (pending.hasNext() && candidate == null) {
                    Challenge next = pending.next();
                    if (current.isCurrent(next)) {
                        candidate = next;
                    }
                }
                if (candidate == null) {
                    checkingIncomingChallenges = false;
                    return;
                }
                final Challenge expected = candidate;
                auth.challengeStatus(
                        expected.id,
                        new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                            @Override
                            public void onSuccess(JsonObject result) {
                                if (incomingChallenges != current) {
                                    return;
                                }
                                try {
                                    Challenge checked = OutgoingChallenges.fromResponse(result);
                                    if (current.reconcile(expected, checked)
                                            && apiListener != null) {
                                        if (current.contains(expected.id)) {
                                            apiListener.onChallenge(checked);
                                        } else {
                                            apiListener.onIncomingChallengeClosed(expected.id);
                                        }
                                    }
                                } catch (RuntimeException exception) {
                                    // Invalid responses cannot restore an actionable prompt.
                                }
                                next();
                            }

                            @Override
                            public void onError(JsonObject result) {
                                if (incomingChallenges != current) {
                                    return;
                                }
                                if (current.isCurrent(expected)
                                        && result.has("httpStatus")
                                        && result.get("httpStatus").getAsInt() == 404) {
                                    closeIncomingChallenge(expected.id);
                                }
                                next();
                            }
                        });
            }
        }
        new Recovery().next();
    }

    private OutgoingChallenges outgoingChallenges;
    private boolean checkingChallenges;
    private boolean challengeCheckNeeded;
    private boolean cancellingChallenges;
    private boolean seekPending;
    private boolean seekActive;
    private boolean seekCancelling;
    private Object seekRequest;

    public int pendingChallengeCount() {
        return outgoingChallenges == null ? 0 : outgoingChallenges.size();
    }

    public boolean isCheckingChallenges() {
        return checkingChallenges;
    }

    public boolean needsChallengeCheck() {
        return challengeCheckNeeded;
    }

    public boolean isCancellingChallenges() {
        return cancellingChallenges;
    }

    public boolean isSeekPending() {
        return seekPending;
    }

    public boolean isSeekActive() {
        return seekActive;
    }

    public boolean isSeekCancelling() {
        return seekCancelling;
    }

    private void lobbyRequestsChanged() {
        if (apiListener != null) {
            apiListener.onLobbyRequestsChanged();
        }
    }

    private void saveChallenges() {
        if (outgoingChallenges != null) {
            auth.saveChallengeIds(outgoingChallenges.account, outgoingChallenges.snapshot());
        }
    }

    private void removeOutgoingChallenge(String id) {
        if (outgoingChallenges != null && outgoingChallenges.remove(id)) {
            auth.closeChallengeStream(id);
            saveChallenges();
            lobbyRequestsChanged();
        }
    }

    private static String requestError(JsonObject result) {
        return result.has("error") && result.get("error").isJsonPrimitive()
                ? result.get("error").getAsString()
                : null;
    }

    public void refreshChallenges() {
        refreshChallenges(true);
    }

    private void refreshChallenges(boolean reportFailure) {
        final OutgoingChallenges current = outgoingChallenges;
        if (current == null || checkingChallenges || cancellingChallenges) {
            return;
        }
        final java.util.Iterator<String> ids = current.snapshot().iterator();
        if (!ids.hasNext()) {
            challengeCheckNeeded = false;
            lobbyRequestsChanged();
            return;
        }
        checkingChallenges = true;
        lobbyRequestsChanged();
        // Check saved challenges one at a time to avoid bursts of requests.
        class Recovery {
            private boolean failed;
            private String error;

            void next() {
                if (outgoingChallenges != current) {
                    return;
                }
                if (!ids.hasNext()) {
                    saveChallenges();
                    checkingChallenges = false;
                    challengeCheckNeeded = failed;
                    lobbyRequestsChanged();
                    if (failed && reportFailure && apiListener != null) {
                        apiListener.onChallengeRecoveryFailed(error);
                    }
                    return;
                }
                String id = ids.next();
                auth.challengeStatus(
                        id,
                        new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                            @Override
                            public void onSuccess(JsonObject result) {
                                if (outgoingChallenges != current) {
                                    return;
                                }
                                try {
                                    if (current.contains(id)
                                            && !current.reconcile(
                                                    id, OutgoingChallenges.fromResponse(result))) {
                                        failed = true;
                                    }
                                    if (!current.contains(id)) {
                                        auth.closeChallengeStream(id);
                                    }
                                } catch (RuntimeException exception) {
                                    failed = true;
                                }
                                saveChallenges();
                                next();
                            }

                            @Override
                            public void onError(JsonObject result) {
                                if (outgoingChallenges != current) {
                                    return;
                                }
                                if (result.has("httpStatus")
                                        && result.get("httpStatus").getAsInt() == 404) {
                                    current.remove(id);
                                    auth.closeChallengeStream(id);
                                } else if (current.contains(id)) {
                                    failed = true;
                                    error = requestError(result);
                                }
                                saveChallenges();
                                next();
                            }
                        });
            }
        }
        new Recovery().next();
    }

    public void challenge(Map<String, Object> payload) {
        final OutgoingChallenges current = outgoingChallenges;
        if (current == null) {
            return;
        }
        this.auth.challenge(
                payload,
                new Auth.AuthResponseHandler() {
                    private String id;
                    private String responseError;
                    private boolean finished;

                    @Override
                    public void onResponse(JsonObject result) {
                        if (outgoingChallenges != current) {
                            return;
                        }
                        if (result.has("error")) {
                            responseError = requestError(result);
                        } else if (result.has("done")) {
                            finished = true;
                            removeOutgoingChallenge(id);
                        } else if (id == null) {
                            try {
                                Challenge challenge = OutgoingChallenges.fromResponse(result);
                                if (current.add(challenge)
                                        || (challenge != null && current.contains(challenge.id))) {
                                    id = challenge.id;
                                    saveChallenges();
                                    lobbyRequestsChanged();
                                    if (apiListener != null) {
                                        apiListener.onChallengePosted();
                                    }
                                }
                            } catch (RuntimeException exception) {
                                // An unrecognized creation response cannot confirm submission.
                            }
                        }
                    }

                    @Override
                    public void onClose(boolean success) {
                        onClose(success, null);
                    }

                    @Override
                    public void onClose(boolean success, String error) {
                        if (outgoingChallenges != current || finished) {
                            return;
                        }
                        // Losing the keepalive stream does not cancel a challenge on the server.
                        if (id != null && current.contains(id)) {
                            challengeCheckNeeded = true;
                            refreshChallenges(false);
                        }
                        if ((!success || id == null || responseError != null)
                                && apiListener != null) {
                            apiListener.onChallengeFailed(
                                    responseError != null ? responseError : error);
                        }
                    }
                });
    }

    public void cancelChallenges() {
        final OutgoingChallenges current = outgoingChallenges;
        if (current == null || cancellingChallenges || checkingChallenges) {
            return;
        }
        if (challengeCheckNeeded) {
            refreshChallenges();
            return;
        }
        final java.util.Iterator<String> ids = current.snapshot().iterator();
        if (!ids.hasNext()) {
            return;
        }
        cancellingChallenges = true;
        lobbyRequestsChanged();
        class Cancellation {
            private int cancelled;
            private boolean failed;
            private String error;

            void next() {
                if (outgoingChallenges != current) {
                    return;
                }
                String id = null;
                while (ids.hasNext() && id == null) {
                    String candidate = ids.next();
                    if (current.contains(candidate)) {
                        id = candidate;
                    }
                }
                if (id == null) {
                    cancellingChallenges = false;
                    challengeCheckNeeded = failed;
                    lobbyRequestsChanged();
                    if (apiListener != null) {
                        if (failed) {
                            apiListener.onChallengeCancellationFailed(error);
                        } else if (cancelled > 0) {
                            apiListener.onChallengesCancelled(cancelled);
                        }
                    }
                    if (failed) {
                        refreshChallenges(false);
                    }
                    return;
                }
                final String requestedId = id;
                auth.cancelChallenge(
                        requestedId,
                        new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                            @Override
                            public void onSuccess(JsonObject result) {
                                if (outgoingChallenges != current) {
                                    return;
                                }
                                cancelled++;
                                removeOutgoingChallenge(requestedId);
                                next();
                            }

                            @Override
                            public void onError(JsonObject result) {
                                if (outgoingChallenges != current) {
                                    return;
                                }
                                if (current.contains(requestedId)) {
                                    failed = true;
                                    error = requestError(result);
                                }
                                next();
                            }
                        });
            }
        }
        new Cancellation().next();
    }

    public void seek(Map<String, Object> payload) {
        if (seekPending) {
            return;
        }
        boolean correspondence = payload.containsKey("days");
        final Object request = new Object();
        seekRequest = request;
        seekPending = true;
        seekActive = false;
        seekCancelling = false;
        lobbyRequestsChanged();
        this.auth.seek(
                payload,
                new Auth.AuthResponseHandler() {
                    private boolean posted;
                    private String responseError;

                    @Override
                    public void onOpen() {
                        if (seekRequest != request) {
                            return;
                        }
                        // Real-time seeks keep the body open until pairing; HTTP acceptance is
                        // the confirmation that the seek was posted.
                        if (!correspondence) {
                            seekActive = true;
                            lobbyRequestsChanged();
                            if (apiListener != null) {
                                apiListener.onSeekPosted();
                            }
                        }
                    }

                    @Override
                    public void onResponse(JsonObject result) {
                        if (seekRequest != request) {
                            return;
                        }
                        if (result.has("error") && result.get("error").isJsonPrimitive()) {
                            responseError = result.get("error").getAsString();
                        } else if (result.has("id")) {
                            posted = true;
                        }
                    }

                    @Override
                    public void onClose(boolean success) {
                        onClose(success, null);
                    }

                    @Override
                    public void onClose(boolean success, String error) {
                        if (seekRequest != request) {
                            return;
                        }
                        seekRequest = null;
                        boolean cancelled = seekCancelling;
                        seekPending = false;
                        seekActive = false;
                        seekCancelling = false;
                        lobbyRequestsChanged();
                        if (apiListener != null) {
                            if (success && responseError == null && (!correspondence || posted)) {
                                if (cancelled) {
                                    apiListener.onSeekCancelled();
                                } else if (correspondence) {
                                    apiListener.onSeekPosted();
                                } else {
                                    apiListener.onMySeekCancelled();
                                }
                            } else {
                                apiListener.onSeekFailed(
                                        responseError != null ? responseError : error);
                            }
                        }
                    }
                });
    }

    public void fetchPuzzle(String angle, String difficulty, String color, boolean rated) {
        String puzzleAngle = angle == null || angle.isEmpty() ? PUZZLE_ANGLE_DEFAULT : angle;
        currentPuzzleAngle = puzzleAngle;
        currentPuzzleDifficulty = difficulty;
        currentPuzzleColor = color;
        currentPuzzleRated = rated;
        int puzzleCount = 1;
        // The puzzle takes the place of an earlier game from here on, so that a failed or repeated
        // request does not bring that game back.
        finishMoveSubmission();
        discardPremoves();
        clearMovePreview();
        stopGameStream();
        loadingGameId = null;
        ongoingGameFull = null;
        puzzleResultRequest = null;
        final Object request = new Object();
        puzzleRequest = request;

        this.auth.puzzleBatchSelect(
                puzzleAngle,
                puzzleCount,
                difficulty,
                color,
                rated,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        if (puzzleRequest != request) {
                            return;
                        }
                        puzzleRequest = null;
                        try {
                            PuzzleBatchSelectResponse response =
                                    (new Gson()).fromJson(result, PuzzleBatchSelectResponse.class);
                            if (response.puzzles.isEmpty()) {
                                reportPuzzleRequestFailed(null);
                            } else if (apiListener != null) {
                                ongoingPuzzle = response.puzzles.get(0);
                                puzzleResultSent = false;
                                // The screen is reset first, so that it then shows the new board.
                                apiListener.onPuzzle(ongoingPuzzle);
                                processPuzzle(true);
                                reportPuzzleResult();
                            }
                        } catch (Exception ex) {
                            Log.d(TAG, "fetchPuzzleBatch parse error " + ex);
                            reportPuzzleRequestFailed(null);
                        }
                    }

                    @Override
                    public void onError(JsonObject e) {
                        Log.d(TAG, "fetchPuzzleBatch onError " + e);
                        if (puzzleRequest != request) {
                            return;
                        }
                        puzzleRequest = null;
                        handlePuzzleError(e);
                    }
                });
    }

    public void nextPuzzle() {
        boolean completed = isPuzzleComplete();
        if (isPuzzleLoading() || (!completed && !hasPuzzleMoveFailed())) {
            return;
        }
        if (currentPuzzleRated && completed && !puzzleResultSent) {
            puzzleRequest = new Object();
            sendPuzzleResult();
        } else {
            if (!completed) {
                puzzleResult = null;
            }
            fetchNextPuzzle();
        }
    }

    /**
     * Sends the result of a Rated puzzle as soon as it is certain: at the first mistake, or when it
     * is solved without one. A result that could not be sent is sent at the next occasion.
     */
    private void sendPuzzleResult() {
        if (!currentPuzzleRated
                || ongoingPuzzle == null
                || puzzleResultSent
                || puzzleResultRequest != null) {
            return;
        }
        PuzzleBatchSolveRequest.Solution solution = new PuzzleBatchSolveRequest.Solution();
        solution.id = ongoingPuzzle.puzzle.id;
        solution.win = puzzleSolvedCleanly;
        solution.rated = true;

        List<PuzzleBatchSolveRequest.Solution> solutions = new ArrayList<>();
        solutions.add(solution);

        Map<String, Object> payload = new HashMap<>();
        payload.put("solutions", solutions);
        final Object request = new Object();
        puzzleResultRequest = request;

        this.auth.puzzleBatchSolve(
                currentPuzzleAngle,
                // The response can hold new puzzles too, but not of a chosen difficulty.
                0,
                payload,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        if (puzzleResultRequest != request) {
                            return;
                        }
                        puzzleResultRequest = null;
                        puzzleResultSent = true;
                        try {
                            puzzleResult =
                                    (new Gson()).fromJson(result, PuzzleBatchSolveResponse.class);
                        } catch (Exception ex) {
                            Log.d(TAG, "solvePuzzleBatch parse error " + ex);
                        }
                        if (isPuzzleLoading()) {
                            fetchNextPuzzle();
                        } else if (isPuzzleComplete()) {
                            reportPuzzleResult();
                        } else if (puzzleResult != null
                                && puzzleResult.glicko != null
                                && apiListener != null) {
                            apiListener.onPuzzleRating(puzzleResult.glicko);
                        }
                    }

                    @Override
                    public void onError(JsonObject e) {
                        Log.d(TAG, "solvePuzzleBatch onError " + e);
                        if (puzzleResultRequest != request) {
                            return;
                        }
                        puzzleResultRequest = null;
                        puzzleRequest = null;
                        handlePuzzleError(e);
                    }
                });
    }

    private void fetchNextPuzzle() {
        fetchPuzzle(
                currentPuzzleAngle,
                currentPuzzleDifficulty,
                currentPuzzleColor,
                currentPuzzleRated);
    }

    private void completePuzzle(int move) {
        if (apiListener != null) {
            apiListener.onPuzzleCompleted(Move.getTo(move));
        }
        sendPuzzleResult();
        reportPuzzleResult();
    }

    /**
     * Reports the result of a finished puzzle once. When the user has already asked for the next
     * puzzle, this follows after that one is shown, because showing it resets the texts.
     */
    private void reportPuzzleResult() {
        PuzzleBatchSolveResponse result = puzzleResult;
        if (result == null || apiListener == null) {
            return;
        }
        puzzleResult = null;
        if (result.rounds != null && !result.rounds.isEmpty()) {
            apiListener.onPuzzleSolve(result.rounds.get(0), result.glicko);
        }
    }

    private boolean applyUciMoveToBoard(String uciMove) {
        try {
            int from = Pos.fromString(uciMove.substring(0, 2));
            int to = Pos.fromString(uciMove.substring(2, 4));
            Integer promo =
                    uciMove.length() == 5
                            ? Piece.fromUCIPromo(
                                    uciMove.substring(4, 5).toLowerCase(Locale.getDefault()))
                            : null;
            if (applyServerMove(from, to, promo) != 0) {
                return true;
            } else {
                Log.d(TAG, "applyUciMoveToBoard failed: " + uciMove);
                return false;
            }
        } catch (Exception e) {
            Log.d(TAG, "applyUciMoveToBoard exception: " + uciMove + " " + e);
            return false;
        }
    }

    public void showNextSolutionMove() {
        if (ongoingPuzzle == null || puzzleComputerMovePending || puzzleMoveFailed) {
            return;
        }
        List<String> solution = ongoingPuzzle.puzzle.solution;
        if (puzzleMoveIndex >= solution.size()) {
            return;
        }
        if (hasPendingWrongMove) {
            undoWrongPuzzleMove();
            if (puzzleMoveFailed) {
                return;
            }
        }
        puzzleSolvedCleanly = false;
        applyPuzzleMoveAndResponse(solution.get(puzzleMoveIndex));
        if (!puzzleMoveFailed) {
            sendPuzzleResult();
        }
    }

    private void applyPuzzleMoveAndResponse(String playerMove) {
        PuzzleAndGame puzzle = ongoingPuzzle;
        List<String> solution = puzzle.puzzle.solution;

        if (!applyUciMoveToBoard(playerMove)) {
            Log.e(TAG, "Player move failed in puzzle " + puzzle.puzzle.id + ": " + playerMove);
            failPuzzleMove();
            return;
        }
        int move = getMyMove();
        puzzleMoveIndex++;
        puzzleComputerMovePending = puzzleMoveIndex < solution.size();
        dispatchMove(move);

        if (apiListener != null) {
            apiListener.onPuzzleMoveCorrect();
        }

        if (!puzzleComputerMovePending) {
            completePuzzle(move);
            return;
        }

        // Let the player see their move before showing the opponent's reply.
        String computerMove = solution.get(puzzleMoveIndex);
        puzzleHandler.postDelayed(
                () -> {
                    if (ongoingPuzzle != puzzle) {
                        return;
                    }
                    puzzleComputerMovePending = false;
                    if (!applyUciMoveToBoard(computerMove)) {
                        Log.e(
                                TAG,
                                "Computer puzzle move failed: "
                                        + puzzle.puzzle.id
                                        + " "
                                        + computerMove);
                        failPuzzleMove();
                        return;
                    }
                    int cpuMove = getMyMove();
                    puzzleMoveIndex++;
                    dispatchMove(cpuMove);
                    if (puzzleMoveIndex >= solution.size()) {
                        completePuzzle(cpuMove);
                    }
                },
                1000);
    }

    private void failPuzzleMove() {
        puzzleMoveFailed = true;
        dispatchState();
        if (apiListener != null) {
            apiListener.onPuzzleMoveFailed();
        }
    }

    private void handlePuzzleError(JsonObject e) {
        if (!handleScopeError(e)) {
            reportPuzzleRequestFailed(errorMessage(e));
        }
    }

    private void reportPuzzleRequestFailed(String error) {
        reportPuzzleResult();
        if (apiListener != null) {
            apiListener.onPuzzleRequestFailed(error);
        }
    }

    public boolean isPuzzleLoading() {
        return puzzleRequest != null;
    }

    /** Returns true when the error was a missing-scope error and a re-login was triggered. */
    private boolean handleScopeError(JsonObject e) {
        String error = LichessJsonError.message(e);
        if (error.startsWith("Missing scope")) {
            Log.d(TAG, "Scope missing — clearing token and forcing re-login");
            auth.clearTokens();
            onAuthenticate(null);
            return true;
        }
        return false;
    }

    private String errorMessage(JsonObject e) {
        return LichessJsonError.message(e);
    }

    // --- Teams & Swiss tournaments ---

    public void fetchMyTeams() {
        this.auth.teamsOfUser(
                user,
                new OAuth2AuthCodePKCE.Callback<JsonArray, JsonObject>() {
                    @Override
                    public void onSuccess(JsonArray result) {
                        List<Team> teams = new ArrayList<>();
                        for (JsonElement element : result) {
                            teams.add((new Gson()).fromJson(element.getAsJsonObject(), Team.class));
                        }
                        if (apiListener != null) {
                            apiListener.onMyTeams(teams);
                        }
                    }

                    @Override
                    public void onError(JsonObject e) {
                        Log.d(TAG, "fetchMyTeams onError " + e);
                        if (apiListener != null) {
                            apiListener.onSwissError(errorMessage(e));
                        }
                    }
                });
    }

    public void fetchAllTeams(int page, String search) {
        this.auth.allTeams(
                page,
                search,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        try {
                            TeamPaginator paginator =
                                    (new Gson()).fromJson(result, TeamPaginator.class);
                            List<Team> teams =
                                    paginator.currentPageResults != null
                                            ? paginator.currentPageResults
                                            : new ArrayList<>();
                            if (apiListener != null) {
                                apiListener.onAllTeams(
                                        teams, paginator.currentPage, paginator.nbPages);
                            }
                        } catch (Exception ex) {
                            Log.d(TAG, "fetchAllTeams parse error " + ex);
                            if (apiListener != null) {
                                apiListener.onSwissError("Could not parse teams");
                            }
                        }
                    }

                    @Override
                    public void onError(JsonObject e) {
                        Log.d(TAG, "fetchAllTeams onError " + e);
                        if (apiListener != null) {
                            apiListener.onSwissError(errorMessage(e));
                        }
                    }
                });
    }

    public void joinTeam(String teamId, String message, String password) {
        Map<String, Object> body = new HashMap<>();
        if (message != null && !message.isEmpty()) {
            body.put("message", message);
        }
        if (password != null && !password.isEmpty()) {
            body.put("password", password);
        }
        this.auth.joinTeam(
                teamId,
                body.isEmpty() ? null : body,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        Log.d(TAG, "joinTeam success " + teamId);
                        if (apiListener != null) {
                            apiListener.onTeamJoined(teamId);
                        }
                    }

                    @Override
                    public void onError(JsonObject e) {
                        Log.d(TAG, "joinTeam onError " + e);
                        if (!handleScopeError(e) && apiListener != null) {
                            apiListener.onSwissError(errorMessage(e));
                        }
                    }
                });
    }

    public void quitTeam(String teamId) {
        this.auth.quitTeam(
                teamId,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        Log.d(TAG, "quitTeam success " + teamId);
                        if (apiListener != null) {
                            apiListener.onTeamLeft(teamId);
                        }
                    }

                    @Override
                    public void onError(JsonObject e) {
                        Log.d(TAG, "quitTeam onError " + e);
                        if (!handleScopeError(e) && apiListener != null) {
                            apiListener.onSwissError(errorMessage(e));
                        }
                    }
                });
    }

    public void fetchTeamSwiss(String teamId, String status) {
        // Single-status fetch. Auth.teamSwiss cancels any in-flight stream, so switching
        // the status filter safely aborts a pending request.
        final List<SwissTournament> tournaments = new ArrayList<>();
        this.auth.teamSwiss(
                teamId,
                status,
                new Auth.AuthResponseHandler() {
                    @Override
                    public void onResponse(JsonObject jsonObject) {
                        tournaments.add((new Gson()).fromJson(jsonObject, SwissTournament.class));
                    }

                    @Override
                    public void onClose(boolean success) {
                        Log.d(
                                TAG,
                                "fetchTeamSwiss "
                                        + status
                                        + " closed "
                                        + success
                                        + " count "
                                        + tournaments.size());
                        if (apiListener == null) {
                            return;
                        }
                        // An interrupted stream may have delivered only a part of the list.
                        if (success) {
                            apiListener.onSwissList(tournaments);
                        } else {
                            apiListener.onSwissListFailed();
                        }
                    }
                });
    }

    /** Only the last tournament asked for is reported; an earlier one may answer later. */
    public void fetchSwissDetail(String id) {
        final Object request = new Object();
        swissDetailRequest = request;
        this.auth.swissInfo(
                id,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        if (swissDetailRequest != request) {
                            return;
                        }
                        final SwissTournament tournament =
                                (new Gson()).fromJson(result, SwissTournament.class);
                        final List<SwissStanding> standings = new ArrayList<>();
                        auth.swissResults(
                                id,
                                new Auth.AuthResponseHandler() {
                                    @Override
                                    public void onResponse(JsonObject jsonObject) {
                                        standings.add(
                                                (new Gson())
                                                        .fromJson(jsonObject, SwissStanding.class));
                                    }

                                    @Override
                                    public void onClose(boolean success) {
                                        if (swissDetailRequest != request) {
                                            return;
                                        }
                                        swissDetailRequest = null;
                                        if (apiListener == null) {
                                            return;
                                        }
                                        if (success) {
                                            apiListener.onSwissDetail(tournament, standings);
                                        } else {
                                            apiListener.onSwissDetailFailed(null);
                                        }
                                    }
                                });
                    }

                    @Override
                    public void onError(JsonObject e) {
                        Log.d(TAG, "fetchSwissDetail onError " + e);
                        if (swissDetailRequest != request) {
                            return;
                        }
                        swissDetailRequest = null;
                        if (apiListener != null) {
                            apiListener.onSwissDetailFailed(errorMessage(e));
                        }
                    }
                });
    }

    /** The user no longer waits for the tournament asked for last. */
    public void cancelSwissDetail() {
        swissDetailRequest = null;
    }

    public void createSwiss(
            String teamId,
            Map<String, Object> fields,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        auth.createSwiss(teamId, fields, callback);
    }

    public void joinSwiss(String id, String password) {
        Map<String, Object> body = new HashMap<>();
        if (password != null && !password.isEmpty()) {
            body.put("password", password);
        }
        this.auth.joinSwiss(
                id,
                body.isEmpty() ? null : body,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        Log.d(TAG, "joinSwiss success " + id);
                        if (apiListener != null) {
                            apiListener.onSwissJoined(id);
                        }
                    }

                    @Override
                    public void onError(JsonObject e) {
                        Log.d(TAG, "joinSwiss onError " + e);
                        if (!handleScopeError(e) && apiListener != null) {
                            apiListener.onSwissError(errorMessage(e));
                        }
                    }
                });
    }

    public void withdrawSwiss(String id) {
        this.auth.withdrawSwiss(
                id,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        Log.d(TAG, "withdrawSwiss success " + id);
                        if (apiListener != null) {
                            apiListener.onSwissWithdrawn(id);
                        }
                    }

                    @Override
                    public void onError(JsonObject e) {
                        Log.d(TAG, "withdrawSwiss onError " + e);
                        if (!handleScopeError(e) && apiListener != null) {
                            apiListener.onSwissError(errorMessage(e));
                        }
                    }
                });
    }

    public void cancelSeek() {
        if (seekActive && !seekCancelling) {
            seekCancelling = true;
            lobbyRequestsChanged();
            this.auth.cancelSeek();
        }
    }

    public void acceptChallenge(Challenge challenge) {
        this.auth.acceptChallenge(
                challenge.id,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        Log.d(TAG, "challenge accepted");
                    }

                    @Override
                    public void onError(JsonObject e) {
                        reportChallengeReplyFailed(challenge, e);
                    }
                });
    }

    private void reportChallengeReplyFailed(Challenge challenge, JsonObject e) {
        Log.d(TAG, "challenge " + e);
        if (apiListener != null) {
            apiListener.onChallengeReplyFailed(challenge, errorMessage(e));
        }
    }

    public void declineChallenge(Challenge challenge) {
        this.auth.declineChallenge(
                challenge.id,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        Log.d(TAG, "challenge declined");
                    }

                    @Override
                    public void onError(JsonObject e) {
                        reportChallengeReplyFailed(challenge, e);
                    }
                });
    }

    public void move(int from, int to) {
        String uciMove = Pos.toString(from) + Pos.toString(to);
        if (isPromotionMove(from, to)) {
            uciMove += Piece.toPromoUCI(promotionPiece);
        }
        sendMove(uciMove);
    }

    void sendMove(String uciMove) {
        if (ongoingGameFull != null) {
            if (isMoveSubmissionPending()) {
                return;
            }
            if (premoves.hasAny()) {
                if (uciMove.equals(preparedPremove)) {
                    premoves.submitted(uciMove);
                } else {
                    discardPremoves();
                }
                preparedPremove = null;
                refreshPremovePosition();
            }
            final Object submission = new Object();
            moveSubmission = submission;
            submittedPosition = currentGameSnapshot();
            final String gameId = submittedPosition.gameId;
            // HTTP success is not a board update; wait for the authoritative stream.
            moveSubmissionHandler.postDelayed(
                    () -> resyncSubmittedMove(submission), MOVE_CONFIRMATION_TIMEOUT_MS);
            this.auth.move(
                    gameId,
                    uciMove,
                    new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                        @Override
                        public void onSuccess(JsonObject result) {
                            Log.d(TAG, "moved");
                        }

                        @Override
                        public void onError(JsonObject result) {
                            if (moveSubmission != submission) {
                                return;
                            }
                            if (result.has("uncertain") && result.get("uncertain").getAsBoolean()) {
                                resyncSubmittedMove(submission);
                                return;
                            }
                            finishMoveSubmission();
                            discardPremoves();
                            clearMovePreview();
                            dispatchIllegalMove();
                            if (apiListener != null) {
                                apiListener.onInvalidMove(LichessJsonError.message(result));
                            }
                        }
                    });
        } else if (ongoingPuzzle != null) {
            if (!isPuzzleAwaitingMove() || getTurn() != getMyTurn()) {
                dispatchState();
                return;
            }
            List<String> solution = ongoingPuzzle.puzzle.solution;
            if (!uciMove.equals(solution.get(puzzleMoveIndex))) {
                Log.d(TAG, "Not equal " + uciMove + " = " + solution.get(puzzleMoveIndex));
                boolean applied = applyUciMoveToBoard(uciMove);
                if (applied && getEngineState() == BoardConstants.MATE) {
                    // Lichess counts every checkmate as the solution, also one it does not list.
                    int move = getMyMove();
                    puzzleMoveIndex = solution.size();
                    dispatchMove(move);
                    if (apiListener != null) {
                        apiListener.onPuzzleMoveCorrect();
                    }
                    completePuzzle(move);
                    return;
                }
                puzzleSolvedCleanly = false;
                if (applied) {
                    hasPendingWrongMove = true;
                    dispatchMove(getMyMove());
                    dispatchState();
                    if (apiListener != null) {
                        String displayMove =
                                uciMove.substring(0, 2) + "-" + uciMove.substring(2, 4);
                        try {
                            int toPos = Pos.fromString(uciMove.substring(2, 4));
                            apiListener.onPuzzleUnexpectedMove(displayMove, toPos);
                        } catch (Exception ignore) {
                            Log.d(TAG, "Unexpected uci move format " + uciMove);
                        }
                    }
                    sendPuzzleResult();
                } else {
                    // Truly illegal chess move — board unchanged, no retry needed
                    dispatchIllegalMove();
                }
                return;
            }

            // correct player move — apply it
            applyPuzzleMoveAndResponse(uciMove);
        } else {
            Log.d(TAG, "Unexpected state; move without ongoing game");
        }
    }

    public void setPromotionPiece(int piece) {
        promotionPiece = piece;
    }

    /** Resigns the game the user was asked about, which need not be the one now on the board. */
    public void resign(String gameId) {
        this.auth.resign(
                gameId,
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {}

                    @Override
                    public void onError(JsonObject e) {
                        reportGameActionFailed(gameId, e);
                    }
                });
    }

    private void reportGameActionFailed(String gameId, JsonObject e) {
        Log.d(TAG, "Resign or draw error " + e);
        if (apiListener != null && gameId.equals(getOngoingGameId())) {
            apiListener.onGameActionFailed(errorMessage(e));
        }
    }

    /** Offers or accepts a draw in the game the user was asked about. */
    public void draw(String gameId, boolean accept) {
        this.auth.draw(
                gameId,
                accept ? "yes" : "no",
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        Log.d(TAG, "Draw success " + result);
                    }

                    @Override
                    public void onError(JsonObject e) {
                        reportGameActionFailed(gameId, e);
                    }
                });
    }

    public void game(String gameId) {
        takebackResponseTracker.reset();
        takebackRequest = null;
        finishMoveSubmission();
        discardPremoves();
        clearMovePreview();
        closePuzzle();
        // Until the requested game arrives, no action may reach the game that was shown before it.
        // The same game keeps its last known state while it is loaded again.
        if (!gameId.equals(getOngoingGameId())) {
            ongoingGameFull = null;
        }
        loadingGameId = gameId;
        gameBoardOpen = true;
        announcedGameIds.add(gameId);
        if (pendingGameStart != null && gameId.equals(pendingGameStart.gameId)) {
            pendingGameStart = null;
        }
        reset();
        dispatchState();
        openGameStream(gameId);
    }

    /**
     * To be called once the user has left the board screen; rotation and backgrounding do not count
     * as leaving. A game or puzzle only holds back new games while its screen exists. The puzzle is
     * forgotten, but the game stays connected: its opponent sees that the user is still there. Once
     * that connection is lost, it is not opened again for a board that nobody sees.
     */
    public void leaveBoard() {
        loadingGameId = null;
        gameBoardOpen = false;
        closePuzzle();
        if (streamedGameId != null && !gameStreamOpen) {
            abandonGameStream();
        }
    }

    private void closePuzzle() {
        puzzleHandler.removeCallbacksAndMessages(null);
        puzzleRequest = null;
        puzzleResultRequest = null;
        puzzleResult = null;
        puzzleResultSent = false;
        ongoingPuzzle = null;
    }

    /**
     * Whether the board no longer follows its game because the stream has ended. It is opened again
     * until the game is over, Lichess refuses it or the user leaves. Until then nothing can be sent
     * to the game, because the board could not show whether it arrived.
     */
    public boolean isGameConnectionLost() {
        return gameConnectionLost;
    }

    /** Opens the stream of the game, in place of the current stream or a planned attempt. */
    void openGameStream(String gameId) {
        gameStreamHandler.removeCallbacksAndMessages(null);
        if (!gameId.equals(streamedGameId)) {
            streamedGameId = gameId;
            gameConnectionLost = false;
            gameStreamRetry.startGame();
        }
        long rateLimit = gameStreamRetry.remainingRateLimit(SystemClock.elapsedRealtime());
        if (rateLimit > 0) {
            auth.closeGameStream();
            gameStreamOpen = false;
            // Posted, so that a screen that opens the game has set itself up first.
            gameStreamHandler.post(this::loseGameConnection);
            gameStreamHandler.postDelayed(() -> openGameStream(gameId), rateLimit);
            return;
        }
        gameStreamOpen = true;
        gameStreamHandler.postDelayed(
                () -> {
                    auth.closeGameStream();
                    onGameStreamEnded(gameId, 0);
                },
                GAME_CONNECT_TIMEOUT_MS);
        this.auth.game(
                gameId,
                new Auth.AuthResponseHandler() {
                    private boolean receivedGameFull;

                    @Override
                    public void onResponse(JsonObject jsonObject) {
                        String type = jsonObject.get("type").getAsString();
                        Log.d(TAG, "game " + type);
                        boolean restored = false;
                        if (type.equals("gameFull")) {
                            restored = gameConnectionLost && ongoingGameFull != null;
                            ongoingGameFull = (new Gson()).fromJson(jsonObject, GameFull.class);
                            ongoingPuzzle = null;
                            loadingGameId = null;
                            receivedGameFull = true;
                            gameStreamHandler.removeCallbacksAndMessages(null);
                            gameStreamRetry.connected(SystemClock.elapsedRealtime());
                            gameConnectionLost = false;
                        } else if (type.equals("gameState") && receivedGameFull) {
                            ongoingGameFull.state =
                                    (new Gson()).fromJson(jsonObject, GameState.class);
                        } else {
                            return;
                        }
                        processGameState(type.equals("gameFull"));
                        if (restored && isOngoingGameInProgress() && apiListener != null) {
                            apiListener.onGameConnectionRestored();
                        }
                    }

                    @Override
                    public void onClose(boolean success) {
                        onClose(success, 0, null);
                    }

                    @Override
                    public void onClose(boolean success, int httpStatus, String error) {
                        Log.d(TAG, "game closed " + success + " " + httpStatus + " " + error);
                        // Only a finished game has nothing more to send. Before that, even a clean
                        // end means that updates would be missed.
                        if (receivedGameFull
                                && ongoingGameFull != null
                                && !currentGameSnapshot().isStarted()) {
                            stopGameStream();
                            return;
                        }
                        onGameStreamEnded(gameId, httpStatus);
                    }
                });
    }

    private void onGameStreamEnded(String gameId, int httpStatus) {
        gameStreamHandler.removeCallbacksAndMessages(null);
        gameStreamOpen = false;
        long delay = gameStreamRetry.delayAfterEnd(httpStatus, SystemClock.elapsedRealtime());
        if (gameBoardOpen && delay != GameStreamRetry.GIVE_UP) {
            gameStreamHandler.postDelayed(() -> openGameStream(gameId), delay);
            loseGameConnection();
            return;
        }
        loadingGameId = null;
        abandonGameStream();
        if (gameBoardOpen && apiListener != null) {
            apiListener.onGameRefused();
        }
    }

    /**
     * A submitted move stays pending: only the next gameFull tells whether Lichess has played it.
     * Everything the user had not sent yet is dropped, because the position may have changed.
     */
    private void loseGameConnection() {
        if (gameConnectionLost) {
            return;
        }
        gameConnectionLost = true;
        boolean hadPremoves = premoves.count() > 0;
        cancelPremoves();
        if (hadPremoves) {
            reportPremovesCancelled();
        }
        if (!isMoveSubmissionPending()) {
            clearMovePreview();
        }
        if (apiListener != null) {
            apiListener.onGameConnectionLost();
        }
    }

    /** Ends the stream together with everything that waited for its next update. */
    private void abandonGameStream() {
        stopGameStream();
        finishMoveSubmission();
        discardPremoves();
        clearMovePreview();
    }

    /** Closes the stream, if any, and does not open it again. */
    private void stopGameStream() {
        gameStreamHandler.removeCallbacksAndMessages(null);
        streamedGameId = null;
        gameStreamOpen = false;
        gameConnectionLost = false;
        auth.closeGameStream();
    }

    public String getPuzzleId() {
        return ongoingPuzzle != null ? ongoingPuzzle.puzzle.id : "";
    }

    public int getViewMode() {
        if (ongoingPuzzle != null) {
            return VIEW_PUZZLE;
        }
        if (ongoingGameFull != null) {
            return VIEW_PLAY;
        }
        return VIEW_NONE;
    }

    public String getOngoingGameId() {
        return ongoingGameFull != null ? ongoingGameFull.id : null;
    }

    boolean isGameFinished(String gameId) {
        return lastGameStateSnapshot != null
                && gameId.equals(lastGameStateSnapshot.gameId)
                && !lastGameStateSnapshot.isStarted();
    }

    public boolean isOngoingGameInProgress() {
        return ongoingGameFull != null
                && ongoingGameFull.state != null
                && "started".equals(ongoingGameFull.state.status);
    }

    boolean isPuzzleAwaitingMove() {
        return ongoingPuzzle != null
                && !puzzleMoveFailed
                && !puzzleComputerMovePending
                && !hasPendingWrongMove
                && puzzleMoveIndex < ongoingPuzzle.puzzle.solution.size();
    }

    boolean hasPuzzleMoveFailed() {
        return ongoingPuzzle != null && puzzleMoveFailed;
    }

    boolean canRetryPuzzle() {
        return ongoingPuzzle != null
                && (hasPendingWrongMove
                        || (!puzzleSolvedCleanly && puzzleMoveIndex > 0)
                        || puzzleMoveFailed);
    }

    boolean isPuzzleComplete() {
        return ongoingPuzzle != null
                && !puzzleMoveFailed
                && puzzleMoveIndex > 0
                && puzzleMoveIndex == ongoingPuzzle.puzzle.solution.size();
    }

    /** A gameStart retained until a foreground Lichess screen can act on it. */
    public static final class PendingGameStart {
        public final String gameId;
        public final boolean boardCompatible;

        /** The name of the variant when the board cannot play it, otherwise null. */
        public final String unplayableVariant;

        /** Empty when Lichess did not name the opponent. */
        public final String opponent;

        private PendingGameStart(Game game) {
            gameId = game.gameId;
            opponent =
                    game.opponent == null || game.opponent.username == null
                            ? ""
                            : game.opponent.username;
            boardCompatible = game.isBoardCompatible();
            unplayableVariant = game.unplayableVariant();
        }

        public boolean canOpen() {
            return boardCompatible && unplayableVariant == null;
        }
    }

    // gameStart events auto-open the board, but the event stream re-emits gameStart for every
    // ongoing game whenever it (re)connects. Only the first one of a game can open it, so that a
    // reconnect does not bring up a game that the user opened before or was too busy for. This
    // state lives in the service-owned api so both the dedupe history and an event received between
    // activity listeners survive screen transitions.
    private final Set<String> announcedGameIds = new HashSet<>();
    private PendingGameStart pendingGameStart;
    // The game being opened, from its selection until its gameFull arrives or it is given up. It
    // blocks a gameStart of another game, unless a finished game is only being loaded again.
    private String loadingGameId;
    // Whether the last requested game still has a board screen.
    private boolean gameBoardOpen;

    private boolean queuePendingGameStart(Game game) {
        String gameId = game.gameId;
        if (gameId == null) {
            return false;
        }
        if (pendingGameStart != null && gameId.equals(pendingGameStart.gameId)) {
            return true;
        }
        if (!announcedGameIds.add(gameId) || pendingGameStart != null) {
            return false;
        }
        if (gameBoardOpen && isOngoingGameInProgress()) {
            return false;
        }
        if (loadingGameId != null && (ongoingGameFull == null || !gameBoardOpen)) {
            return false;
        }
        pendingGameStart = new PendingGameStart(game);
        return true;
    }

    /**
     * The pending pairing, left pending. A screen that has to ask before opening the game consumes
     * or dismisses it once the user has answered.
     */
    public PendingGameStart getPendingGameStart() {
        return pendingGameStart;
    }

    /** Leaves the pending game unopened. It is not announced again. */
    public void dismissPendingGameStart() {
        pendingGameStart = null;
    }

    /**
     * Consume the pending pairing, recording it so reconnects don't reopen the same board. Returns
     * null when no foreground navigation is pending.
     */
    public PendingGameStart consumePendingGameStart() {
        PendingGameStart result = pendingGameStart;
        if (result != null) {
            pendingGameStart = null;
            if (result.canOpen()) {
                loadingGameId = result.gameId;
            }
        }
        return result;
    }

    public int getMyTurn() {
        if (ongoingGameFull != null) {
            return ongoingGameFull.white != null
                            && user != null
                            && user.equals(ongoingGameFull.white.id)
                    ? BoardConstants.WHITE
                    : BoardConstants.BLACK;
        } else if (ongoingPuzzle != null) {
            return ongoingPuzzle.puzzle.initialPly % 2 == 1
                    ? BoardConstants.WHITE
                    : BoardConstants.BLACK;
        }
        return BoardConstants.WHITE;
    }

    public String getUser() {
        return user;
    }

    /** Lichess refused a request of this account; signs out only if it also refuses the login. */
    private void checkLogin() {
        if (destroyed
                || user == null
                || authenticationRequest != null
                || !loginCheckLimit.tryStart(SystemClock.elapsedRealtime())) {
            return;
        }
        final Object request = new Object();
        loginCheckRequest = request;
        auth.authenticateWithToken(
                new OAuth2AuthCodePKCE.Callback<String, Exception>() {
                    @Override
                    public void onSuccess(String result) {}

                    @Override
                    public void onError(Exception e) {
                        if (destroyed
                                || user == null
                                || loginCheckRequest != request
                                || authenticationRequest != null
                                || e instanceof Auth.UnreachableException) {
                            return;
                        }
                        loginEnded = true;
                        onAuthenticate(null);
                    }
                });
    }

    /** Returns once whether Lichess ended the login while the account was in use. */
    boolean consumeLoginEnded() {
        boolean ended = loginEnded;
        loginEnded = false;
        return ended;
    }

    private void onAuthenticationFailed(Exception error) {
        if (!(error instanceof Auth.UnreachableException)) {
            onAuthenticate(null);
            return;
        }
        // The token is kept, so that a later resume() can still restore the account.
        authenticationRequest = null;
        endAccountSession();
        user = null;
        if (apiListener != null) {
            apiListener.onAccountUnreachable();
        }
    }

    private void endAccountSession() {
        incomingChallenges = new IncomingChallenges();
        checkingIncomingChallenges = false;
        outgoingChallenges = null;
        seekRequest = null;
        checkingChallenges = false;
        cancellingChallenges = false;
        challengeCheckNeeded = false;
        seekPending = false;
        seekActive = false;
        seekCancelling = false;
        eventStreamOpen = false;
        loadingGameId = null;
        stopGameStream();
        auth.closeStreams();
    }

    private void onAuthenticate(String result) {
        if (destroyed) {
            return;
        }
        authenticationRequest = null;
        if (result == null || (user != null && !user.equalsIgnoreCase(result))) {
            endAccountSession();
        }
        user = result;
        loginCheckRequest = null;
        if (user != null) {
            loginEnded = false;
            loginCheckLimit.reset();
            if (outgoingChallenges == null || !outgoingChallenges.account.equalsIgnoreCase(user)) {
                outgoingChallenges = new OutgoingChallenges(user, auth.savedChallengeIds(user));
                checkingChallenges = false;
                cancellingChallenges = false;
                challengeCheckNeeded = outgoingChallenges.size() > 0;
            }
            event();
        }
        if (apiListener != null) {
            apiListener.onAuthenticate(user);
        }
    }

    private void onGameFinish() {
        Log.d(TAG, exportFullPGN());
        if (apiListener != null) {
            apiListener.onGameFinish();
        }
    }

    private void processGameState(boolean baseline) {
        processingGameUpdate = true;
        try {
            processGameStateUpdate(baseline);
        } finally {
            processingGameUpdate = false;
            if (cancelledPremoves) {
                cancelledPremoves = false;
                reportPremovesCancelled();
            }
        }
    }

    private void processGameStateUpdate(boolean baseline) {
        Log.d(TAG, "processGameState");
        if (ongoingGameFull != null) {
            takebackResponseTracker.update(ongoingGameFull, getMyTurn(), allowTakebacks, baseline);
            LichessGameStateSnapshot snapshot = LichessGameStateSnapshot.from(ongoingGameFull);
            LichessGameStateSnapshot.Transition transition =
                    snapshot.transitionFrom(lastGameStateSnapshot);

            Log.d(TAG, transition.toString());

            if (ongoingGameFull.initialFen.equals("startpos")) {
                resetToStandardPositionWithoutHistory();
            } else {
                loadFENWithoutHistory(ongoingGameFull.initialFen);
            }
            resetForPGN();
            boolean replayedEntireSnapshot = processMoves(snapshot.moves);
            boolean moveNotConfirmed =
                    replayedEntireSnapshot
                            && baseline
                            && resyncingMove
                            && snapshot.samePositionAs(submittedPosition)
                            && snapshot.isStarted();

            if (replayedEntireSnapshot) {
                boolean positionChanged = !snapshot.samePositionAs(lastGameStateSnapshot);
                boolean resynced = baseline && resyncingMove;
                boolean premovesValid = premoves.reconcile(snapshot, getTurn());
                if (resynced && premoves.inFlight()) {
                    discardPremoves();
                }
                if (!premovesValid && snapshot.isStarted()) {
                    reportPremovesCancelled();
                }
                if (isMoveSubmissionPending()
                        && (!snapshot.samePositionAs(submittedPosition)
                                || !snapshot.isStarted()
                                || resynced)) {
                    finishMoveSubmission();
                }
                if (positionChanged || !snapshot.isStarted() || resynced) {
                    clearMovePreview();
                }
                int finalState = snapshot.finalState();
                if (finalState != -1
                        && (finalState != BoardConstants.DRAW_AGREEMENT
                                || !isBoardDetectedDraw())) {
                    setFinalState(finalState);
                }
                refreshPremovePosition();
                dispatchGameStateTransition(snapshot, transition);
                lastGameStateSnapshot = snapshot;
            }
            handleDisabledTakebacks();
            // A move notification already tells board listeners to render the resulting state.
            // Dispatching OnState immediately afterwards would render it a second time and cancel
            // any move animation started by onMoveApplied.
            if (!replayedEntireSnapshot || !transition.moveApplied) {
                dispatchState();
            }

            if (apiListener != null) {
                apiListener.onGameUpdate(ongoingGameFull);
                if (moveNotConfirmed) {
                    apiListener.onMoveSubmissionNotConfirmed();
                }
            }
        }
    }

    private void processPuzzle(boolean solvedCleanly) {
        finishMoveSubmission();
        discardPremoves();
        clearMovePreview();
        Log.d(TAG, "ProcessPuzzle " + ongoingPuzzle);
        if (ongoingPuzzle != null) {
            stopGameStream();
            loadingGameId = null;
            puzzleMoveIndex = 0;
            puzzleSolvedCleanly = solvedCleanly;
            puzzleComputerMovePending = false;
            puzzleMoveFailed = false;
            hasPendingWrongMove = false;
            puzzleHandler.removeCallbacksAndMessages(null);
            resetToStandardPositionWithoutHistory();
            resetPGNHistory();
            String[] allMoves = ongoingPuzzle.game.pgn.split(" ");
            int limit = Math.min(ongoingPuzzle.puzzle.initialPly + 1, allMoves.length);
            for (int i = 0; i < limit; i++) {
                if (!applyPGNMove(allMoves[i])) {
                    Log.d(TAG, "processPuzzle: skipped token " + allMoves[i]);
                }
            }
            dispatchMove(getMyMove());
            dispatchState();
        }
    }

    private boolean processMoves(List<String> moveList) {
        for (String sMove : moveList) {
            if (sMove.length() >= 4) {
                try {
                    String sFrom = sMove.substring(0, 2);
                    String sTo = sMove.substring(2, 4);
                    int from = Pos.fromString(sFrom);
                    int to = Pos.fromString(sTo);

                    Integer promo =
                            sMove.length() == 5
                                    ? Piece.fromUCIPromo(
                                            sMove.substring(4, 5).toLowerCase(Locale.getDefault()))
                                    : null;

                    if (applyServerMove(from, to, promo) == 0) {
                        Log.d(
                                TAG,
                                "Could not make move "
                                        + sMove
                                        + " "
                                        + sFrom
                                        + " "
                                        + sTo
                                        + " => "
                                        + from
                                        + " "
                                        + to);
                        return false;
                    }

                } catch (Exception e) {
                    Log.d(TAG, "Exception processing move " + sMove);
                    return false;
                }
            } else {
                Log.d(TAG, "Invalid move length " + sMove);
                return false;
            }
        }
        return true;
    }

    private void dispatchGameStateTransition(
            LichessGameStateSnapshot snapshot, LichessGameStateSnapshot.Transition transition) {
        if (transition.gameLoaded) {
            if (snapshot.isStarted()) {
                dispatchGameLoaded();
            }
            return;
        }

        if (transition.moveApplied && !snapshot.moves.isEmpty()) {
            dispatchMove(getMyMove());
        } else if (transition.historyPositionChanged) {
            dispatchHistoryPositionChanged(snapshot.moves.size());
        }

        if (transition.resignedColor != -1) {
            dispatchPlayerResigned(transition.resignedColor);
        }
        if (transition.drawEnded && !isBoardDetectedDraw()) {
            dispatchDrawAgreed();
        }
    }

    private boolean isBoardDetectedDraw() {
        int state = getEngineState();
        return state == BoardConstants.DRAW_MATERIAL
                || state == BoardConstants.DRAW_50
                || state == BoardConstants.STALEMATE
                || state == BoardConstants.DRAW_REPEAT;
    }

    public void retryPuzzle() {
        if (ongoingPuzzle == null) {
            return;
        }
        processPuzzle(puzzleSolvedCleanly);
        if (apiListener != null) {
            apiListener.onPuzzleRetried();
        }
    }

    private void undoWrongPuzzleMove() {
        if (ongoingPuzzle == null || !hasPendingWrongMove || puzzleMoveFailed) {
            return;
        }
        if (!discardLastMove()) {
            failPuzzleMove();
            return;
        }
        hasPendingWrongMove = false;
        dispatchState();
    }

    private void resetForPGN() {
        pgnTags.clear();
        pgnTags.put("Event", "Lichess " + (ongoingGameFull.rated ? "rated" : "unrated"));
        pgnTags.put("White", ongoingGameFull.white.name);
        pgnTags.put("Black", ongoingGameFull.black.name);

        boolean isChess960 =
                LichessVariant.toVariant(ongoingGameFull.variant.key) == Variant.CHESS_960;
        boolean hasOwnStartingPosition =
                isChess960 || !ongoingGameFull.initialFen.equals("startpos");
        if (isChess960) {
            pgnTags.put("Variant", Variant.CHESS_960.pgnTag());
        }
        if (hasOwnStartingPosition) {
            pgnTags.put("Setup", "1");
            pgnTags.put("FEN", getFEN());
        }

        resetPGNHistory();
    }
}
