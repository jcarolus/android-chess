package jwtc.android.chess.lichess;

import java.util.ArrayList;
import java.util.List;
import jwtc.android.chess.moveintake.MoveCandidate;
import jwtc.android.chess.moveintake.MoveOutcome;
import jwtc.chess.LegalMove;
import jwtc.chess.Move;
import jwtc.chess.MoveResolver;
import jwtc.chess.Pos;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;
import jwtc.chess.board.BoardPosition;

/** Movement intentions and editable Positions, independent of engine legality. */
final class PremoveRules {
    private PremoveRules() {}

    static final class Intent {
        final MoveCandidate candidate;
        final char piece;
        final int rookFrom;
        final String san;
        final int packed;

        Intent(MoveCandidate candidate, char piece, int rookFrom) {
            this.candidate = candidate;
            this.piece = piece;
            this.rookFrom = rookFrom;
            boolean castle = rookFrom >= 0;
            packed =
                    castle
                            ? (candidate.to % 8 == 6
                                    ? Move.makeMoveOO(candidate.from, candidate.to)
                                    : Move.makeMoveOOO(candidate.from, candidate.to))
                            : candidate.promotion >= 0
                                    ? Move.makeMovePromotion(
                                            candidate.from,
                                            candidate.to,
                                            candidate.promotion,
                                            false)
                                    : Move.makeMove(candidate.from, candidate.to);
            san =
                    castle
                            ? (candidate.to % 8 == 6 ? "O-O" : "O-O-O")
                            : (Character.toLowerCase(piece) == 'p'
                                            ? (candidate.from % 8 == candidate.to % 8
                                                    ? ""
                                                    : Pos.toString(candidate.from).substring(0, 1))
                                            : String.valueOf(Character.toUpperCase(piece)))
                                    + Pos.toString(candidate.to)
                                    + (candidate.promotion >= 0
                                            ? "=" + "PNBRQK".charAt(candidate.promotion)
                                            : "");
        }

        boolean matches(BoardPosition position) {
            return position.squares[candidate.from] == piece
                    && (rookFrom < 0
                            || position.squares[rookFrom]
                                    == (Character.isUpperCase(piece) ? 'R' : 'r'));
        }

        String apply(String fen) {
            BoardPosition position = new BoardPosition(fen);
            if (!matches(position)) {
                return null;
            }
            // Rights are removed when the king or its rook moves, or a rook is displaced.
            StringBuilder rights = new StringBuilder();
            for (char right : position.castling.toCharArray()) {
                boolean white = Character.isUpperCase(right);
                int[] files = position.chess960Files(white);
                int file =
                        Character.toLowerCase(right) == 'k'
                                ? files[2]
                                : Character.toLowerCase(right) == 'q'
                                        ? files[1]
                                        : Character.toLowerCase(right) - 'a';
                int square = (white ? 56 : 0) + file;
                if ((Character.toLowerCase(piece) == 'k' && Character.isUpperCase(piece) == white)
                        || square == candidate.from
                        || square == candidate.to) {
                    continue;
                }
                rights.append(right);
            }
            position.castling = rights.toString();
            position.squares[candidate.from] = 0;
            if (rookFrom >= 0) {
                position.squares[rookFrom] = 0;
            }
            char placed =
                    candidate.promotion >= 0
                            ? "pnbrqk".charAt(candidate.promotion)
                            : Character.toLowerCase(piece);
            position.squares[candidate.to] =
                    Character.isUpperCase(piece) ? Character.toUpperCase(placed) : placed;
            if (rookFrom >= 0) {
                position.squares[candidate.to / 8 * 8 + (candidate.to % 8 == 6 ? 5 : 3)] =
                        Character.isUpperCase(piece) ? 'R' : 'r';
            }
            position.ep = -1;
            // A speculative FEN does not advance the authoritative turn or move counters.
            return position.fen();
        }
    }

    static final class Choice {
        final MoveOutcome outcome;
        final Intent intent;

        Choice(MoveOutcome outcome, Intent intent) {
            this.outcome = outcome;
            this.intent = intent;
        }
    }

    static Choice choose(String fen, Variant variant, int side, MoveCandidate candidate) {
        return choose(new BoardPosition(fen), variant, side, candidate);
    }

    private static Choice choose(
            BoardPosition position, Variant variant, int side, MoveCandidate candidate) {
        int from = candidate.from, to = candidate.to;
        if (from < 0 || from >= 64 || to < 0 || to >= 64) {
            return rejected();
        }
        char piece = position.squares[from];
        int type = BoardPosition.pieceType(piece, side);
        if (type == BoardConstants.FIELD) {
            return rejected();
        }
        boolean ordinary = from != to && geometry(type, side, from, to);
        int rook = -1, kingTo = -1;
        if (type == BoardConstants.KING
                && from / 8 == (side == BoardConstants.WHITE ? 7 : 0)
                && to / 8 == from / 8) {
            int[] files = position.chess960Files(side == BoardConstants.WHITE);
            for (boolean shortSide : new boolean[] {true, false}) {
                int rookFile = files[shortSide ? 2 : 1];
                int destination = from / 8 * 8 + (shortSide ? 6 : 2);
                if (rookFile < 0 || !position.canCastle(side == BoardConstants.WHITE, shortSide)) {
                    continue;
                }
                int rookSquare = from / 8 * 8 + rookFile;
                if (position.squares[rookSquare] != (side == BoardConstants.WHITE ? 'R' : 'r')) {
                    continue;
                }
                if (to == destination || to == rookSquare) {
                    rook = rookSquare;
                    kingTo = destination;
                    // Landing on one's rook explicitly requests castling.
                    if (to == rookSquare) {
                        ordinary = false;
                    }
                    break;
                }
            }
        }
        if (rook >= 0 && ordinary && candidate.castle == MoveCandidate.Castle.UNASKED) {
            return new Choice(MoveOutcome.NEEDS_CASTLE_CHOICE, null);
        }
        if (rook >= 0
                && candidate.castle != MoveCandidate.Castle.ORDINARY_MOVE
                && (!ordinary || candidate.castle == MoveCandidate.Castle.CASTLE)) {
            MoveCandidate castle = MoveCandidate.of(from, kingTo).withCastle(true);
            return new Choice(MoveOutcome.QUEUED_AS_PREMOVE, new Intent(castle, piece, rook));
        }
        if (!ordinary || candidate.castle == MoveCandidate.Castle.CASTLE) {
            return rejected();
        }
        boolean promotes =
                type == BoardConstants.PAWN && to / 8 == (side == BoardConstants.WHITE ? 0 : 7);
        if (promotes && candidate.promotion == MoveCandidate.NO_PROMOTION) {
            return new Choice(MoveOutcome.NEEDS_PROMOTION, null);
        }
        if ((promotes
                        && (candidate.promotion < BoardConstants.KNIGHT
                                || candidate.promotion > BoardConstants.QUEEN))
                || (!promotes && candidate.promotion != MoveCandidate.NO_PROMOTION)) {
            return rejected();
        }
        return new Choice(
                MoveOutcome.QUEUED_AS_PREMOVE, new Intent(candidate.withCastle(false), piece, -1));
    }

    static boolean geometry(int type, int side, int from, int to) {
        int dx = Math.abs(to % 8 - from % 8), dy = Math.abs(to / 8 - from / 8);
        if (from == to) {
            return false;
        }
        switch (type) {
            case BoardConstants.BISHOP:
                return dx == dy;
            case BoardConstants.ROOK:
                return dx == 0 || dy == 0;
            case BoardConstants.QUEEN:
                return dx == dy || dx == 0 || dy == 0;
            case BoardConstants.KNIGHT:
                return dx * dy == 2;
            case BoardConstants.KING:
                return dx <= 1 && dy <= 1;
            case BoardConstants.PAWN:
                int forward = (to / 8 - from / 8) * (side == BoardConstants.WHITE ? -1 : 1);
                return (forward == 1 && dx <= 1)
                        || (forward == 2
                                && dx == 0
                                && from / 8 == (side == BoardConstants.WHITE ? 6 : 1));
            default:
                return false;
        }
    }

    private static Choice rejected() {
        return new Choice(MoveOutcome.rejected(MoveOutcome.Reason.ILLEGAL), null);
    }

    /**
     * Geometry-based candidates for coordinate and spoken move entry, without check/capture claims.
     */
    static List<LegalMove> moves(String fen, Variant variant, int side) {
        BoardPosition position = new BoardPosition(fen);
        List<LegalMove> result = new ArrayList<>();
        for (int from = 0; from < 64; from++) {
            if (BoardPosition.pieceType(position.squares[from], side) == BoardConstants.FIELD) {
                continue;
            }
            for (int to = 0; to < 64; to++) {
                for (MoveCandidate.Castle castle :
                        new MoveCandidate.Castle[] {
                            MoveCandidate.Castle.ORDINARY_MOVE, MoveCandidate.Castle.CASTLE
                        }) {
                    MoveCandidate candidate =
                            MoveCandidate.of(from, to)
                                    .withCastle(castle == MoveCandidate.Castle.CASTLE);
                    Choice choice = choose(position, variant, side, candidate);
                    if (choice.outcome == MoveOutcome.NEEDS_PROMOTION) {
                        for (int promotion = BoardConstants.KNIGHT;
                                promotion <= BoardConstants.QUEEN;
                                promotion++) {
                            add(
                                    result,
                                    choose(
                                                    position,
                                                    variant,
                                                    side,
                                                    candidate.withPromotion(promotion))
                                            .intent);
                        }
                    } else {
                        add(result, choice.intent);
                    }
                }
            }
        }
        return result;
    }

    static MoveResolver.Resolution spokenMove(
            List<LegalMove> moves, String san, MoveResolver.LeadingB leadingB) {
        return MoveResolver.spokenSan(moves, san.replaceAll("[xX+#]", ""), leadingB);
    }

    private static void add(List<LegalMove> moves, Intent intent) {
        if (intent == null) {
            return;
        }
        for (LegalMove move : moves) {
            if (move.packed == intent.packed) {
                return;
            }
        }
        String coordinate =
                Pos.toString(intent.candidate.from)
                        + Pos.toString(intent.rookFrom >= 0 ? intent.rookFrom : intent.candidate.to)
                        + (intent.candidate.promotion >= 0
                                ? "pnbrqk".charAt(intent.candidate.promotion)
                                : "");
        moves.add(new LegalMove(intent.packed, coordinate, intent.san));
    }
}
