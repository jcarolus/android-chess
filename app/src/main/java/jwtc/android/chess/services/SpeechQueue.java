package jwtc.android.chess.services;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/** Tracks all submitted speech and one request whose text must be generated when idle. */
final class SpeechQueue {
    private final Set<String> utterances = new HashSet<>();
    private Supplier<String> requested;

    void start(String id, boolean flush) {
        if (flush) {
            utterances.clear();
        }
        utterances.add(id);
    }

    void finish(String id) {
        utterances.remove(id);
    }

    void request(Supplier<String> request) {
        requested = request;
    }

    Supplier<String> takeWhenIdle() {
        if (!utterances.isEmpty()) {
            return null;
        }
        Supplier<String> result = requested;
        requested = null;
        return result;
    }

    boolean isIdle() {
        return utterances.isEmpty();
    }

    void cancelRequest() {
        requested = null;
    }

    void clear() {
        utterances.clear();
        cancelRequest();
    }
}
