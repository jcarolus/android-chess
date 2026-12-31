package jwtc.android.chess.lichess;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import jwtc.android.chess.lichess.models.Challenge;
import jwtc.android.chess.lichess.models.Player;
import org.junit.Test;

public class IncomingChallengesTest {
    private final IncomingChallenges pending = new IncomingChallenges();

    private Challenge challenge(String id, String status) {
        Challenge challenge = new Challenge();
        challenge.id = id;
        challenge.status = status;
        challenge.challenger = new Player();
        challenge.challenger.id = "opponent";
        return challenge;
    }

    @Test
    public void cancellationClosesOnlyTheMatchingChallenge() {
        pending.receive(challenge("first", "created"));
        pending.receive(challenge("second", "created"));
        assertTrue(pending.remove("first"));
        assertFalse(pending.contains("first"));
        assertTrue(pending.contains("second"));
    }

    @Test
    public void cancellationWhilePausedCannotBeUndoneByALateStatusResponse() {
        Challenge original = challenge("first", "created");
        pending.receive(original);
        pending.remove("first");
        assertFalse(pending.reconcile(original, challenge("first", "created")));
        assertFalse(pending.contains("first"));
    }

    @Test
    public void acceptedOrDeclinedChallengeCannotRestoreAnAcceptPrompt() {
        for (String status : new String[] {"accepted", "declined", "canceled", "expired"}) {
            Challenge original = challenge("first", "created");
            pending.receive(original);
            assertTrue(pending.reconcile(original, challenge("first", status)));
            assertFalse(pending.contains("first"));
        }
    }

    @Test
    public void malformedVerificationKeepsStateButCannotRestoreThePrompt() {
        Challenge original = challenge("first", "created");
        pending.receive(original);
        assertFalse(pending.reconcile(original, challenge("wrong", "created")));
        assertFalse(pending.reconcile(original, challenge("first", null)));
        assertTrue(pending.isCurrent(original));
    }

    @Test
    public void newerIncomingEventSupersedesAnEarlierVerification() {
        Challenge original = challenge("first", "created");
        pending.receive(original);
        Challenge latest = challenge("first", "created");
        pending.receive(latest);
        assertFalse(pending.reconcile(original, challenge("first", "canceled")));
        assertTrue(pending.isCurrent(latest));
    }

    @Test
    public void activeChallengeCanBeRestoredAfterVerification() {
        Challenge original = challenge("first", "created");
        pending.receive(original);
        Challenge checked = challenge("first", "offline");
        assertTrue(pending.reconcile(original, checked));
        assertTrue(pending.isCurrent(checked));
        assertEquals(1, pending.snapshot().size());
    }
}
