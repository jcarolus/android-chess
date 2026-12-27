package jwtc.android.chess.lichess.models;

public class Game {
    public String fullId;
    public String gameId;
    public String fen;
    public String color;
    public String lastMove;
    public String source;
    public Status status;
    public LichessVariant variant;
    public String speed;
    public String perf;
    public boolean rated;
    public boolean hasMoved;
    public Opponent opponent;
    public boolean isMyTurn;
    public int secondsLeft;
    public Compat compat;
    public String id;

    /** The Board API leaves out fast time controls. A missing value means no restriction. */
    public boolean isBoardCompatible() {
        return compat == null || compat.board;
    }

    /** The name of the variant when the board cannot play it, otherwise null. */
    public String unplayableVariant() {
        if (variant == null || LichessVariant.isPlayable(variant.key)) {
            return null;
        }
        return variant.name != null ? variant.name : variant.key;
    }
}
