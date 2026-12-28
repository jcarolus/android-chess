package jwtc.android.chess.services;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Handler;
import android.os.LocaleList;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;
import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

public class TextToSpeechApi {
    private static final String TAG = "TextToSpeechApi";
    private static final String PROTECTED_PREFIX = "protected-";
    private static final String LAST_MOVE_PREFIX = "last-move-";
    private static final ExecutorService shutdownExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Context context;
    private TextToSpeech textToSpeech;
    private final Object speechStateLock = new Object();
    private final LastMoveSpeechQueue lastMoveSpeechQueue = new LastMoveSpeechQueue();
    private final SpeechQueue speechQueue = new SpeechQueue();
    private SharedPreferences prefs;
    private final InitStateListener initStateListener;
    private final LocaleList appLocales;
    private Locale selectedLocale = Locale.US;
    protected float speechRate = 1.0f;
    protected float speechPitch = 1.0f;
    private boolean enabled = true;
    private boolean initializing = false;
    private boolean ready = false;
    private int initializationGeneration = 0;
    private int lastInitStatus = TextToSpeech.ERROR;
    private int lastLanguageStatus = TextToSpeech.LANG_NOT_SUPPORTED;
    private final Map<Locale, Integer> localeAvailabilityCache = new HashMap<>();

    public interface InitStateListener {
        void onTtsInitStateChanged(int initStatus, int languageStatus);
    }

    public TextToSpeechApi(Context context, @Nullable InitStateListener initStateListener) {
        this.context = context;
        this.initStateListener = initStateListener;
        textToSpeech = null;
        appLocales = context.getResources().getConfiguration().getLocales();
    }

    public int setDefaults() {
        if (textToSpeech == null) {
            ready = false;
            return TextToSpeech.ERROR;
        }
        setSpeechRate(prefs.getFloat("speechRate", 1.0F));
        setSpeechPitch(prefs.getFloat("speechPitch", 1.0F));

        String defaultEngine = textToSpeech.getDefaultEngine();
        Log.i(TAG, "TTS default engine package: " + defaultEngine);

        for (TextToSpeech.EngineInfo engine : textToSpeech.getEngines()) {
            Log.i(TAG, "Available engine: " + engine.name + " label=" + engine.label);
        }

        selectedLocale = findBestSupportedLocale();
        Log.i(TAG, "setDefaults locale=" + selectedLocale);
        int result = textToSpeech.setLanguage(selectedLocale);

        String selectedVoiceName = prefs.getString("speechVoice", null);
        if (selectedVoiceName != null
                && !selectedVoiceName.isEmpty()
                && setVoiceByName(selectedVoiceName)) {
            result = TextToSpeech.SUCCESS;
        }
        ready =
                result != TextToSpeech.LANG_MISSING_DATA
                        && result != TextToSpeech.LANG_NOT_SUPPORTED;

        return result;
    }

    public void saveDefaults(SharedPreferences.Editor editor) {
        editor.putFloat("speechRate", speechRate);
        editor.putFloat("speechPitch", speechPitch);
    }

    public void setSpeechRate(float speechRate) {
        this.speechRate = speechRate;
        if (textToSpeech != null) {
            textToSpeech.setSpeechRate(speechRate);
        }
    }

    public void setSpeechPitch(float speechPitch) {
        this.speechPitch = speechPitch;
        if (textToSpeech != null) {
            textToSpeech.setPitch(speechPitch);
        }
    }

    public void doSpeak(String sMoveSpeech) {
        doSpeak(sMoveSpeech, TextToSpeech.QUEUE_FLUSH);
    }

    public void doSpeak(String sMoveSpeech, int queueMode) {
        if (!enabled || !ready) {
            Log.d(TAG, "doSpeak not enabled or not ready " + enabled + " " + ready);
            return;
        }
        if (textToSpeech == null) {
            Log.d(TAG, "textToSpeech == null");
            return;
        }
        synchronized (speechStateLock) {
            if (lastMoveSpeechQueue.hasProtectedSpeech() && queueMode == TextToSpeech.QUEUE_FLUSH) {
                return;
            }
            if (queueMode == TextToSpeech.QUEUE_FLUSH) {
                lastMoveSpeechQueue.clear();
            }
            String id = "utt-" + System.nanoTime();
            submitSpeech(sMoveSpeech, queueMode, id);
        }
    }

    // Starts a last-move sequence immediately, then appends further last moves
    // until the sequence drains. Protected moves prevent QUEUE_FLUSH speech from
    // interrupting them.
    public void doSpeakLastMove(String sMoveSpeech, boolean protectSpeech) {
        if (!enabled || !ready) {
            return;
        }
        if (textToSpeech == null) {
            return;
        }
        Log.d(TAG, "doSpeakLastMove " + protectSpeech + " " + sMoveSpeech);
        synchronized (speechStateLock) {
            String prefix = protectSpeech ? PROTECTED_PREFIX : LAST_MOVE_PREFIX;
            String id = prefix + System.nanoTime();
            boolean append = lastMoveSpeechQueue.start(id, protectSpeech);
            int queueMode = append ? TextToSpeech.QUEUE_ADD : TextToSpeech.QUEUE_FLUSH;
            submitSpeech(sMoveSpeech, queueMode, id);
        }
    }

    public void queueSpeech(String sSpeech) {
        if (!enabled || !ready) {
            return;
        }
        if (textToSpeech == null) {
            return;
        }
        synchronized (speechStateLock) {
            submitSpeech(sSpeech, TextToSpeech.QUEUE_ADD, "utt-" + System.nanoTime());
        }
    }

    /** Explicit requests can initialize speech without enabling automatic announcements. */
    public void requestSpeech(Supplier<String> request, SharedPreferences prefs) {
        this.prefs = prefs;
        synchronized (speechStateLock) {
            speechQueue.request(request);
        }
        ensureInitialized();
        if (!initializing && !ready) {
            cancelRequestedSpeech();
            return;
        }
        speakRequestedWhenIdle(initializationGeneration);
    }

    public void cancelRequestedSpeech() {
        synchronized (speechStateLock) {
            speechQueue.cancelRequest();
        }
    }

    private void submitSpeech(String text, int queueMode, String id) {
        speechQueue.start(id, queueMode == TextToSpeech.QUEUE_FLUSH);
        if (textToSpeech.speak(text, queueMode, null, id) == TextToSpeech.ERROR) {
            finishSpeech(initializationGeneration, id);
        }
    }

    private void finishSpeech(int generation, String id) {
        synchronized (speechStateLock) {
            if (generation != initializationGeneration) {
                return;
            }
            lastMoveSpeechQueue.finish(id);
            speechQueue.finish(id);
        }
        mainHandler.post(() -> speakRequestedWhenIdle(generation));
    }

    private void speakRequestedWhenIdle(int generation) {
        synchronized (speechStateLock) {
            if (generation != initializationGeneration || !ready || textToSpeech == null) {
                return;
            }
            Supplier<String> request = speechQueue.takeWhenIdle();
            if (request != null) {
                String text = request.get();
                if (text != null) {
                    submitSpeech(text, TextToSpeech.QUEUE_ADD, "request-" + System.nanoTime());
                }
            }
        }
    }

    /** Returns voices in every language, with those in the languages of the app first. */
    public List<Voice> getSupportedVoices() {
        List<Voice> filteredVoices = new ArrayList<>();
        if (textToSpeech == null) {
            return filteredVoices;
        }
        if (textToSpeech.getVoices() == null) {
            return filteredVoices;
        }

        for (Voice voice : textToSpeech.getVoices()) {
            if (voice == null || voice.getLocale() == null) {
                continue;
            }
            if (isLocaleSupported(voice.getLocale())) {
                filteredVoices.add(voice);
            }
        }

        filteredVoices.sort(
                Comparator.comparing((Voice voice) -> !isAppLanguage(voice.getLocale()))
                        .thenComparing(voice -> voice.getLocale().getDisplayName())
                        .thenComparing(Voice::getName));
        return filteredVoices;
    }

    public boolean setVoiceByName(String voiceName) {
        if (textToSpeech == null) {
            return false;
        }
        if (voiceName == null || textToSpeech.getVoices() == null) {
            return false;
        }

        for (Voice voice : textToSpeech.getVoices()) {
            if (voice != null && voiceName.equals(voice.getName())) {
                int result = textToSpeech.setVoice(voice);
                if (result == TextToSpeech.SUCCESS) {
                    selectedLocale = voice.getLocale();
                    return true;
                }
            }
        }
        return false;
    }

    public String getCurrentVoiceName() {
        if (textToSpeech == null) {
            return null;
        }
        Voice voice = textToSpeech.getVoice();
        return voice == null ? null : voice.getName();
    }

    public boolean isVoiceLanguageDifferentFromApp() {
        if (textToSpeech == null || appLocales.isEmpty()) {
            return false;
        }
        Voice voice = textToSpeech.getVoice();
        Locale voiceLocale = voice == null ? null : voice.getLocale();
        return voiceLocale != null
                && !voiceLocale.getLanguage().isEmpty()
                && !voiceLocale.getLanguage().equals(appLocales.get(0).getLanguage());
    }

    public boolean useSystemDefaultVoice() {
        if (textToSpeech == null) {
            return false;
        }
        selectedLocale = findBestSupportedLocale();
        return textToSpeech.setLanguage(selectedLocale) >= TextToSpeech.LANG_AVAILABLE;
    }

    public List<TextToSpeech.EngineInfo> getInstalledEngines() {
        if (textToSpeech == null) {
            return new ArrayList<>();
        }
        return new ArrayList<>(textToSpeech.getEngines());
    }

    public void shutdown() {
        TextToSpeech releasedSpeech = textToSpeech;
        textToSpeech = null;
        initializationGeneration++;
        synchronized (speechStateLock) {
            lastMoveSpeechQueue.clear();
            speechQueue.clear();
        }
        localeAvailabilityCache.clear();
        initializing = false;
        ready = false;
        if (releasedSpeech != null) {
            // TTS setup holds an internal lock across service calls. Cleanup can
            // wait for that lock, so it must not run on the UI thread.
            shutdownExecutor.execute(
                    () -> {
                        try {
                            releasedSpeech.stop();
                        } finally {
                            releasedSpeech.shutdown();
                        }
                    });
        }
    }

    public void setEnabled(boolean enabled, SharedPreferences prefs) {
        this.enabled = enabled;
        if (enabled) {
            this.prefs = prefs;
            ensureInitialized();
        } else {
            shutdown();
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** Includes queued utterances, so feedback can finish before the next position appears. */
    public boolean isSpeaking() {
        synchronized (speechStateLock) {
            return enabled && (initializing || !speechQueue.isIdle());
        }
    }

    public boolean isReady() {
        return ready;
    }

    public int getLastInitStatus() {
        return lastInitStatus;
    }

    public int getLastLanguageStatus() {
        return lastLanguageStatus;
    }

    private void onInit(int generation, int status) {
        if (generation != initializationGeneration) {
            return;
        }
        if (textToSpeech == null) {
            initializing = false;
            ready = false;
            return;
        }
        initializing = false;
        lastInitStatus = status;
        if (status == TextToSpeech.SUCCESS) {
            lastLanguageStatus = setDefaults();
            ready =
                    lastLanguageStatus != TextToSpeech.LANG_MISSING_DATA
                            && lastLanguageStatus != TextToSpeech.LANG_NOT_SUPPORTED;
        } else {
            lastLanguageStatus = TextToSpeech.LANG_NOT_SUPPORTED;
            ready = false;
        }

        if (ready) {
            speakRequestedWhenIdle(generation);
        } else {
            cancelRequestedSpeech();
        }
        if (initStateListener != null) {
            initStateListener.onTtsInitStateChanged(lastInitStatus, lastLanguageStatus);
        }
    }

    private Locale findBestSupportedLocale() {
        if (textToSpeech == null) {
            return Locale.US;
        }
        for (int i = 0; i < appLocales.size(); i++) {
            Locale candidate = appLocales.get(i);
            if (isLocaleSupported(candidate)) {
                return candidate;
            }

            Locale languageOnly = new Locale(candidate.getLanguage());
            if (isLocaleSupported(languageOnly)) {
                return languageOnly;
            }
        }

        return Locale.US;
    }

    private boolean isLocaleSupported(Locale locale) {
        if (textToSpeech == null) {
            return false;
        }
        Integer cachedStatus = localeAvailabilityCache.get(locale);
        if (cachedStatus == null) {
            cachedStatus = textToSpeech.isLanguageAvailable(locale);
            localeAvailabilityCache.put(locale, cachedStatus);
        }
        int status = cachedStatus;
        return status == TextToSpeech.LANG_AVAILABLE
                || status == TextToSpeech.LANG_COUNTRY_AVAILABLE
                || status == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE;
    }

    private boolean isAppLanguage(Locale locale) {
        String language = locale.getLanguage();
        if (language == null || language.isEmpty()) {
            return false;
        }

        for (int i = 0; i < appLocales.size(); i++) {
            Locale appLocale = appLocales.get(i);
            if (language.equals(appLocale.getLanguage())) {
                return true;
            }
        }
        return false;
    }

    public Resources getLocalizedResources() {
        Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.setLocales(new LocaleList(selectedLocale));
        return context.createConfigurationContext(configuration).getResources();
    }

    private void ensureInitialized() {
        if (textToSpeech != null || initializing) {
            return;
        }
        initializing = true;
        int generation = ++initializationGeneration;
        TextToSpeech.OnInitListener listener =
                status -> mainHandler.post(() -> onInit(generation, status));
        String enginePackage = prefs.getString("speechEngine", null);
        if (enginePackage == null || enginePackage.isEmpty()) {
            textToSpeech = new TextToSpeech(context, listener);
        } else {
            textToSpeech = new TextToSpeech(context, listener, enginePackage);
        }
        textToSpeech.setOnUtteranceProgressListener(
                new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {}

                    @Override
                    public void onDone(String utteranceId) {
                        finishSpeech(generation, utteranceId);
                    }

                    @Override
                    public void onError(String utteranceId) {
                        finishSpeech(generation, utteranceId);
                    }

                    @Override
                    public void onStop(String utteranceId, boolean interrupted) {
                        finishSpeech(generation, utteranceId);
                    }
                });
    }
}
