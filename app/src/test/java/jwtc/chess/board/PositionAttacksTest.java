package jwtc.chess.board;

import static org.junit.Assert.*;

import org.junit.Test;

public class PositionAttacksTest {
    @Test
    public void attackDescriptionsRespectBlockersEvenThoughPremovesDoNot() {
        BoardPosition position = new BoardPosition(BoardPosition.START_FEN);
        assertEquals(
                0,
                PositionAttacks.attackers(
                                position, BoardPosition.square("h6"), BoardConstants.WHITE)
                        .length);
        position.squares[BoardPosition.square("d2")] = 0;
        assertArrayEquals(
                new int[] {BoardPosition.square("c1")},
                PositionAttacks.attackers(
                        position, BoardPosition.square("h6"), BoardConstants.WHITE));
    }

    @Test
    public void arbitraryPositionsDoNotNeedLegalKingsToDescribePieces() {
        BoardPosition position = new BoardPosition("8/8/8/3n4/8/2P5/8/8 b - - 0 1");
        assertArrayEquals(
                new int[] {BoardPosition.square("d5")},
                PositionAttacks.attackers(
                        position, BoardPosition.square("c3"), BoardConstants.BLACK));
        assertArrayEquals(
                new int[] {BoardPosition.square("c3")},
                PositionAttacks.attackers(
                        position, BoardPosition.square("d4"), BoardConstants.WHITE));
        assertEquals(
                0,
                PositionAttacks.attackers(
                                position, BoardPosition.square("c4"), BoardConstants.WHITE)
                        .length);
    }
}
