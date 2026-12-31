package jwtc.android.chess.lichess.watch;

import static org.junit.Assert.*;

import java.util.HashMap;
import java.util.Map;
import jwtc.android.chess.lichess.watch.WatchAccess.Completion;
import jwtc.android.chess.lichess.watch.WatchAccess.Source;
import org.junit.Test;

public class WatchAccessTest {
    private Map<String, String> tags(Source source, Completion completion) {
        Map<String, String> tags = new HashMap<>();
        new WatchAccess(source, completion).writeTo(tags);
        return tags;
    }

    @Test
    public void persistenceRequiresCompletionForEveryWatchedSource() {
        for (Source source : new Source[] {Source.BROADCAST, Source.SWISS, Source.UNKNOWN}) {
            for (Completion completion : Completion.values()) {
                WatchAccess access = WatchAccess.fromTags(tags(source, completion));
                assertEquals(source, access.source);
                assertEquals(completion, access.completion);
                assertEquals(completion == Completion.FINISHED, access.canPersist());
            }
        }
    }

    @Test
    public void enginePermissionsDistinguishTheWatcherFromAnalysis() {
        for (Completion completion : Completion.values()) {
            WatchAccess broadcast = WatchAccess.fromTags(tags(Source.BROADCAST, completion));
            assertTrue(broadcast.canEvaluateInWatcher());
            assertTrue(broadcast.canAnalyze());
            WatchAccess swiss = WatchAccess.fromTags(tags(Source.SWISS, completion));
            assertFalse(swiss.canEvaluateInWatcher());
            assertEquals(completion == Completion.FINISHED, swiss.canAnalyze());
        }
    }

    @Test
    public void completedSwissSourceRemainsAnalyzableAfterLocalVariationChangesResult() {
        Map<String, String> tags = tags(Source.SWISS, Completion.FINISHED);
        tags.put("Result", "1-0");
        WatchAccess.capture(tags);
        tags.put("Result", "*");
        WatchAccess.capture(tags);
        WatchAccess access = WatchAccess.fromTags(tags);
        assertEquals(Completion.FINISHED, access.completion);
        assertTrue(access.canAnalyze());
        assertTrue(access.canPersist());
        assertFalse(access.canEvaluateInWatcher());
    }

    @Test
    public void localResultCannotUnlockAnOngoingSwissOrBroadcast() {
        for (Source source : new Source[] {Source.SWISS, Source.BROADCAST}) {
            Map<String, String> tags = tags(source, Completion.ONGOING);
            tags.put("Result", "1-0");
            WatchAccess.capture(tags);
            WatchAccess access = WatchAccess.fromTags(tags);
            assertEquals(Completion.ONGOING, access.completion);
            assertFalse(access.canPersist());
            assertEquals(source == Source.BROADCAST, access.canAnalyze());
        }
    }

    @Test
    public void legacySwissIsCapturedBeforeEditsRegardlessOfAccount() {
        Map<String, String> tags = new HashMap<>();
        tags.put("LichessGameId", "abcdefgh");
        tags.put("LichessWhiteId", "participant");
        tags.put("Result", "*");
        WatchAccess.capture(tags);
        tags.put("Result", "1-0");
        tags.put("LichessWhiteId", "different-account");
        WatchAccess access = WatchAccess.fromTags(tags);
        assertEquals(Source.SWISS, access.source);
        assertEquals(Completion.ONGOING, access.completion);
        assertFalse(access.canAnalyze());
        assertFalse(access.canPersist());
    }

    @Test
    public void legacyBroadcastStatusIsCapturedOnlyOnce() {
        Map<String, String> tags = new HashMap<>();
        tags.put("Site", "https://lichess.org/broadcast/event/round/round123/game1234");
        tags.put("Result", "1/2-1/2");
        WatchAccess.capture(tags);
        tags.put("Result", "*");
        WatchAccess.capture(tags);
        WatchAccess access = WatchAccess.fromTags(tags);
        assertEquals(Source.BROADCAST, access.source);
        assertEquals(Completion.FINISHED, access.completion);
        assertTrue(access.canPersist());
    }

    @Test
    public void unknownOrMalformedStatusNeverUnlocksPersistenceOrSwissAnalysis() {
        for (String value : new String[] {"unknown", "", "unexpected"}) {
            Map<String, String> tags = new HashMap<>();
            tags.put("LichessWatchSource", "swiss");
            tags.put("LichessWatchOngoing", value);
            tags.put("Result", "1-0");
            WatchAccess access = WatchAccess.fromTags(tags);
            assertEquals(Completion.UNKNOWN, access.completion);
            assertFalse(access.canAnalyze());
            assertFalse(access.canPersist());
        }
        Map<String, String> missing = new HashMap<>();
        missing.put("LichessWatchSource", "swiss");
        assertEquals(Completion.UNKNOWN, WatchAccess.fromTags(missing).completion);
        assertFalse(WatchAccess.fromTags(missing).canPersist());
    }

    @Test
    public void localUnfinishedGameKeepsItsNormalPermissionsWithoutWatchMetadata() {
        Map<String, String> tags = new HashMap<>();
        tags.put("Result", "*");
        WatchAccess.capture(tags);
        WatchAccess access = WatchAccess.fromTags(tags);
        assertEquals(Source.LOCAL, access.source);
        assertTrue(access.canAnalyze());
        assertTrue(access.canPersist());
        assertFalse(tags.containsKey("LichessWatchSource"));
        assertFalse(tags.containsKey("LichessWatchOngoing"));
    }
}
