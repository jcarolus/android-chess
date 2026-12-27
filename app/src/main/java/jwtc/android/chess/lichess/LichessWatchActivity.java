package jwtc.android.chess.lichess;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.SimpleAdapter;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.lichess.models.SwissTournament;
import jwtc.android.chess.lichess.watch.BroadcastSearch;
import jwtc.android.chess.lichess.watch.SwissGames;
import jwtc.android.chess.lichess.watch.WatchAccess;
import jwtc.android.chess.lichess.watch.WatchClient;
import jwtc.android.chess.lichess.watch.WatchGame;
import jwtc.android.chess.views.SearchFieldView;

/** Official broadcast discovery, or ongoing and completed games from a Swiss tournament. */
public class LichessWatchActivity extends LichessBaseActivity {
    public static final String EXTRA_SWISS_ID = "watchSwissId";
    private static final String EXTRA_PLAYER = "watchPlayer";
    private static final String EXTRA_SWISS_FINISHED = "watchSwissFinished";
    private static final String EXTRA_SWISS_NAME = "watchSwissName";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WatchClient client;
    private TextView title, status;
    private SearchFieldView search;
    private Spinner roundPicker;
    private ListView list;
    private SimpleAdapter adapter;
    private final List<Map<String, String>> rows = new ArrayList<>();
    private final List<JsonObject> events = new ArrayList<>();
    private final List<WatchGame> games = new ArrayList<>();
    private final List<JsonObject> rounds = new ArrayList<>();
    private String swissId, player, tournamentId, tournamentName, roundId;

    /** The submitted search, or null while browsing all broadcasts. */
    private String query;

    private int page = 1;
    private boolean morePages, loading, bindingRounds, autoOpen, swissFinished;
    private int restoreScroll;
    private final Runnable refresh = () -> load();

    public static Intent swissIntent(Context context, SwissTournament tournament, String player) {
        return new Intent(context, LichessWatchActivity.class)
                .putExtra(EXTRA_SWISS_ID, tournament.id)
                .putExtra(EXTRA_SWISS_NAME, tournament.name)
                .putExtra(EXTRA_SWISS_FINISHED, "finished".equals(tournament.status))
                .putExtra(EXTRA_PLAYER, player);
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.lichess_watch_list);
        ActivityHelper.fixPaddings(this, findViewById(R.id.WatchListRoot));
        title = findViewById(R.id.WatchTitle);
        status = findViewById(R.id.WatchStatus);
        search = findViewById(R.id.WatchSearch);
        roundPicker = findViewById(R.id.WatchRounds);
        list = findViewById(R.id.WatchList);
        adapter =
                new SimpleAdapter(
                        this,
                        rows,
                        android.R.layout.simple_list_item_2,
                        new String[] {"title", "detail"},
                        new int[] {android.R.id.text1, android.R.id.text2});
        list.setAdapter(adapter);
        list.setOnScrollListener(
                new AbsListView.OnScrollListener() {
                    public void onScrollStateChanged(AbsListView view, int state) {}

                    public void onScroll(AbsListView view, int first, int visible, int total) {
                        if (!loading) {
                            restoreScroll = first;
                        }
                    }
                });
        swissId = getIntent().getStringExtra(EXTRA_SWISS_ID);
        player = getIntent().getStringExtra(EXTRA_PLAYER);
        swissFinished = getIntent().getBooleanExtra(EXTRA_SWISS_FINISHED, false);
        tournamentName = getIntent().getStringExtra(EXTRA_SWISS_NAME);
        autoOpen = state == null && player != null;
        if (state != null) {
            tournamentId = state.getString("tour");
            tournamentName = state.getString("tourName");
            roundId = state.getString("round");
            query = state.getString("query");
            page = state.getInt("page", 1);
            restoreScroll = state.getInt("scroll");
        }
        search.setOnSearchListener(
                text -> {
                    if (!text.isEmpty()) {
                        search(text);
                    } else if (query != null) {
                        search(null);
                    }
                });
        findViewById(R.id.WatchRefresh).setOnClickListener(v -> load());
        findViewById(R.id.WatchPreviousPage)
                .setOnClickListener(
                        v -> {
                            page--;
                            load();
                        });
        findViewById(R.id.WatchNextPage)
                .setOnClickListener(
                        v -> {
                            page++;
                            load();
                        });
        roundPicker.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(
                            AdapterView<?> parent, View view, int position, long id) {
                        if (!bindingRounds && position < rounds.size()) {
                            String selected = WatchGame.string(rounds.get(position), "id");
                            if (!selected.equals(roundId)) {
                                roundId = selected;
                                restoreScroll = 0;
                                load();
                            }
                        }
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {}
                });
        list.setOnItemClickListener(
                (parent, view, position, id) -> {
                    restoreScroll = list.getFirstVisiblePosition();
                    if (tournamentId == null && swissId == null) {
                        JsonObject event = events.get(position);
                        JsonObject tour = event.getAsJsonObject("tour");
                        tournamentId = WatchGame.string(tour, "id");
                        tournamentName = WatchGame.string(tour, "name");
                        JsonObject round = event.getAsJsonObject("round");
                        // A search result may carry a later round, so let the event choose one.
                        roundId =
                                round == null || query != null
                                        ? null
                                        : WatchGame.string(round, "id");
                        restoreScroll = 0;
                        search.hideKeyboard();
                        load();
                    } else if (position < games.size()) {
                        openGame(games.get(position));
                    }
                });
        getOnBackPressedDispatcher()
                .addCallback(
                        this,
                        new OnBackPressedCallback(true) {
                            @Override
                            public void handleOnBackPressed() {
                                if (swissId == null && tournamentId != null) {
                                    cancelRequests();
                                    tournamentId = roundId = null;
                                    rounds.clear();
                                    restoreScroll = 0;
                                    createClient();
                                    load();
                                } else {
                                    finish();
                                }
                            }
                        });
    }

    @Override
    public void onAuthenticate(String user) {
        if (!isLichessResumed()) {
            return;
        }
        if (user == null) {
            finish();
        } else {
            onLichessApiConnected(lichessApi);
        }
    }

    @Override
    public void onGameInit() {
        // Leave pending own-game navigation for the playing screens or lobby.
    }

    @Override
    protected void onLichessApiConnected(LichessApi api) {
        createClient();
        load();
    }

    private void createClient() {
        if (client == null && lichessApi != null) {
            client = lichessApi.watchClient();
        }
    }

    private void cancelRequests() {
        handler.removeCallbacksAndMessages(null);
        if (client != null) {
            client.close();
            client = null;
        }
        loading = false;
    }

    @Override
    protected void onPause() {
        cancelRequests();
        super.onPause();
    }

    @Override
    public void onLichessApiLost() {
        cancelRequests();
        super.onLichessApiLost();
        status.setText(R.string.lichess_service_unavailable);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("tour", tournamentId);
        state.putString("tourName", tournamentName);
        state.putString("round", roundId);
        state.putString("query", query);
        state.putInt("page", page);
        state.putInt("scroll", list.getFirstVisiblePosition());
    }

    private void search(String text) {
        cancelRequests();
        query = text;
        page = 1;
        restoreScroll = 0;
        events.clear();
        rows.clear();
        adapter.notifyDataSetChanged();
        createClient();
        load();
    }

    private void load() {
        if (client == null || loading || !isLichessResumed()) {
            return;
        }
        handler.removeCallbacks(refresh);
        loading = true;
        list.setEnabled(false);
        roundPicker.setEnabled(false);
        findViewById(R.id.WatchPreviousPage).setEnabled(false);
        findViewById(R.id.WatchNextPage).setEnabled(false);
        status.setText(R.string.watch_loading);
        findViewById(R.id.WatchRefresh).setEnabled(false);
        boolean root = swissId == null && tournamentId == null;
        search.setVisibility(root ? View.VISIBLE : View.GONE);
        roundPicker.setVisibility(!root && swissId == null ? View.VISIBLE : View.GONE);
        findViewById(R.id.WatchPaging).setVisibility(root ? View.VISIBLE : View.GONE);
        title.setText(
                swissId != null
                        ? tournamentName == null
                                ? getString(R.string.watch_swiss_games)
                                : tournamentName
                        : root ? getString(R.string.watch_games) : tournamentName);
        if (swissId != null) {
            client.swiss(swissId, this::showGames, this::failed);
        } else if (root && query != null) {
            client.json(
                    "/api/broadcast/search?q=" + Uri.encode(query) + "&page=" + page,
                    this::showSearchResults,
                    this::failed);
        } else if (root) {
            client.json("/api/broadcast/top?page=" + page, this::showEvents, this::failed);
        } else if (rounds.isEmpty()) {
            client.json("/api/broadcast/" + tournamentId, this::showTournament, this::failed);
        } else {
            client.round(roundId, this::showGames, this::failed);
        }
    }

    private void showEvents(JsonObject response) {
        events.clear();
        rows.clear();
        appendEvents(response.getAsJsonArray("active"), true);
        JsonObject past = response.getAsJsonObject("past");
        morePages = hasNextPage(past);
        if (past != null) {
            appendEvents(past.getAsJsonArray("currentPageResults"), false);
        }
        findViewById(R.id.WatchPreviousPage).setEnabled(page > 1);
        findViewById(R.id.WatchNextPage).setEnabled(morePages);
        finishLoad();
    }

    private boolean hasNextPage(JsonObject results) {
        return page < 20
                && results != null
                && results.has("nextPage")
                && !results.get("nextPage").isJsonNull();
    }

    private void showSearchResults(JsonObject response) {
        events.clear();
        rows.clear();
        morePages = hasNextPage(response);
        long now = System.currentTimeMillis();
        for (JsonElement element : response.getAsJsonArray("currentPageResults")) {
            JsonObject event = element.getAsJsonObject();
            JsonObject tour = event.getAsJsonObject("tour");
            List<String> details = new ArrayList<>();
            switch (BroadcastSearch.status(event, now)) {
                case UPCOMING:
                    details.add(getString(R.string.watch_upcoming));
                    break;
                case ONGOING:
                    details.add(getString(R.string.watch_ongoing));
                    break;
                case FINISHED:
                    details.add(getString(R.string.watch_finished));
                    break;
                default:
                    break;
            }
            long[] dates = BroadcastSearch.dates(tour);
            if (dates != null) {
                // An end at exactly midnight would be shown as the day before.
                details.add(
                        DateUtils.formatDateRange(
                                this,
                                dates[0],
                                dates[1] + 1000,
                                DateUtils.FORMAT_SHOW_DATE
                                        | DateUtils.FORMAT_SHOW_YEAR
                                        | DateUtils.FORMAT_ABBREV_MONTH));
            }
            events.add(event);
            addRow(WatchGame.string(tour, "name"), TextUtils.join(" · ", details));
        }
        finishLoad();
    }

    private void appendEvents(JsonArray array, boolean active) {
        if (array == null) {
            return;
        }
        // Keep Lichess's featured order within each group; place live events before upcoming ones.
        for (int group = 0; group < (active ? 2 : 1); group++) {
            for (JsonElement element : array) {
                JsonObject event = element.getAsJsonObject();
                JsonObject round = event.getAsJsonObject("round");
                boolean live =
                        round != null
                                && round.has("ongoing")
                                && round.get("ongoing").getAsBoolean();
                if (active && live != (group == 0)) {
                    continue;
                }
                JsonObject tour = event.getAsJsonObject("tour");
                List<String> details = new ArrayList<>();
                details.add(
                        getString(
                                active
                                        ? live ? R.string.watch_live : R.string.watch_upcoming
                                        : R.string.watch_finished));
                if (round != null) {
                    details.add(WatchGame.string(round, "name"));
                    if (round.has("startsAt") && !round.get("startsAt").isJsonNull()) {
                        details.add(
                                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                        .format(new Date(round.get("startsAt").getAsLong())));
                    }
                }
                events.add(event);
                addRow(WatchGame.string(tour, "name"), TextUtils.join(" · ", details));
            }
        }
    }

    private void showTournament(JsonObject response) {
        rounds.clear();
        JsonArray array = response.getAsJsonArray("rounds");
        if (array != null) {
            for (JsonElement element : array) {
                rounds.add(element.getAsJsonObject());
            }
        }
        String defaultRound = WatchGame.string(response, "defaultRoundId");
        if (roundId == null || roundId.isEmpty()) {
            roundId = defaultRound;
        }
        if (rounds.isEmpty()) {
            rows.clear();
            finishLoad();
            return;
        }
        List<String> names = new ArrayList<>();
        int selected = 0;
        for (int i = 0; i < rounds.size(); i++) {
            names.add(WatchGame.string(rounds.get(i), "name"));
            if (WatchGame.string(rounds.get(i), "id").equals(roundId)) {
                selected = i;
            }
        }
        roundId = WatchGame.string(rounds.get(selected), "id");
        bindingRounds = true;
        roundPicker.setAdapter(
                new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        roundPicker.setSelection(selected);
        bindingRounds = false;
        client.round(roundId, this::showGames, this::failed);
    }

    private void showGames(List<WatchGame> received) {
        games.clear();
        games.addAll(
                swissId == null
                        ? BroadcastSearch.matchesFirst(received, query)
                        : SwissGames.select(received, player));
        rows.clear();
        for (WatchGame game : games) {
            String result = game.document.result == null ? "*" : game.document.result;
            Long white = game.clock(true), black = game.clock(false);
            String clocks =
                    white == null && black == null
                            ? ""
                            : " · " + clock(white) + " / " + clock(black);
            String detail = (game.isOngoing() ? getString(R.string.watch_live) : result) + clocks;
            String round = game.document.tags.get("Round");
            if (swissId != null && round != null && !round.isEmpty() && !"?".equals(round)) {
                detail = getString(R.string.watch_game_round, round) + " · " + detail;
            }
            addRow(game.player("white") + " — " + game.player("black"), detail);
        }
        finishLoad();
        if (autoOpen) {
            autoOpen = false;
            for (WatchGame game : games) {
                if (game.isOngoing() && game.isOwnGame(player)) {
                    openGame(game);
                    return;
                }
            }
        }
    }

    static String clock(Long millis) {
        if (millis == null) {
            return "—";
        }
        long seconds = Math.max(0, millis / 1000);
        return String.format(java.util.Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60);
    }

    private void addRow(String heading, String detail) {
        Map<String, String> row = new HashMap<>();
        row.put("title", heading);
        row.put("detail", detail);
        rows.add(row);
    }

    private void finishLoad() {
        loading = false;
        list.setEnabled(true);
        roundPicker.setEnabled(true);
        findViewById(R.id.WatchPreviousPage).setEnabled(page > 1);
        findViewById(R.id.WatchNextPage).setEnabled(morePages);
        findViewById(R.id.WatchRefresh).setEnabled(true);
        adapter.notifyDataSetChanged();
        list.setSelection(restoreScroll);
        boolean searchResults = query != null && swissId == null && tournamentId == null;
        status.setText(
                rows.isEmpty()
                        ? searchResults ? R.string.watch_search_empty : R.string.watch_empty
                        : swissId != null
                                ? games.stream().anyMatch(WatchGame::isOngoing)
                                        ? R.string.watch_swiss_delay
                                        : R.string.watch_choose_game
                                : tournamentId == null
                                        ? R.string.watch_choose_event
                                        : R.string.watch_choose_game);
        if (!swissFinished && !searchResults) {
            handler.postDelayed(refresh, swissId != null ? 30000 : 60000);
        }
    }

    private void failed(int code) {
        loading = false;
        list.setEnabled(true);
        roundPicker.setEnabled(true);
        findViewById(R.id.WatchPreviousPage).setEnabled(page > 1);
        findViewById(R.id.WatchNextPage).setEnabled(morePages);
        findViewById(R.id.WatchRefresh).setEnabled(true);
        if (code == 401 || code == 403) {
            cancelRequests();
            LichessLobbyActivity.requestLogin(this, swissId == null);
            return;
        }
        status.setText(R.string.watch_connection_error);
        handler.postDelayed(refresh, code == 429 ? 60000 : 30000);
    }

    private void openGame(WatchGame game) {
        if (!game.supported()) {
            Toast.makeText(this, R.string.watch_variant_unsupported, Toast.LENGTH_LONG).show();
            return;
        }
        if (game.access.source == WatchAccess.Source.SWISS
                && game.isOngoing()
                && game.isOwnGame(lichessApi.getUser())) {
            launchGame(game.id);
            return;
        }
        startActivity(
                new Intent(this, LichessWatchGameActivity.class)
                        .putExtra("watchRoundId", roundId)
                        .putExtra(EXTRA_SWISS_ID, swissId)
                        .putExtra("watchGameId", game.id)
                        .putExtra("watchPgn", game.pgn));
    }
}
