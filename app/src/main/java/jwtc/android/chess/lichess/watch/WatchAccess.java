package jwtc.android.chess.lichess.watch;

import java.util.Map;

/** Source-confirmed completion, independent of the editable result of a local variation. */
public final class WatchAccess {
    public enum Source {
        LOCAL,
        BROADCAST,
        SWISS,
        UNKNOWN
    }

    public enum Completion {
        UNKNOWN,
        ONGOING,
        FINISHED
    }

    private static final String SOURCE = "LichessWatchSource";
    private static final String ONGOING = "LichessWatchOngoing";

    public final Source source;
    public final Completion completion;

    public WatchAccess(Source source, Completion completion) {
        this.source = source;
        this.completion = completion;
    }

    public static WatchAccess fromTags(Map<String, String> tags) {
        return new WatchAccess(source(tags), completion(tags));
    }

    /** Capture older snapshots once, before local editing can change their PGN Result. */
    public static void capture(Map<String, String> tags) {
        fromTags(tags).writeTo(tags);
    }

    public void writeTo(Map<String, String> tags) {
        if (source == Source.LOCAL) {
            return;
        }
        tags.put(SOURCE, source.name().toLowerCase(java.util.Locale.ROOT));
        tags.put(
                ONGOING,
                completion == Completion.FINISHED
                        ? "false"
                        : completion == Completion.ONGOING ? "true" : "unknown");
    }

    public boolean canPersist() {
        return source == Source.LOCAL || completion == Completion.FINISHED;
    }

    public boolean canAnalyze() {
        return source == Source.LOCAL
                || source == Source.BROADCAST
                || completion == Completion.FINISHED;
    }

    public boolean canEvaluateInWatcher() {
        return source == Source.BROADCAST;
    }

    private static Source source(Map<String, String> tags) {
        String named = tags.get(SOURCE);
        if (named != null) {
            if ("broadcast".equals(named)) {
                return Source.BROADCAST;
            }
            if ("swiss".equals(named)) {
                return Source.SWISS;
            }
            return Source.UNKNOWN;
        }
        if (tags.containsKey("LichessGameId")) {
            return Source.SWISS;
        }
        if (tags.containsKey("BroadcastURL")
                || tags.getOrDefault("GameURL", "").contains("lichess.org/broadcast/")
                || tags.getOrDefault("Site", "").contains("lichess.org/broadcast/")) {
            return Source.BROADCAST;
        }
        return tags.containsKey(ONGOING) ? Source.UNKNOWN : Source.LOCAL;
    }

    private static Completion completion(Map<String, String> tags) {
        String ongoing = tags.get(ONGOING);
        if (tags.containsKey(ONGOING)) {
            return "false".equals(ongoing)
                    ? Completion.FINISHED
                    : "true".equals(ongoing) ? Completion.ONGOING : Completion.UNKNOWN;
        }
        String result = tags.get("Result");
        if ("1-0".equals(result) || "0-1".equals(result) || "1/2-1/2".equals(result)) {
            return Completion.FINISHED;
        }
        return "*".equals(result) ? Completion.ONGOING : Completion.UNKNOWN;
    }
}
