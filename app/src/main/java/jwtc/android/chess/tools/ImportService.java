package jwtc.android.chess.tools;

import android.app.Service;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;
import androidx.annotation.Nullable;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.GameStore;
import jwtc.android.chess.matecollection.MateCollection;
import jwtc.android.chess.matecollection.MateKind;
import jwtc.android.chess.services.HMap;

public class ImportService extends Service {
    private static final String TAG = "ImportService";

    public static final int IMPORT_PUZZLES = 1;
    public static final int IMPORT_GAMES = 2;
    public static final int IMPORT_PRACTICE = 3;
    public static final int IMPORT_OPENINGS = 4;
    public static final int IMPORT_STUDIES = 5;
    public static final int PRACTICE_RESET = 8;
    public static final int EXPORT_GAME_DATABASE = 10;
    public static final int PICK_BINARY = 12;

    protected ArrayList<ImportListener> listeners = new ArrayList<>();

    private ImportApi importApi;
    private final IBinder mBinder = new ImportService.LocalBinder();

    // Export and reset keep their own status; shared Import state belongs to the pipeline.
    private boolean latestIsImport;
    private int jobMode = -1;
    private boolean jobRunning;
    private int jobSucceeded, jobFailed;
    private Boolean jobOutcome;

    private final ImportListener dispatcher =
            new ImportListener() {
                @Override
                public void OnImportStarted(int mode) {
                    jobMode = mode;
                    jobRunning = true;
                    jobSucceeded = 0;
                    jobFailed = 0;
                    jobOutcome = null;
                    for (ImportListener listener : listeners) {
                        listener.OnImportStarted(mode);
                    }
                }

                @Override
                public void OnImportProgress(
                        int mode, int succeeded, int failed, int duplicates, int updated) {
                    jobSucceeded = succeeded;
                    jobFailed = failed;
                    for (ImportListener listener : listeners) {
                        listener.OnImportProgress(mode, succeeded, failed, duplicates, updated);
                    }
                }

                @Override
                public void OnImportFinished(int mode) {
                    jobRunning = false;
                    jobOutcome = true;
                    for (ImportListener listener : listeners) {
                        listener.OnImportFinished(mode);
                    }
                }

                @Override
                public void OnImportFatalError(int mode) {
                    jobRunning = false;
                    jobOutcome = false;
                    for (ImportListener listener : listeners) {
                        listener.OnImportFatalError(mode);
                    }
                }
            };

    private final Handler importDelivery = new Handler(Looper.getMainLooper());
    private TopicPrompt topicPrompt;
    private SelectionPrompt selectionPrompt;

    public static final class SelectionPrompt {
        final String filename;
        final int count;
        private final CompletableFuture<TopicImport.Range> answer = new CompletableFuture<>();

        SelectionPrompt(String filename, int count) {
            this.filename = filename;
            this.count = count;
        }
    }

    private volatile boolean destroyed;

    public static final class TopicPrompt {
        final String filename;
        final TopicImport.DefaultTopic defaults;
        private final CompletableFuture<Boolean> answer = new CompletableFuture<>();

        TopicPrompt(String filename, TopicImport.DefaultTopic defaults) {
            this.filename = filename;
            this.defaults = defaults;
        }
    }

    private final ImportPipeline pipeline =
            new ImportPipeline(
                    command -> new Thread(command, "ImportPipeline").start(),
                    importDelivery::post,
                    new ImportListener() {
                        @Override
                        public void OnImportStarted(int mode) {
                            latestIsImport = true;
                            for (ImportListener listener : new ArrayList<>(listeners)) {
                                listener.OnImportStarted(mode);
                            }
                        }

                        @Override
                        public void OnImportProgress(
                                int mode, int succeeded, int failed, int duplicates, int updated) {
                            for (ImportListener listener : new ArrayList<>(listeners)) {
                                listener.OnImportProgress(
                                        mode, succeeded, failed, duplicates, updated);
                            }
                        }

                        @Override
                        public void OnImportFinished(int mode) {
                            for (ImportListener listener : new ArrayList<>(listeners)) {
                                listener.OnImportFinished(mode);
                            }
                        }

                        @Override
                        public void OnImportFatalError(int mode) {
                            for (ImportListener listener : new ArrayList<>(listeners)) {
                                listener.OnImportFatalError(mode);
                            }
                        }

                        @Override
                        public void OnImportInvalidPgn(int mode) {
                            for (ImportListener listener : new ArrayList<>(listeners)) {
                                listener.OnImportInvalidPgn(mode);
                            }
                        }

                        @Override
                        public void OnImportRejected(int mode) {
                            for (ImportListener listener : new ArrayList<>(listeners)) {
                                listener.OnImportRejected(mode);
                            }
                        }
                    });

    /** Adds the listener and brings it up to date with the latest job. */
    public void addListener(ImportListener listener) {
        this.listeners.add(listener);
        if (latestIsImport) {
            pipeline.replay(listener);
            if (topicPrompt != null) {
                listener.onTopicRequired(topicPrompt);
            }
            if (selectionPrompt != null) {
                listener.onSelectionRequired(selectionPrompt);
            }
        } else if (jobRunning) {
            listener.OnImportStarted(jobMode);
            listener.OnImportProgress(jobMode, jobSucceeded, jobFailed, 0, 0);
        } else if (jobOutcome != null) {
            if (jobOutcome) {
                listener.OnImportFinished(jobMode);
            } else {
                listener.OnImportFatalError(jobMode);
            }
        }
    }

    public void removeListener(ImportListener listener) {
        this.listeners.remove(listener);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i(TAG, "Received start id " + startId + ": " + intent);
        return START_STICKY;
    }

    public void startImport(final Intent intent, final int mode) {
        Uri uri = intent.getData();
        Log.d(TAG, "mode " + mode);
        if (uri != null) {
            Log.d(TAG, "uri " + uri.toString());
        }

        if (mode != IMPORT_GAMES
                && mode != IMPORT_PUZZLES
                && mode != IMPORT_PRACTICE
                && mode != IMPORT_OPENINGS
                && mode != IMPORT_STUDIES) {
            latestIsImport = false;
            jobMode = mode;
            jobOutcome = null;
        }

        switch (mode) {
            case IMPORT_PUZZLES:
                pipeline.start(
                        mode,
                        () -> {
                            importApi = new ImportApi();
                            return new ImportJob(
                                    mode,
                                    uri == null ? bundledPgn("puzzles.pgn") : openPgnSource(uri),
                                    new PuzzleImportHandler(importApi, getContentResolver()));
                        });
                break;
            case IMPORT_STUDIES:
                if (uri != null) {
                    pipeline.start(
                            mode,
                            () ->
                                    new ImportJob(
                                            mode,
                                            topicImport(uri, true),
                                            new GameImportHandler(getContentResolver())));
                }
                break;
            case IMPORT_GAMES:
                if (uri != null) {
                    pipeline.start(
                            mode,
                            () ->
                                    new ImportJob(
                                            mode,
                                            topicImport(uri, false),
                                            new GameImportHandler(getContentResolver())));
                }
                break;
            case IMPORT_PRACTICE:
                pipeline.start(
                        mode,
                        () ->
                                new ImportJob(
                                        mode,
                                        uri == null
                                                ? bundledPgn("practice.pgn")
                                                : openPgnSource(uri),
                                        new PracticeImportHandler(getContentResolver())));
                break;
            case IMPORT_OPENINGS:
                if (uri != null) {
                    pipeline.start(
                            mode,
                            () -> {
                                importApi = new ImportApi();
                                return new ImportJob(
                                        mode,
                                        new OpeningJsonSource(
                                                getContentResolver().openInputStream(uri)),
                                        new OpeningImportHandler(importApi));
                            });
                }
                break;
            case PRACTICE_RESET:
                Log.d(TAG, "PRACTICE_RESET");
                try {
                    MateCollection.clearCollection(this, MateKind.PRACTICE_POSITIONS);

                    dispatcher.OnImportFinished(mode);

                } catch (Exception e) {
                    Log.e(TAG, e.toString());
                    dispatcher.OnImportFatalError(mode);
                }
                break;
            case EXPORT_GAME_DATABASE:
                Log.d(TAG, "EXPORT_GAME_DATABASE");
                if (uri != null) {
                    dispatcher.OnImportStarted(mode);
                    Handler mainHandler = new Handler(Looper.getMainLooper());
                    new Thread(
                                    () -> {
                                        boolean exported;
                                        try (OutputStream out =
                                                getContentResolver().openOutputStream(uri)) {
                                            out.write(collectGameDatabaseAsPGN().getBytes());
                                            exported = true;
                                        } catch (Exception e) {
                                            Log.e(TAG, e.toString());
                                            exported = false;
                                        }
                                        final boolean done = exported;
                                        mainHandler.post(
                                                () -> {
                                                    if (done) {
                                                        dispatcher.OnImportFinished(mode);
                                                    } else {
                                                        dispatcher.OnImportFatalError(mode);
                                                    }
                                                });
                                    },
                                    "ExportGameDatabase")
                            .start();
                }
                break;
            case PICK_BINARY:
                Log.d(TAG, "PICK_BINARY");
                if (importApi == null) {
                    importApi = new ImportApi();
                }
                ArrayList<HMap.Pair> hashMap = importApi.getHashMap();
                if (hashMap != null) {

                    Log.d(TAG, "Pick binary " + hashMap.size());

                    try {
                        getContentResolver()
                                .takePersistableUriPermission(
                                        uri,
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);

                        writeHMapToDownloads(uri, hashMap);

                        Log.d(TAG, "Wrote hashMap");

                    } catch (Exception ex) {
                        Log.d(TAG, "Could not get the flags " + ex.getMessage());
                    }
                } else {
                    Log.d(TAG, "No hashmap");
                }

                dispatcher.OnImportFinished(mode);

                break;
        }
    }

    /**
     * Whether the stream starts with a zip local file header ("PK\3\4"). Picker URIs rarely carry
     * the file name, so the content decides; the stream is reset to its start.
     */
    private static boolean isZip(InputStream in) throws IOException {
        byte[] header = new byte[4];
        in.mark(header.length);
        int read = 0;
        while (read < header.length) {
            int n = in.read(header, read, header.length - read);
            if (n < 0) {
                break;
            }
            read += n;
        }
        in.reset();
        return read == header.length
                && header[0] == 'P'
                && header[1] == 'K'
                && header[2] == 3
                && header[3] == 4;
    }

    private PgnSource openPgnSource(Uri uri) throws IOException {
        InputStream stream = getContentResolver().openInputStream(uri);
        if (stream == null) {
            throw new IOException("Could not open PGN source");
        }
        InputStream input = new BufferedInputStream(stream);
        try {
            return isZip(input) ? PgnSource.zip(input) : PgnSource.file(input);
        } catch (IOException error) {
            input.close();
            throw error;
        }
    }

    private boolean askImportTopic(String filename, TopicImport.DefaultTopic defaults)
            throws Exception {
        TopicPrompt prompt = new TopicPrompt(filename, defaults);
        importDelivery.post(
                () -> {
                    if (destroyed) {
                        prompt.answer.complete(false);
                        return;
                    }
                    topicPrompt = prompt;
                    for (ImportListener listener : new ArrayList<>(listeners)) {
                        listener.onTopicRequired(prompt);
                    }
                });
        return prompt.answer.get();
    }

    void answerTopicPrompt(TopicPrompt prompt, String topic, boolean accepted) {
        if (topicPrompt == prompt) {
            topicPrompt = null;
            prompt.defaults.value = topic;
            prompt.answer.complete(accepted);
        }
    }

    private TopicImport.Range askImportSelection(String filename, int count) throws Exception {
        SelectionPrompt prompt = new SelectionPrompt(filename, count);
        importDelivery.post(
                () -> {
                    if (destroyed) {
                        prompt.answer.complete(null);
                        return;
                    }
                    selectionPrompt = prompt;
                    for (ImportListener listener : new ArrayList<>(listeners)) {
                        listener.onSelectionRequired(prompt);
                    }
                });
        return prompt.answer.get();
    }

    void answerSelectionPrompt(SelectionPrompt prompt, TopicImport.Range range) {
        if (selectionPrompt == prompt) {
            selectionPrompt = null;
            prompt.answer.complete(range);
        }
    }

    private TopicImport topicImport(Uri uri, boolean studies) {
        return new TopicImport(
                getUriDisplayName(uri),
                () -> openPgnSource(uri),
                this::askImportTopic,
                this::askImportSelection,
                getCacheDir(),
                studies);
    }

    private PgnSource bundledPgn(String assetName) throws IOException {
        return PgnSource.file(getAssets().open(assetName));
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "onDestroy");
        destroyed = true;
        pipeline.cancel();
        if (topicPrompt != null) {
            answerTopicPrompt(topicPrompt, null, false);
        }
        if (selectionPrompt != null) {
            answerSelectionPrompt(selectionPrompt, null);
        }
        super.onDestroy();
    }

    public class LocalBinder extends Binder {
        public ImportService getService() {
            return ImportService.this;
        }
    }

    private String getUriDisplayName(Uri uri) {
        try (Cursor cursor =
                getContentResolver()
                        .query(
                                uri,
                                new String[] {OpenableColumns.DISPLAY_NAME},
                                null,
                                null,
                                null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) {
                    return name;
                }
            }
        } catch (RuntimeException error) {
            Log.w(TAG, "Could not read the import filename", error);
        }
        String name = uri.getLastPathSegment();
        return name == null || name.trim().isEmpty() ? getString(R.string.studies) : name;
    }

    protected String collectGameDatabaseAsPGN() {
        return new GameStore(getBaseContext().getContentResolver()).exportAllAsPgn();
    }

    public void writeHMapToDownloads(Uri uri, ArrayList<HMap.Pair> list) {
        Log.d(TAG, "write Hashmap with size:" + list.size());

        try {
            HMap.write(this, uri, list);
        } catch (Exception e) {
            Log.d(TAG, "An error during writing of hash map " + e.getMessage());
        }
    }
}
