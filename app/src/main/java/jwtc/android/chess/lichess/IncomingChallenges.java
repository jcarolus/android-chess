package jwtc.android.chess.lichess;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jwtc.android.chess.lichess.models.Challenge;

/** Incoming prompts remain valid only until a terminal event or an authoritative status check. */
final class IncomingChallenges {
    private final Map<String, Challenge> pending = new LinkedHashMap<>();

    void receive(Challenge challenge) {
        if (challenge != null && challenge.id != null && isPending(challenge.status)) {
            pending.put(challenge.id, challenge);
        }
    }

    boolean contains(String id) {
        return pending.containsKey(id);
    }

    boolean isCurrent(Challenge challenge) {
        return pending.get(challenge.id) == challenge;
    }

    boolean remove(String id) {
        return pending.remove(id) != null;
    }

    List<Challenge> snapshot() {
        return new ArrayList<>(pending.values());
    }

    boolean reconcile(Challenge expected, Challenge result) {
        if (!isCurrent(expected)) {
            return false;
        }
        if (result == null
                || !expected.id.equals(result.id)
                || result.status == null
                || result.challenger == null
                || result.challenger.id == null) {
            return false;
        }
        if (!isPending(result.status)
                || expected.challenger == null
                || !result.challenger.id.equalsIgnoreCase(expected.challenger.id)) {
            pending.remove(expected.id);
        } else {
            pending.put(result.id, result);
        }
        return true;
    }

    private static boolean isPending(String status) {
        return "created".equals(status) || "offline".equals(status);
    }
}
