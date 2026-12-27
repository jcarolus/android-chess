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
import jwtc.android.chess.helpers.Utils;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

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
    private final OkHttpClient httpClient = new OkHttpClient();

    /** A move request that has not answered within this time ends as an uncertain submission. */
    static final long MOVE_REQUEST_TIMEOUT_MS = 10000;

    private final OkHttpClient httpMoveClient =
            httpClient
                    .newBuilder()
                    .callTimeout(MOVE_REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .build();
    private final OkHttpClient httpStreamClient =
            new OkHttpClient.Builder()
                    .connectTimeout(30, TimeUnit.SECONDS)
                    .writeTimeout(30, TimeUnit.SECONDS)
                    .readTimeout(0, TimeUnit.MILLISECONDS) // infinite timeout
                    .build();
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
    Long expiresAt;

    public interface AuthResponseHandler {
        default void onOpen() {}

        void onResponse(JsonObject jsonObject);

        void onClose(boolean success);

        default void onClose(boolean success, String error) {
            onClose(success);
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

    public void login(Activity activity) {
        Log.d(TAG, "login");
        oauth.startAuth(activity);
    }

    public void logout() {
        loginRequest = null;
        accessToken = null;
        refreshToken = null;
        // /api/token`, { method: 'DELETE' });
        clearTokens();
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
                        "/api/stream/event",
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
                                            if (eventStream != null && eventStream != self[0]) {
                                                // Replaced by a newer stream; this close is
                                                // intentional.
                                                return;
                                            }
                                            eventStream = null;
                                            responseHandler.onClose(success);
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
                                            if (swissListStream != null
                                                    && swissListStream != self[0]) {
                                                // Replaced by a newer stream; this close is
                                                // intentional.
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
                                            if (swissResultsStream != null
                                                    && swissResultsStream != self[0]) {
                                                // Replaced by a newer stream; this close is
                                                // intentional.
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
                                mainHandler.post(
                                        () -> {
                                            if (gameStream != self[0]) {
                                                // Superseded by a newer game stream; this close is
                                                // intentional.
                                                return;
                                            }
                                            gameStream = null;
                                            responseHandler.onClose(success);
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

    public void move(
            String gameId,
            String move,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        Request request =
                new Request.Builder()
                        .url(LICHESS_HOST + "/api/board/game/" + gameId + "/move/" + move)
                        .addHeader("Accept", "*/*")
                        .addHeader("Authorization", "Bearer " + accessToken)
                        .post(RequestBody.create(new byte[0]))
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

    private void enqueueJsonResponse(
            Request request, OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        enqueueJsonResponse(request, callback, false);
    }

    private void reportUncertainMove(OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback) {
        JsonObject error = new JsonObject();
        error.addProperty("uncertain", true);
        mainHandler.post(() -> callback.onError(error));
    }

    private void enqueueJsonResponse(
            Request request,
            OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject> callback,
            boolean moveRequest) {
        (moveRequest ? httpMoveClient : httpClient)
                .newCall(request)
                .enqueue(
                        new Callback() {
                            @Override
                            public void onFailure(Call call, IOException e) {
                                Log.d(TAG, "onFailure " + e);
                                if (moveRequest) {
                                    reportUncertainMove(callback);
                                }
                            }

                            @Override
                            public void onResponse(Call call, Response response)
                                    throws IOException {
                                if (moveRequest && response.code() >= 500) {
                                    response.close();
                                    reportUncertainMove(callback);
                                    return;
                                }
                                if (!response.isSuccessful()) {
                                    String responseBody = response.body().string();
                                    try {
                                        JsonObject jsonObject =
                                                JsonParser.parseString(responseBody)
                                                        .getAsJsonObject();
                                        mainHandler.post(
                                                () -> {
                                                    callback.onError(jsonObject);
                                                });
                                    } catch (Exception ex) {
                                        if (moveRequest) {
                                            reportUncertainMove(callback);
                                        }
                                        Log.d(
                                                TAG,
                                                "could not parse "
                                                        + response.code()
                                                        + " => "
                                                        + responseBody);
                                    }
                                    return;
                                }
                                Log.d(TAG, "wating for response...");
                                String responseBody = response.body().string();
                                Log.d(TAG, "responseBody " + responseBody);
                                try {
                                    String[] lines = responseBody.split("\r?\n");
                                    for (String line : lines) {
                                        if (line == null || line.trim().isEmpty()) {
                                            continue;
                                        }

                                        JsonObject jsonObject =
                                                JsonParser.parseString(line).getAsJsonObject();
                                        mainHandler.post(
                                                () -> {
                                                    callback.onSuccess(jsonObject);
                                                });
                                    }
                                } catch (Exception ex) {
                                    Log.d(TAG, "Caught " + ex);
                                    if (moveRequest) {
                                        reportUncertainMove(callback);
                                    }
                                }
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
        Log.d(TAG, "get " + path);
        Request.Builder reqBuilder =
                new Request.Builder().url(LICHESS_HOST + path).addHeader("Accept", "*/*").get();

        if (withToken) {
            reqBuilder.addHeader("Authorization", "Bearer " + accessToken);
        }

        httpClient
                .newCall(reqBuilder.build())
                .enqueue(
                        new Callback() {
                            @Override
                            public void onFailure(Call call, IOException e) {
                                Log.d(TAG, "onFailure " + e);
                                mainHandler.post(
                                        () -> {
                                            // callback.onError(e);
                                            // @TODO general error
                                        });
                            }

                            @Override
                            public void onResponse(Call call, Response response)
                                    throws IOException {
                                if (!response.isSuccessful()) {
                                    String responseBody = response.body().string();
                                    try {
                                        JsonObject jsonObject =
                                                JsonParser.parseString(responseBody)
                                                        .getAsJsonObject();
                                        mainHandler.post(
                                                () -> {
                                                    callback.onError(jsonObject);
                                                });
                                    } catch (Exception ex) {
                                        Log.d(
                                                TAG,
                                                "could not parse "
                                                        + response.code()
                                                        + " => "
                                                        + responseBody);
                                    }
                                    return;
                                }
                                Log.d(TAG, "wating for response...");
                                String responseBody = response.body().string();
                                Log.d(TAG, "responseBody " + responseBody);
                                try {
                                    String[] lines = responseBody.split("\r?\n");
                                    for (String line : lines) {
                                        if (line == null || line.trim().isEmpty()) {
                                            continue;
                                        }

                                        JsonObject jsonObject =
                                                JsonParser.parseString(line).getAsJsonObject();
                                        mainHandler.post(
                                                () -> {
                                                    callback.onSuccess(jsonObject);
                                                });
                                    }
                                } catch (Exception ex) {
                                    Log.d(TAG, "Caught " + ex);
                                    mainHandler.post(
                                            () -> {
                                                // callback.onError(ex);
                                                // @TODO another general error
                                            });
                                }
                            }
                        });
    }

    public void getArray(String path, OAuth2AuthCodePKCE.Callback<JsonArray, JsonObject> callback) {
        Log.d(TAG, "getArray " + path);
        Request req =
                new Request.Builder()
                        .url(LICHESS_HOST + path)
                        .addHeader("Accept", "*/*")
                        .addHeader("Authorization", "Bearer " + accessToken)
                        .get()
                        .build();

        httpClient
                .newCall(req)
                .enqueue(
                        new Callback() {
                            @Override
                            public void onFailure(Call call, IOException e) {
                                Log.d(TAG, "getArray onFailure " + e);
                            }

                            @Override
                            public void onResponse(Call call, Response response)
                                    throws IOException {
                                String responseBody = response.body().string();
                                if (!response.isSuccessful()) {
                                    try {
                                        JsonObject jsonObject =
                                                JsonParser.parseString(responseBody)
                                                        .getAsJsonObject();
                                        mainHandler.post(() -> callback.onError(jsonObject));
                                    } catch (Exception ex) {
                                        Log.d(
                                                TAG,
                                                "getArray could not parse "
                                                        + response.code()
                                                        + " => "
                                                        + responseBody);
                                    }
                                    return;
                                }
                                try {
                                    JsonArray jsonArray =
                                            JsonParser.parseString(responseBody).getAsJsonArray();
                                    mainHandler.post(() -> callback.onSuccess(jsonArray));
                                } catch (Exception ex) {
                                    Log.d(TAG, "getArray parse error " + ex);
                                }
                            }
                        });
    }

    public NdJsonStream.Stream openStream(
            String path, Map<String, Object> jsonBody, NdJsonStream.Handler handler) {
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

        return NdJsonStream.readStream("STREAM " + path, httpStreamClient, request, handler);
    }
}
