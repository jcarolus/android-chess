package jwtc.android.chess.hotspotboard;

import java.util.EnumSet;
import jwtc.chess.Variant;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class GameMessage {
    /** Raise this when a change to the messages needs different handling by the receiver. */
    public static final int VERSION = 1;

    public static final int TYPE_MOVE = 0;
    public static final int TYPE_RESIGN = 1;
    public static final int TYPE_DRAW_OFFER = 2;
    public static final int TYPE_DRAW_ACCEPT = 3;
    public static final int TYPE_DRAW_DECLINE = 4;
    public static final int TYPE_SHARE_SNAPSHOT = 5;

    private static final EnumSet<Variant> SUPPORTED_VARIANTS =
            EnumSet.of(Variant.STANDARD, Variant.CHESS_960, Variant.DUCK, Variant.KING_OF_THE_HILL);

    public int type;
    public String FEN;
    public String white;
    public String black;
    public int lastMove;
    public String lastMovePgn;
    public final Variant variant;

    /** The sender's {@link #VERSION}, or 0 for apps that did not send one yet. */
    public final int version;

    /** Null when the sender does not tell, or when there are no players, as in a shared board. */
    public final Boolean hostIsWhite;

    /**
     * The whole Game, so that the receiver knows its history too. Null in a shared board and from
     * apps that send only the position.
     */
    public final String pgn;

    public GameMessage(
            int type,
            String FEN,
            String white,
            String black,
            int lastMove,
            String lastMovePgn,
            Variant variant,
            Boolean hostIsWhite,
            String pgn) {
        this(type, FEN, white, black, lastMove, lastMovePgn, variant, hostIsWhite, pgn, VERSION);
    }

    private GameMessage(
            int type,
            String FEN,
            String white,
            String black,
            int lastMove,
            String lastMovePgn,
            Variant variant,
            Boolean hostIsWhite,
            String pgn,
            int version) {
        this.type = type;
        this.FEN = FEN;
        this.white = white;
        this.black = black;
        this.lastMove = lastMove;
        this.lastMovePgn = lastMovePgn;
        this.variant = variant;
        this.hostIsWhite = hostIsWhite;
        this.pgn = pgn;
        this.version = version;
    }

    public GameMessage(
            int type, String FEN, String white, String black, int lastMove, String lastMovePgn) {
        this(type, FEN, white, black, lastMove, lastMovePgn, null, null, null);
    }

    /**
     * Whether this device plays White. Only messages without the host's color are decided by the
     * names, because both players can have the same name.
     */
    public boolean isPlayingAsWhite(boolean isHost, String myName) {
        if (hostIsWhite != null) {
            return hostIsWhite == isHost;
        }
        return white.isEmpty() || white.equals(myName);
    }

    public static GameMessage fromJson(String jsonString) throws JSONException {
        return fromJson(new JSONObject(jsonString));
    }

    static GameMessage fromJson(JSONObject json) throws JSONException {
        int type = json.optInt("type", TYPE_MOVE);
        String FEN = json.getString("FEN");
        String white = json.getString("white");
        String black = json.getString("black");
        int lastMove = json.getInt("lastMove");
        String lastMovePgn = json.getString("lastMovePgn");
        Variant variant = null;
        if (json.has("variant")) {
            try {
                variant = Variant.valueOf(json.getString("variant"));
            } catch (IllegalArgumentException e) {
                throw new JSONException("Unknown Hotspot game variant");
            }
        }
        Boolean hostIsWhite = json.has("hostIsWhite") ? json.getBoolean("hostIsWhite") : null;
        return new GameMessage(
                type,
                FEN,
                white,
                black,
                lastMove,
                lastMovePgn,
                variant,
                hostIsWhite,
                json.has("pgn") ? json.getString("pgn") : null,
                json.optInt("version", 0));
    }

    public String toJsonString() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("version", version);
        json.put("type", type);
        json.put("FEN", FEN);
        json.put("white", white);
        json.put("black", black);
        json.put("lastMove", lastMove);
        json.put("lastMovePgn", lastMovePgn);
        if (variant != null) {
            json.put("variant", variant.name());
        }
        if (hostIsWhite != null) {
            json.put("hostIsWhite", hostIsWhite.booleanValue());
        }
        if (pgn != null) {
            json.put("pgn", pgn);
        }

        return json.toString();
    }

    static String supportedVariantsMessage() throws JSONException {
        JSONArray variants = new JSONArray();
        for (Variant variant : SUPPORTED_VARIANTS) {
            variants.put(variant.name());
        }
        // Legacy receivers require the FEN field and discard this message before updating the
        // board.
        return new JSONObject()
                .put("version", VERSION)
                .put("supportedVariants", variants)
                .toString();
    }

    static EnumSet<Variant> supportedVariantsFromJson(JSONArray names) {
        EnumSet<Variant> variants = EnumSet.of(Variant.STANDARD);
        for (int i = 0; i < names.length(); i++) {
            try {
                variants.add(Variant.valueOf(names.optString(i)));
            } catch (IllegalArgumentException ignored) {
                // A newer peer can advertise variants this app does not know.
            }
        }
        variants.retainAll(SUPPORTED_VARIANTS);
        return variants;
    }
}
