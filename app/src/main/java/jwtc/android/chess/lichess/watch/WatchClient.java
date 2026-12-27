package jwtc.android.chess.lichess.watch;

import android.os.Handler;
import android.os.Looper;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Screen-owned spectator requests. Closing them never touches the account or playing streams. */
public final class WatchClient implements AutoCloseable {
    public interface StreamListener<T> {
        void onItem(T item);

        void onClosed(int httpStatus);
    }

    private static final ExecutorService EXECUTOR = Executors.newCachedThreadPool();
    private static final OkHttpClient HTTP =
            new OkHttpClient.Builder()
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(75, TimeUnit.SECONDS)
                    .build();
    private final BiFunction<String, String, Request> requests;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Call> calls = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    public WatchClient(BiFunction<String, String, Request> requests) {
        this.requests = requests;
    }

    private void post(Runnable runnable) {
        main.post(
                () -> {
                    if (!closed) {
                        runnable.run();
                    }
                });
    }

    public void json(String path, Consumer<JsonObject> success, Consumer<Integer> failure) {
        read(
                path,
                "application/json",
                response -> {
                    JsonObject json =
                            JsonParser.parseString(response.body().string()).getAsJsonObject();
                    post(() -> success.accept(json));
                },
                failure);
    }

    public void swiss(String id, Consumer<List<WatchGame>> success, Consumer<Integer> failure) {
        String path = "/api/swiss/" + id + "/games?pgnInJson=true&clocks=true&evals=false";
        read(
                path,
                "application/x-ndjson",
                response -> {
                    List<WatchGame> games = new ArrayList<>();
                    BufferedReader reader = new BufferedReader(response.body().charStream());
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.trim().isEmpty()) {
                            WatchGame game =
                                    WatchGame.swiss(JsonParser.parseString(line).getAsJsonObject());
                            if (game.isOngoing()) {
                                games.add(game);
                            }
                        }
                    }
                    post(() -> success.accept(games));
                },
                failure);
    }

    public void round(String id, Consumer<List<WatchGame>> success, Consumer<Integer> failure) {
        read(
                "/api/broadcast/round/" + id + ".pgn?clocks=true&comments=false",
                "application/x-chess-pgn",
                response -> {
                    WatchPgnReader reader = new WatchPgnReader(response.body().charStream());
                    List<WatchGame> games = new ArrayList<>();
                    String pgn;
                    while ((pgn = reader.next()) != null) {
                        games.add(WatchGame.broadcast(pgn));
                    }
                    post(() -> success.accept(games));
                },
                failure);
    }

    public void streamRound(String id, StreamListener<WatchGame> listener) {
        read(
                "/api/stream/broadcast/round/" + id + ".pgn?clocks=true&comments=false",
                "application/x-chess-pgn",
                response -> {
                    WatchPgnReader reader = new WatchPgnReader(response.body().charStream());
                    String pgn;
                    while ((pgn = reader.next()) != null) {
                        WatchGame game = WatchGame.broadcast(pgn);
                        post(() -> listener.onItem(game));
                    }
                    post(() -> listener.onClosed(0));
                },
                listener::onClosed);
    }

    public void streamGame(String id, StreamListener<JsonObject> listener) {
        read(
                "/api/stream/game/" + id,
                "application/x-ndjson",
                response -> {
                    BufferedReader reader =
                            new BufferedReader(
                                    new InputStreamReader(
                                            response.body().byteStream(), StandardCharsets.UTF_8));
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.trim().isEmpty()) {
                            JsonObject frame = JsonParser.parseString(line).getAsJsonObject();
                            post(() -> listener.onItem(frame));
                        }
                    }
                    post(() -> listener.onClosed(0));
                },
                listener::onClosed);
    }

    private interface BodyReader {
        void read(Response response) throws IOException;
    }

    private void read(String path, String accept, BodyReader reader, Consumer<Integer> failure) {
        if (closed) {
            return;
        }
        Call call = HTTP.newCall(requests.apply(path, accept));
        calls.add(call);
        EXECUTOR.execute(
                () -> {
                    try (Response response = call.execute()) {
                        if (!response.isSuccessful()) {
                            int code = response.code();
                            post(() -> failure.accept(code));
                        } else if (response.body() == null) {
                            post(() -> failure.accept(0));
                        } else {
                            reader.read(response);
                        }
                    } catch (IOException | RuntimeException e) {
                        if (!call.isCanceled()) {
                            post(() -> failure.accept(0));
                        }
                    } finally {
                        calls.remove(call);
                    }
                });
    }

    @Override
    public void close() {
        closed = true;
        for (Call call : calls) {
            call.cancel();
        }
        calls.clear();
        main.removeCallbacksAndMessages(null);
    }
}
