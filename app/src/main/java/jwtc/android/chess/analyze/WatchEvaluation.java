package jwtc.android.chess.analyze;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.function.Consumer;
import jwtc.android.chess.services.GameApi;

/** Reuses Analysis's selected engine, history cache and cancellation for a read-only board. */
public final class WatchEvaluation {
    private final Analysis analysis;
    private final Consumer<Float> listener;

    public WatchEvaluation(Context context, GameApi game, Consumer<Float> listener) {
        this.listener = listener;
        analysis =
                new Analysis(
                        context,
                        game,
                        new Analysis.Listener() {
                            @Override
                            public void onChanged() {
                                showCached();
                            }

                            @Override
                            public void onEvaluation(Float value) {
                                listener.accept(value);
                            }
                        });
    }

    public void update(SharedPreferences prefs, boolean allowed) {
        if (!allowed) {
            pause();
            return;
        }
        String engine = prefs.getString(AnalysisSettingsDialog.PREF_ENGINE, null);
        int millis = AnalysisSettingsDialog.getTimeMillis(prefs);
        if (!analysis.isActive()) {
            analysis.resume(engine, millis, null);
            listener.accept(null);
        } else {
            analysis.configure(engine, millis);
        }
        if (analysis.selectPosition()) {
            listener.accept(null);
        }
        showCached();
        analysis.startNextAnalysis();
    }

    private void showCached() {
        Float value = analysis.displayEvaluation();
        if (value != null) {
            listener.accept(value);
        }
    }

    public void pause() {
        analysis.pause();
        listener.accept(null);
    }
}
