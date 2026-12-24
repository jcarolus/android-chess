package jwtc.android.chess.lichess;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import jwtc.android.chess.lichess.models.Challenge;

/** Challenges created by this app for one account; server checks never discover unrelated IDs. */
final class OutgoingChallenges {
    final String account;
    private final Set<String> ids = new LinkedHashSet<>();

    OutgoingChallenges(String account, Set<String> savedIds) {
        this.account = account.toLowerCase(Locale.ROOT);
        for (String id : savedIds) {
            if (id != null && !id.isEmpty()) {
                ids.add(id);
            }
        }
    }

    Set<String> snapshot() {
        return new LinkedHashSet<>(ids);
    }

    int size() {
        return ids.size();
    }

    boolean contains(String id) {
        return ids.contains(id);
    }

    boolean add(Challenge challenge) {
        return challenge != null
                && challenge.id != null
                && !challenge.id.isEmpty()
                && challenge.challenger != null
                && account.equalsIgnoreCase(challenge.challenger.id)
                && isPending(challenge.status)
                && ids.add(challenge.id);
    }

    boolean remove(String id) {
        return ids.remove(id);
    }

    boolean reconcile(String requestedId, Challenge challenge) {
        if (challenge == null
                || !requestedId.equals(challenge.id)
                || challenge.challenger == null
                || challenge.challenger.id == null
                || challenge.status == null) {
            return false;
        }
        if (!account.equalsIgnoreCase(challenge.challenger.id) || !isPending(challenge.status)) {
            ids.remove(requestedId);
        }
        // A late status response must never resurrect an ID removed by a newer event.
        return true;
    }

    private static boolean isPending(String status) {
        return "created".equals(status) || "offline".equals(status);
    }

    static Challenge fromResponse(JsonObject result) {
        JsonObject challenge =
                result.has("challenge") ? result.getAsJsonObject("challenge") : result;
        return new Gson().fromJson(challenge, Challenge.class);
    }
}
