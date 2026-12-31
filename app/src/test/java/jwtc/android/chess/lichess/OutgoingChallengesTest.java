package jwtc.android.chess.lichess;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import jwtc.android.chess.lichess.models.Challenge;
import jwtc.android.chess.lichess.models.Player;
import org.junit.Test;

public class OutgoingChallengesTest {
    private final OutgoingChallenges pending =
            new OutgoingChallenges("Alice", Collections.emptySet());

    private Challenge challenge(String id, String account, String status) {
        Challenge challenge = new Challenge();
        challenge.id = id;
        challenge.challenger = new Player();
        challenge.challenger.id = account;
        challenge.status = status;
        return challenge;
    }

    @Test
    public void tracksMultipleChallengesForOnlyTheCurrentAccount() {
        assertTrue(pending.add(challenge("first", "ALICE", "created")));
        assertTrue(pending.add(challenge("second", "alice", "offline")));
        assertFalse(pending.add(challenge("other", "bob", "created")));
        assertFalse(pending.add(challenge("accepted", "alice", "accepted")));
        assertEquals(2, pending.size());
    }

    @Test
    public void cancellingSnapshotDoesNotIncludeChallengesPostedLater() {
        pending.add(challenge("first", "alice", "created"));
        Set<String> cancellation = pending.snapshot();
        pending.add(challenge("second", "alice", "created"));
        for (String id : cancellation) {
            pending.remove(id);
        }
        assertEquals(Collections.singleton("second"), pending.snapshot());
    }

    @Test
    public void restoredChallengesAreRemovedWhenTheyAreNoLongerPending() {
        for (String status : Arrays.asList("accepted", "canceled", "declined", "expired")) {
            pending.add(challenge("id", "alice", "created"));
            assertTrue(pending.reconcile("id", challenge("id", "alice", status)));
            assertEquals(0, pending.size());
        }
    }

    @Test
    public void offlineChallengeRemainsCancellable() {
        pending.add(challenge("id", "alice", "created"));
        assertTrue(pending.reconcile("id", challenge("id", "alice", "offline")));
        assertTrue(pending.contains("id"));
    }

    @Test
    public void malformedStatusDoesNotForgetAKnownChallenge() {
        pending.add(challenge("id", "alice", "created"));
        assertFalse(pending.reconcile("id", challenge("wrong", "alice", "created")));
        assertFalse(pending.reconcile("id", challenge("id", "alice", null)));
        assertTrue(pending.contains("id"));
    }

    @Test
    public void lateRecoveryCannotResurrectAChallengeRemovedByAnEvent() {
        pending.add(challenge("id", "alice", "created"));
        pending.remove("id");
        assertTrue(pending.reconcile("id", challenge("id", "alice", "created")));
        assertEquals(0, pending.size());
    }

    @Test
    public void restoredIdForAnotherAccountIsDiscarded() {
        OutgoingChallenges restored =
                new OutgoingChallenges("alice", new HashSet<>(Arrays.asList("id")));
        assertTrue(restored.reconcile("id", challenge("id", "bob", "created")));
        assertEquals(0, restored.size());
    }

    @Test
    public void recoveryKeepsKnownPendingIdsAndRemovesAcceptedOnes() {
        OutgoingChallenges restored =
                new OutgoingChallenges(
                        "alice", new HashSet<>(Arrays.asList("waiting", "accepted")));
        assertTrue(restored.reconcile("waiting", challenge("waiting", "alice", "created")));
        assertTrue(restored.reconcile("accepted", challenge("accepted", "alice", "accepted")));
        assertEquals(Collections.singleton("waiting"), restored.snapshot());
        // Verification of another challenge must not add an account-wide request to this app.
        assertTrue(restored.reconcile("external", challenge("external", "alice", "created")));
        assertEquals(Collections.singleton("waiting"), restored.snapshot());
    }

    @Test
    public void parsesBothStreamedAndDirectChallengeResponses() {
        Challenge direct =
                OutgoingChallenges.fromResponse(
                        JsonParser.parseString(
                                        "{\"id\":\"abc\",\"challenger\":{\"id\":\"alice\"},\"status\":\"created\"}")
                                .getAsJsonObject());
        Challenge wrapped =
                OutgoingChallenges.fromResponse(
                        JsonParser.parseString(
                                        "{\"challenge\":{\"id\":\"abc\",\"challenger\":{\"id\":\"alice\"},\"status\":\"created\"}}")
                                .getAsJsonObject());
        assertEquals("abc", direct.id);
        assertEquals(direct.id, wrapped.id);
        assertEquals(direct.challenger.id, wrapped.challenger.id);
    }
}
