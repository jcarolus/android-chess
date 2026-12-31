package jwtc.android.chess.lichess;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.Utils;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

public class Auth {
    private static final String TAG = "lichess.Auth";
    private static final String LICHESS_HOST = "https://lichess.org";
    private static final String CLIENT_ID = "lichess-api-demo"; // "lichess-android-client";
    private static final String[] SCOPES =
            new String[] {
                "board:play",
                "study:read",
                "challenge:read",
                "puzzle:read",
                "puzzle:write",
                "tournament:write",
                "team:read",
                "team:write"
            };
    private static final String PREFS_NAME = "AuthPrefs";
    private static final String KEY_ACCESS_TOKEN = "access_token";
    private static final String KEY_REFRESH_TOKEN = "refresh_token";
    private static final String KEY_EXPIRES_AT = "expires_at";

    private final Context context;
    private final OAuth2AuthCodePKCE oauth;
    private final OkHttpClient httpClient =
            new OkHttpClient.Builder().addInterceptor(this::reportUnauthorized).build();

    /** A move request that has not answered within this time ends as an uncertain submission. */
    static final long MOVE_REQUEST_TIMEOUT_MS = 10000;

    private final OkHttpClient httpMoveClient =
            httpClient
                    .newBuilder()
                    .callTimeout(MOVE_REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .build();
    private final OkHttpClient httpStreamClient =
            new OkHttpClient.Builder()
                    .addInterceptor(this::reportUnauthorized)
                    .connectTimeout(30, TimeUnit.SECONDS)
                    .writeTimeout(30, TimeUnit.SECONDS)
                    .readTimeout(0, TimeUnit.MILLISECONDS) // infinite timeout
                    .build();

    /**
     * For streams on which Lichess sends an empty line at least every 10 seconds: longer silence
     * means that the connection is gone. Challenge streams can be silent for much longer, and the
     * Swiss streams have no such line at all.
     */
    private final OkHttpClient httpKeepAliveStreamClient =
            httpStreamClient.newBuilder().readTimeout(30, TimeUnit.SECONDS).build();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    NdJsonStream.Stream eventStream, gameStream, seekStream, swissListStream, swissResultsStream;
    private final Set<NdJsonStream.Stream> challengeStreams = new HashSet<>();
    private final Map<String, NdJsonStream.Stream> challengeStreamsById = new HashMap<>();
    private final OkHttpClient challengeClient =
            httpClient.newBuilder().callTimeout(30, TimeUnit.SECONDS).build();
    private final OkHttpClient swissCreateClient =
            httpClient
                    .newBuilder()
                    .callTimeout(30, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(false)
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .build();
    private static final String KEY_STUDY_READ = "study_read_authorized";
    private static final String KEY_CHALLENGE_READ = "challenge_read_authorized";
    private Object loginRequest;
    private static final String KEY_LAST_LOGIN_STATE = "last_login_state";
    private String accessToken, refreshToken;
    private Runnable unauthorizedListener;
    Long expiresAt;

    public interface AuthResponseHandler {
        default void onOpen() {}

        void onResponse(JsonObject jsonObject);

        void onClose(boolean success);

        default void onClose(boolean success, String error) {
            onClose(success);
        }

        /** The HTTP status is 0 when there was no answer or the connection broke. */
        default void onClose(boolean success, int httpStatus, String error) {
            onClose(success, error);
        }
    }

    public Auth(Context context) {
        this.context = context;
        String redirectUri =
                "jwtc.android.chess:/oauth2redirect"; // match Android manifest intent filter
        this.oauth =
                new OAuth2AuthCodePKCE(
                        context,
                        LICHESS_HOST + "/oauth",
                        LICHESS_HOST + "/api/token",
                        CLIENT_ID,
                        redirectUri,
                        SCOPES);
    }

    /** Called on the main thread when Lichess answers 401 to a request with the current token. */
    void setUnauthorizedListener(Runnable listener) {
        unauthorizedListener = listener;
    }

    private Response reportUnauthorized(Interceptor.Chain chain) throws IOException {
        String authorization = chain.request().header("Authorization");
        Response response = chain.proceed(chain.request());
        if (response.code() == 401) {
            mainHandler.post(
                    () -> {
                        if (unauthorizedListener != null
                                && accessToken != null
                                && ("Bearer " + accessToken).equals(authorization)) {
                            unauthorizedListener.run();
                        }
                    });
        }
        return response;
    }

    public void login(Activity activity) {
        Log.d(TAG, "login");
        oauth.startAuth(activity);
    }

    public void logout() {
        loginRequest = null;
        if (accessToken != null) {
            revokeToken(accessToken);
        }
        accessToken = null;
        refreshToken = null;
        clearTokens();
    }

    /**
     * Ends the access the token gives to the account. Logging out on this device does not wait for
     * it, and also succeeds without a connection.
     */
    private void revokeToken(String token) {
        Request request =
                new Request.Builder()
                        .url(LICHESS_HOST + "/api/token")
                        .delete()
                        .header("Authorization", "Bearer " + token)
                        .build();
        httpClient
                .newCall(request)
                .enqueue(
                        new Callback() {
                            @Override
                            public void onFailure(Call call, IOException e) {
                                Log.d(TAG, "revokeToken onFailure " + e);
                            }

                            @Override
                            public void onResponse(Call call, Response response) {
                                Log.d(TAG, "revokeToken response " + response.code());
                                response.close();
                            }
                        });
    }

    public void authenticateWithToken(OAuth2AuthCodePKCE.Callback<String, Exception> callback) {
        // Already logged in, authenticate silently
        authenticate(
                new OAuth2AuthCodePKCE.Callback<String, Exception>() {
                    @Override
                    public void onSuccess(String result) {
                        Log.d("Auth", "Restored session for " + result);
                        mainHandler.post(
                                () -> {
                                    callback.onSuccess(result);
                                });
                    }

                    @Override
                    public void onError(Exception e) {
                        Log.w("Auth", "Failed to restore session", e);
                        mainHandler.post(
                                () -> {
                                    callback.onError(e);
                                });
                    }
                });
    }

    public void handleLoginResponse(
            Intent data, OAuth2AuthCodePKCE.Callback<String, Exception> callback) {
        Log.d(TAG, "handleLoginResponse");
        final Object request = new Object();
        loginRequest = request;
        net.openid.appauth.AuthorizationResponse response =
                data == null ? null : net.openid.appauth.AuthorizationResponse.fromIntent(data);
        final String state = response == null ? null : response.state;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (state != null && state.equals(prefs.getString(KEY_LAST_LOGIN_STATE, null))) {
            // A saved activity result may already have completed before activity recreation.
            restoreTokens();
            authenticateWithToken(callback);
            return;
        }

        oauth.handleAuthResponse(
                data,
                new OAuth2AuthCodePKCE.Callback<net.openid.appauth.TokenResponse, Exception>() {
                    @Override
                    public void onSuccess(net.openid.appauth.TokenResponse result) {
                        if (loginRequest != request) {
                            return;
                        }
                        Log.d(TAG, "handleLoginResponse.onSuccess");

                        accessToken = result.accessToken;
                        refreshToken = result.refreshToken;
                        expiresAt = result.accessTokenExpirationTime;

                        saveTokens();
                        prefs.edit().putString(KEY_LAST_LOGIN_STATE, state).apply();
                        authenticate(callback);
                    }

                    @Override
                    public void onError(Exception e) {
                        mainHandler.post(
                                () -> {
                                    callback.onError(e);
                                });
                    }
                });
    }

    public void playing(OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        get("/api/account/playing", callback);
    }

    public void challenge(Map<String, Object> payload, AuthResponseHandler responseHandler) {
        Map<String, Object> body = new HashMap<>(payload);
        Object usernameValue = body.remove("username");
        String username =
                usernameValue instanceof String
                        ? Utils.getTrimmedOrNull((String) usernameValue)
                        : null;
        if (username == null) {
            mainHandler.post(() -> responseHandler.onClose(false));
            return;
        }
        body.put("keepAliveStream", true);
        final NdJsonStream.Stream[] self = new NdJsonStream.Stream[1];
        self[0] =
                openStream(
                        httpStreamClient,
                        "/api/challenge/" + username,
                        body,
                        new NdJsonStream.Handler() {
                            @Override
                            public void onResponse(JsonObject result) {
                                mainHandler.post(
                                        () -> {
                                            if (!challengeStreams.contains(self[0])) {
                                                return;
                                            }
                                            JsonObject detail =
                                                    result.has("challenge")
                                                                    && result.get("challenge")
                                                                            .isJsonObject()
                                                            ? result.getAsJsonObject("challenge")
                                                            : result;
                                            if (detail.has("id")
                                                    && detail.get("id").isJsonPrimitive()) {
                                                challengeStreamsById.put(
                                                        detail.get("id").getAsString(), self[0]);
                                            }
                                            responseHandler.onResponse(result);
                                        });
                            }

                            @Override
                            public void onClose(boolean success) {
                                onClose(success, null);
                            }

                            @Override
                            public void onClose(boolean success, String error) {
                                mainHandler.post(
                                        () -> {
                                            if (!challengeStreams.remove(self[0])) {
                                                return;
                                            }
                                            challengeStreamsById
                                                    .values()
                                                    .removeIf(stream -> stream == self[0]);
                                            responseHandler.onClose(success, error);
                                        });
                            }
                        });
        challengeStreams.add(self[0]);
    }

    public Set<String> savedChallengeIds(String account) {
        return new HashSet<>(
                context.getSharedPreferences("LichessChallenges", Context.MODE_PRIVATE)
                        .getStringSet(account.toLowerCase(Locale.ROOT), new HashSet<>()));
    }

    public void saveChallengeIds(String account, Set<String> ids) {
        context.getSharedPreferences("LichessChallenges", Context.MODE_PRIVATE)
                .edit()
                .putStringSet(account.toLowerCase(Locale.ROOT), new HashSet<>(ids))
                .apply();
    }

    public void challengeStatus(
            String id, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        challengeRequest(id, false, callback);
    }

    public void cancelChallenge(
            String id, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        challengeRequest(id, true, callback);
    }

    public void closeChallengeStream(String id) {
        NdJsonStream.Stream stream = challengeStreamsById.remove(id);
        if (stream != null) {
            challengeStreams.remove(stream);
            stream.close();
        }
    }

    private void challengeRequest(
            String id,
            boolean cancel,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        Request.Builder request =
                new Request.Builder()
                        .url(
                                okhttp3.HttpUrl.get(LICHESS_HOST)
                                        .newBuilder()
                                        .addPathSegment("api")
                                        .addPathSegment("challenge")
                                        .addPathSegment(id)
                                        .addPathSegment(cancel ? "cancel" : "show")
                                        .build())
                        .header("Authorization", "Bearer " + accessToken)
                        .header("Accept", "application/json");
        if (cancel) {
            request.post(RequestBody.create(new byte[0]));
        }
        challengeClient
                .newCall(request.build())
                .enqueue(
                        new Callback() {
                            @Override
                            public void onFailure(Call call, IOException exception) {
                                mainHandler.post(() -> callback.onError(new JsonObject()));
                            }

                            @Override
                            public void onResponse(Call call, Response response) {
                                try (Response closedResponse = response) {
                                    JsonObject result;
                                    String body = response.body().string();
                                    try {
                                        result =
                                                body.trim().isEmpty()
                                                        ? new JsonObject()
                                                        : JsonParser.parseString(body)
                                                                .getAsJsonObject();
                                    } catch (RuntimeException exception) {
                                        if (response.isSuccessful()) {
                                            mainHandler.post(
                                                    () -> callback.onError(new JsonObject()));
                                            return;
                                        }
                                        result = new JsonObject();
                                    }
                                    final JsonObject data = result;
                                    if (response.isSuccessful()) {
                                        mainHandler.post(() -> callback.onSuccess(data));
                                    } else {
                                        data.addProperty("httpStatus", response.code());
                                        mainHandler.post(() -> callback.onError(data));
                                    }
                                } catch (IOException exception) {
                                    mainHandler.post(() -> callback.onError(new JsonObject()));
                                }
                            }
                        });
    }

    public void seek(Map<String, Object> payload, AuthResponseHandler responseHandler) {
        if (seekStream != null) {
            seekStream.close();
        }
        final NdJsonStream.Stream[] self = new NdJsonStream.Stream[1];
        self[0] =
                openStream(
                        httpKeepAliveStreamClient,
                        "/api/board/seek",
                        payload,
                        new NdJsonStream.Handler() {
                            @Override
                            public void onOpen() {
                                mainHandler.post(
                                        () -> {
                                            if (seekStream == self[0]) {
                                                responseHandler.onOpen();
                                            }
                                        });
                            }

                            @Override
                            public void onResponse(JsonObject jsonObject) {
                                mainHandler.post(
                                        () -> {
                                            if (seekStream == self[0]) {
                                                responseHandler.onResponse(jsonObject);
                                            }
                                        });
                            }

                            @Override
                            public void onClose(boolean success) {
                                onClose(success, null);
                            }

                            @Override
                            public void onClose(boolean success, String error) {
                                mainHandler.post(
                                        () -> {
                                            if (seekStream != null && seekStream != self[0]) {
                                                // Replaced by a newer stream; this close is
                                                // intentional.
                                                return;
                                            }
                                            seekStream = null;
                                            responseHandler.onClose(
                                                    success || self[0].isCanceled(), error);
                                        });
                            }
                        });
        seekStream = self[0];
    }

    public void cancelSeek() {
        if (seekStream != null) {
            seekStream.close();
            seekStream = null;
        }
    }

    public void acceptChallenge(
            String challengeId, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        post("/api/challenge/" + challengeId + "/accept", null, callback);
    }

    public void declineChallenge(
            String challengeId, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        post("/api/challenge/" + challengeId + "/decline", null, callback);
    }

    public void event(AuthResponseHandler responseHandler) {
        if (eventStream != null) {
            eventStream.close();
        }
        final NdJsonStream.Stream[] self = new NdJsonStream.Stream[1];
        self[0] =
                openStream(
                        httpKeepAliveStreamClient,
                        "/api/stream/event",
                        null,
                        new NdJsonStream.Handler() {
                            @Override
                            public void onOpen() {
                                mainHandler.post(
                                        () -> {
                                            if (eventStream == self[0]) {
                                                responseHandler.onOpen();
                                            }
                                        });
                            }

                            @Override
                            public void onResponse(JsonObject jsonObject) {
                                mainHandler.post(
                                        () -> {
                                            responseHandler.onResponse(jsonObject);
                                        });
                            }

                            @Override
                            public void onClose(boolean success) {
                                onClose(success, 0, null);
                            }

                            @Override
                            public void onClose(boolean success, int httpStatus, String error) {
                                mainHandler.post(
                                        () -> {
                                            if (eventStream != null && eventStream != self[0]) {
                                                // Replaced by a newer stream; this close is
                                                // intentional.
                                                return;
                                            }
                                            eventStream = null;
                                            responseHandler.onClose(success, httpStatus, error);
                                        });
                            }
                        });
        eventStream = self[0];
    }

    // --- Teams & Swiss tournaments ---

    public void teamsOfUser(
            String username, OAuth2AuthCodePKCE.Callback<JsonArray, JsonObject> callback) {
        getArray("/api/team/of/" + username, callback);
    }

    public void allTeams(
            int page, String search, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        String path;
        if (search != null && !search.trim().isEmpty()) {
            String text;
            try {
                text = URLEncoder.encode(search.trim(), "UTF-8");
            } catch (java.io.UnsupportedEncodingException e) {
                text = search.trim();
            }
            path = "/api/team/search?text=" + text + "&page=" + page;
        } else {
            path = "/api/team/all?page=" + page;
        }
        get(path, callback);
    }

    public void joinTeam(
            String teamId,
            Map<String, Object> body,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        enqueueJsonResponse(
                LichessWriteRequestFactory.teamJoin(LICHESS_HOST, accessToken, teamId, body),
                callback);
    }

    public void quitTeam(
            String teamId, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        enqueueJsonResponse(
                LichessWriteRequestFactory.teamQuit(LICHESS_HOST, accessToken, teamId), callback);
    }

    public void teamSwiss(String teamId, String status, AuthResponseHandler responseHandler) {
        if (swissListStream != null) {
            swissListStream.close();
        }
        final NdJsonStream.Stream[] self = new NdJsonStream.Stream[1];
        self[0] =
                openStream(
                        httpStreamClient,
                        "/api/team/" + teamId + "/swiss?status=" + status,
                        null,
                        new NdJsonStream.Handler() {
                            @Override
                            public void onResponse(JsonObject jsonObject) {
                                mainHandler.post(
                                        () -> {
                                            responseHandler.onResponse(jsonObject);
                                        });
                            }

                            @Override
                            public void onClose(boolean success) {
                                mainHandler.post(
                                        () -> {
                                            if (swissListStream != self[0]) {
                                                // Replaced or closed on purpose.
                                                return;
                                            }
                                            // Clear the reference to this (now finished) stream
                                            // first, so that if
                                            // responseHandler.onClose() chains a new stream into
                                            // swissListStream
                                            // (as fetchTeamSwiss does), that reference survives and
                                            // stays cancellable.
                                            swissListStream = null;
                                            responseHandler.onClose(success);
                                        });
                            }
                        });
        swissListStream = self[0];
    }

    public void swissInfo(String id, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        get("/api/swiss/" + id, callback);
    }

    public void swissResults(String id, AuthResponseHandler responseHandler) {
        if (swissResultsStream != null) {
            swissResultsStream.close();
        }
        final NdJsonStream.Stream[] self = new NdJsonStream.Stream[1];
        self[0] =
                openStream(
                        httpStreamClient,
                        "/api/swiss/" + id + "/results?nb=50",
                        null,
                        new NdJsonStream.Handler() {
                            @Override
                            public void onResponse(JsonObject jsonObject) {
                                mainHandler.post(
                                        () -> {
                                            responseHandler.onResponse(jsonObject);
                                        });
                            }

                            @Override
                            public void onClose(boolean success) {
                                mainHandler.post(
                                        () -> {
                                            if (swissResultsStream != self[0]) {
                                                // Replaced or closed on purpose.
                                                return;
                                            }
                                            swissResultsStream = null;
                                            responseHandler.onClose(success);
                                        });
                            }
                        });
        swissResultsStream = self[0];
    }

    /** Creation is not idempotent: never retry a request whose outcome is unknown. */
    public void createSwiss(
            String teamId,
            Map<String, Object> fields,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        Request request =
                LichessWriteRequestFactory.swissCreate(LICHESS_HOST, accessToken, teamId, fields);
        swissCreateClient
                .newCall(request)
                .enqueue(
                        new Callback() {
                            private void uncertain() {
                                JsonObject error = new JsonObject();
                                error.addProperty("uncertain", true);
                                mainHandler.post(() -> callback.onError(error));
                            }

                            @Override
                            public void onFailure(Call call, IOException e) {
                                uncertain();
                            }

                            @Override
                            public void onResponse(Call call, Response response) {
                                try (Response closed = response) {
                                    if (closed.code() >= 500) {
                                        uncertain();
                                        return;
                                    }
                                    JsonObject result;
                                    try {
                                        result =
                                                JsonParser.parseString(closed.body().string())
                                                        .getAsJsonObject();
                                    } catch (RuntimeException e) {
                                        if (closed.isSuccessful()) {
                                            uncertain();
                                            return;
                                        }
                                        result = new JsonObject();
                                        result.addProperty("error", "HTTP " + closed.code());
                                    }
                                    final JsonObject body = result;
                                    if (closed.isSuccessful()) {
                                        if (!body.has("id")
                                                || !body.get("id").isJsonPrimitive()
                                                || body.get("id").getAsString().isEmpty()) {
                                            uncertain();
                                            return;
                                        }
                                        mainHandler.post(() -> callback.onSuccess(body));
                                    } else {
                                        mainHandler.post(() -> callback.onError(body));
                                    }
                                } catch (IOException e) {
                                    uncertain();
                                }
                            }
                        });
    }

    public void joinSwiss(
            String id,
            Map<String, Object> body,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        enqueueJsonResponse(
                LichessWriteRequestFactory.swissJoin(LICHESS_HOST, accessToken, id, body),
                callback);
    }

    public void withdrawSwiss(
            String id, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        enqueueJsonResponse(
                LichessWriteRequestFactory.swissWithdraw(LICHESS_HOST, accessToken, id), callback);
    }

    public void puzzleBatchSelect(
            String angle,
            Integer nb,
            String difficulty,
            String color,
            boolean withToken,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        StringBuilder path = new StringBuilder("/api/puzzle/batch/");
        path.append(angle);
        String queryAppend = "?";
        if (nb != null) {
            path.append(queryAppend).append("nb=").append(nb);
            queryAppend = "&";
        }
        if (difficulty != null && !difficulty.isEmpty()) {
            path.append(queryAppend).append("difficulty=").append(difficulty);
            queryAppend = "&";
        }
        if (color != null && !color.isEmpty()) {
            path.append(queryAppend).append("color=").append(color);
        }
        get(path.toString(), withToken, callback);
    }

    public void puzzleBatchSolve(
            String angle,
            int nb,
            Map<String, Object> payload,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        String path = "/api/puzzle/batch/" + angle + "?nb=" + nb;
        post(path, payload, callback);
    }

    public void game(String gameId, AuthResponseHandler responseHandler) {
        closeGameStream();
        // Check stream identity on the main thread because callbacks can outlive a canceled call.
        final NdJsonStream.Stream[] self = new NdJsonStream.Stream[1];
        self[0] =
                openStream(
                        httpKeepAliveStreamClient,
                        "/api/board/game/stream/" + gameId,
                        null,
                        new NdJsonStream.Handler() {
                            @Override
                            public void onResponse(JsonObject jsonObject) {
                                String type = jsonObject.get("type").getAsString();
                                if (type.equals("gameFull") || type.equals("gameState")) {
                                    mainHandler.post(
                                            () -> {
                                                if (gameStream == self[0]) {
                                                    responseHandler.onResponse(jsonObject);
                                                }
                                            });
                                }
                            }

                            @Override
                            public void onClose(boolean success) {
                                onClose(success, 0, null);
                            }

                            @Override
                            public void onClose(boolean success, int httpStatus, String error) {
                                mainHandler.post(
                                        () -> {
                                            if (gameStream != self[0]) {
                                                // Superseded by a newer game stream; this close is
                                                // intentional.
                                                return;
                                            }
                                            gameStream = null;
                                            responseHandler.onClose(success, httpStatus, error);
                                        });
                            }
                        });
        gameStream = self[0];
    }

    void closeGameStream() {
        if (gameStream != null) {
            gameStream.close();
            gameStream = null;
        }
    }

    /**
     * A move has no content. Being one-shot keeps OkHttp from sending it again when the connection
     * breaks before the answer: the move may have been played, which only the game stream tells.
     */
    private static final class MoveRequestBody extends RequestBody {
        @Override
        public MediaType contentType() {
            return null;
        }

        @Override
        public long contentLength() {
            return 0;
        }

        @Override
        public boolean isOneShot() {
            return true;
        }

        @Override
        public void writeTo(BufferedSink sink) {}
    }

    public void move(
            String gameId,
            String move,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        Request request =
                new Request.Builder()
                        .url(LICHESS_HOST + "/api/board/game/" + gameId + "/move/" + move)
                        .addHeader("Accept", "*/*")
                        .addHeader("Authorization", "Bearer " + accessToken)
                        .post(new MoveRequestBody())
                        .build();
        enqueueJsonResponse(request, callback, true);
    }

    public void resign(
            String gameId, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        post("/api/board/game/" + gameId + "/resign", null, callback);
    }

    public void abort(String gameId, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        post("/api/board/game/" + gameId + "/abort", null, callback);
    }

    public void draw(
            String gameId,
            String accept /* yes|no*/,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        post("/api/board/game/" + gameId + "/draw/" + accept, null, callback);
    }

    public void takeback(
            String gameId,
            boolean accept,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        post("/api/board/game/" + gameId + "/takeback/" + (accept ? "yes" : "no"), null, callback);
    }

    public boolean hasWatchScope() {
        return hasAccessToken()
                && context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .getBoolean(KEY_STUDY_READ, false);
    }

    public jwtc.android.chess.lichess.watch.WatchClient watchClient() {
        return new jwtc.android.chess.lichess.watch.WatchClient(
                (path, accept) ->
                        new Request.Builder()
                                .url(LICHESS_HOST + path)
                                .header("Authorization", "Bearer " + accessToken)
                                .header("Accept", accept)
                                .build());
    }

    public boolean hasAccessToken() {
        return accessToken != null;
    }

    /** Lichess gave no verdict on the token, so the account may well still be signed in. */
    static final class UnreachableException extends IOException {
        UnreachableException(Exception cause) {
            super(cause);
        }
    }

    /** Fails with {@link UnreachableException} unless Lichess itself rejected the token. */
    public void authenticate(OAuth2AuthCodePKCE.Callback<String, Exception> callback) {
        Request req =
                new Request.Builder()
                        .url(LICHESS_HOST + "/api/account")
                        .addHeader("Authorization", "Bearer " + accessToken)
                        .build();

        httpClient
                .newCall(req)
                .enqueue(
                        new Callback() {
                            private void fail(Exception e) {
                                mainHandler.post(() -> callback.onError(e));
                            }

                            @Override
                            public void onFailure(Call call, IOException e) {
                                fail(new UnreachableException(e));
                            }

                            @Override
                            public void onResponse(Call call, Response response) {
                                try (Response closed = response) {
                                    if (closed.code() == 401) {
                                        fail(new IOException("HTTP 401"));
                                        return;
                                    }
                                    if (!closed.isSuccessful()) {
                                        fail(
                                                new UnreachableException(
                                                        new IOException("HTTP " + closed.code())));
                                        return;
                                    }
                                    String json = closed.body().string();
                                    Log.d(TAG, json);
                                    String id =
                                            JsonParser.parseString(json)
                                                    .getAsJsonObject()
                                                    .get("id")
                                                    .getAsString();
                                    mainHandler.post(() -> callback.onSuccess(id));
                                } catch (IOException | RuntimeException e) {
                                    // For example the sign-in page of a public network.
                                    fail(new UnreachableException(e));
                                }
                            }
                        });
    }

    public void saveTokens() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CHALLENGE_READ, true)
                .putBoolean(KEY_STUDY_READ, true)
                .putString(KEY_ACCESS_TOKEN, accessToken)
                .putString(KEY_REFRESH_TOKEN, refreshToken)
                .putLong(KEY_EXPIRES_AT, expiresAt != null ? expiresAt : 0L)
                .apply();
    }

    public void clearTokens() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply();
    }

    public void restoreTokens() {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        accessToken =
                prefs.getBoolean(KEY_CHALLENGE_READ, false)
                        ? prefs.getString(KEY_ACCESS_TOKEN, null)
                        : null;
        expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L);
        if (expiresAt > 0 && System.currentTimeMillis() > expiresAt) {
            accessToken = null; // expired, force refresh or re-login
        }
    }

    public void closeStreams() {
        Log.d(TAG, "closeStreams");
        closeGameStream();
        if (eventStream != null) {
            eventStream.close();
            eventStream = null;
        }
        Set<NdJsonStream.Stream> streams = new HashSet<>(challengeStreams);
        challengeStreams.clear();
        challengeStreamsById.clear();
        for (NdJsonStream.Stream stream : streams) {
            stream.close();
        }
        if (seekStream != null) {
            seekStream.close();
            seekStream = null;
        }
        if (swissListStream != null) {
            swissListStream.close();
            swissListStream = null;
        }
        if (swissResultsStream != null) {
            swissResultsStream.close();
            swissResultsStream = null;
        }
    }

    public void destroy() {
        loginRequest = null;
        closeStreams();
        oauth.dispose();
    }

    public void post(
            String path,
            Map<String, Object> jsonBody,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        post(path, jsonBody, true, callback);
    }

    public void post(
            String path,
            Map<String, Object> jsonBody,
            boolean withToken,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        Log.d(TAG, "post " + path);
        Request.Builder reqBuilder =
                new Request.Builder().url(LICHESS_HOST + path).addHeader("Accept", "*/*");

        if (withToken) {
            reqBuilder.addHeader("Authorization", "Bearer " + accessToken);
        }

        if (jsonBody != null) {
            String json = new Gson().toJson(jsonBody);
            RequestBody body =
                    RequestBody.create(json, MediaType.get("application/json; charset=utf-8"));
            reqBuilder.post(body);
        } else {
            reqBuilder.post(RequestBody.create(new byte[0]));
        }

        enqueueJsonResponse(reqBuilder.build(), callback);
    }

    /** Reads a successful response body; throws when it is not what the request asked for. */
    private interface BodyParser<T> {
        T parse(String body);
    }

    private void enqueueJsonResponse(
            Request request, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        enqueueJsonResponse(request, callback, false);
    }

    private void enqueueJsonResponse(
            Request request,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback,
            boolean moveRequest) {
        enqueue(
                request,
                body ->
                        body.trim().isEmpty()
                                ? new JsonObject()
                                : JsonParser.parseString(body).getAsJsonObject(),
                callback,
                moveRequest);
    }

    /**
     * Ends every request with exactly one callback on the main thread. A failure without a readable
     * answer from Lichess gets a message for the user, or is marked uncertain for a move, which may
     * have been played all the same. The error holds the "httpStatus", which is 0 without an
     * answer.
     */
    private <T> void enqueue(
            Request request,
            BodyParser<T> parser,
            OAuth2AuthCodePKCE.Callback<T, JsonObject> callback,
            boolean moveRequest) {
        (moveRequest ? httpMoveClient : httpClient)
                .newCall(request)
                .enqueue(
                        new Callback() {
                            private void failWithoutAnswer(int httpStatus) {
                                JsonObject error = new JsonObject();
                                error.addProperty("httpStatus", httpStatus);
                                if (moveRequest) {
                                    error.addProperty("uncertain", true);
                                } else {
                                    error.addProperty(
                                            "error",
                                            context.getString(R.string.lichess_unreachable));
                                }
                                mainHandler.post(() -> callback.onError(error));
                            }

                            @Override
                            public void onFailure(Call call, IOException e) {
                                Log.d(TAG, "onFailure " + e);
                                failWithoutAnswer(0);
                            }

                            @Override
                            public void onResponse(Call call, Response response) {
                                T result;
                                try (Response closed = response) {
                                    if (moveRequest && closed.code() >= 500) {
                                        failWithoutAnswer(closed.code());
                                        return;
                                    }
                                    String body = closed.body().string();
                                    Log.d(TAG, "response " + closed.code() + " " + body);
                                    if (!closed.isSuccessful()) {
                                        JsonObject error =
                                                JsonParser.parseString(body).getAsJsonObject();
                                        error.addProperty("httpStatus", closed.code());
                                        mainHandler.post(() -> callback.onError(error));
                                        return;
                                    }
                                    result = parser.parse(body);
                                } catch (IOException | RuntimeException e) {
                                    Log.d(TAG, "Unusable response " + e);
                                    failWithoutAnswer(response.code());
                                    return;
                                }
                                mainHandler.post(() -> callback.onSuccess(result));
                            }
                        });
    }

    public void get(String path, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        get(path, true, callback);
    }

    public void get(
            String path,
            boolean withToken,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        enqueueJsonResponse(getRequest(path, withToken), callback);
    }

    public void getArray(String path, OAuth2AuthCodePKCE.Callback<JsonArray, JsonObject> callback) {
        enqueue(
                getRequest(path, true),
                body -> JsonParser.parseString(body).getAsJsonArray(),
                callback,
                false);
    }

    private Request getRequest(String path, boolean withToken) {
        Log.d(TAG, "get " + path);
        Request.Builder reqBuilder =
                new Request.Builder().url(LICHESS_HOST + path).addHeader("Accept", "*/*").get();
        if (withToken) {
            reqBuilder.addHeader("Authorization", "Bearer " + accessToken);
        }
        return reqBuilder.build();
    }

    private NdJsonStream.Stream openStream(
            OkHttpClient client,
            String path,
            Map<String, Object> jsonBody,
            NdJsonStream.Handler handler) {
        Log.d(TAG, "openStream " + path);
        Request.Builder reqBuilder =
                new Request.Builder()
                        .url(LICHESS_HOST + path)
                        .addHeader("Authorization", "Bearer " + accessToken)
                        .addHeader("Accept", "*/*");

        if (jsonBody != null) {
            String json = new Gson().toJson(jsonBody);
            Log.d(TAG, "post body " + json);
            RequestBody body =
                    RequestBody.create(json, MediaType.get("application/json; charset=utf-8"));
            reqBuilder.post(body);
        }

        Request request = reqBuilder.build();

        return NdJsonStream.readStream("STREAM " + path, client, request, handler);
    }
}
