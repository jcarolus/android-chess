package jwtc.chess.board;

import java.util.ArrayList;
import java.util.List;

/** Geometric attacks on editable Positions, including ones no legal Game can reach. */
public final class PositionAttacks {
    private PositionAttacks() {}

    public static int[] attackers(BoardPosition position, int target, int side) {
        List<Integer> result = new ArrayList<>();
        for (int from = 0; from < 64; from++) {
            int type = BoardPosition.pieceType(position.squares[from], side);
            if (type == BoardConstants.FIELD || from == target) {
                continue;
            }
            int dx = Math.abs(target % 8 - from % 8), dy = Math.abs(target / 8 - from / 8);
            boolean attacks;
            switch (type) {
                case BoardConstants.PAWN:
                    attacks =
                            dx == 1
                                    && target / 8 - from / 8
                                            == (side == BoardConstants.WHITE ? -1 : 1);
                    break;
                case BoardConstants.KNIGHT:
                    attacks = dx * dy == 2;
                    break;
                case BoardConstants.KING:
                    attacks = dx <= 1 && dy <= 1;
                    break;
                case BoardConstants.BISHOP:
                    attacks = dx == dy;
                    break;
                case BoardConstants.ROOK:
                    attacks = dx == 0 || dy == 0;
                    break;
                case BoardConstants.QUEEN:
                    attacks = dx == dy || dx == 0 || dy == 0;
                    break;
                default:
                    attacks = false;
            }
            if (!attacks) {
                continue;
            }
            if (type == BoardConstants.BISHOP
                    || type == BoardConstants.ROOK
                    || type == BoardConstants.QUEEN) {
                int step =
                        Integer.signum(target / 8 - from / 8) * 8
                                + Integer.signum(target % 8 - from % 8);
                for (int square = from + step; square != target; square += step) {
                    if (position.squares[square] != 0) {
                        attacks = false;
                        break;
                    }
                }
            }
            if (attacks) {
                result.add(from);
            }
        }
        return result.stream().mapToInt(Integer::intValue).toArray();
    }
}
