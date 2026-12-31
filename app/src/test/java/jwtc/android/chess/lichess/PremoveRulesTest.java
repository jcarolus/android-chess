package jwtc.android.chess.lichess;

import static org.junit.Assert.*;

import java.util.List;
import jwtc.android.chess.moveintake.MoveCandidate;
import jwtc.android.chess.moveintake.MoveOutcome;
import jwtc.chess.LegalMove;
import jwtc.chess.MoveResolver;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;
import jwtc.chess.board.BoardPosition;
import org.junit.Test;

public class PremoveRulesTest {
    private static final String START = BoardPosition.START_FEN;

    private static int square(String name) {
        return BoardPosition.square(name);
    }

    private static MoveCandidate move(String from, String to) {
        return MoveCandidate.of(square(from), square(to));
    }

    private static PremoveRules.Choice choose(String fen, MoveCandidate move) {
        return PremoveRules.choose(fen, Variant.STANDARD, BoardConstants.WHITE, move);
    }

    @Test
    public void slidingPiecesIgnoreBlockersAndDestinationOccupancy() {
        for (String[] pair :
                new String[][] {{"c1", "h6"}, {"a1", "a8"}, {"d1", "d8"}, {"a1", "b1"}}) {
            PremoveRules.Choice choice = choose(START, move(pair[0], pair[1]));
            assertEquals(MoveOutcome.QUEUED_AS_PREMOVE, choice.outcome);
            BoardPosition result = new BoardPosition(choice.intent.apply(START));
            assertEquals(0, result.squares[square(pair[0])]);
            assertEquals(
                    new BoardPosition(START).squares[square(pair[0])],
                    result.squares[square(pair[1])]);
        }
    }

    @Test
    public void movementPatternsRejectWrongDirectionAndRequireOwnSourcePiece() {
        for (String[] pair :
                new String[][] {
                    {"c1", "c4"},
                    {"a1", "b3"},
                    {"d1", "f4"},
                    {"b1", "b3"},
                    {"e1", "e3"},
                    {"e2", "e1"},
                    {"e2", "f4"},
                    {"a7", "a6"},
                    {"e4", "e5"}
                }) {
            assertEquals(
                    MoveOutcome.Kind.REJECTED,
                    choose(START, move(pair[0], pair[1])).outcome.kind());
        }
        assertEquals(
                MoveOutcome.Kind.REJECTED, choose(START, MoveCandidate.of(-1, 0)).outcome.kind());
        assertEquals(MoveOutcome.Kind.REJECTED, choose(START, move("b1", "b1")).outcome.kind());
        assertEquals(MoveOutcome.QUEUED_AS_PREMOVE, choose(START, move("b1", "c3")).outcome);
    }

    @Test
    public void pinsCheckAndMissingKingsDoNotRestrictPremovePlacement() {
        String fen = "4r1k1/8/8/8/8/8/4R3/4K3 w - - 0 1";
        assertEquals(MoveOutcome.QUEUED_AS_PREMOVE, choose(fen, move("e2", "a2")).outcome);
        assertEquals(MoveOutcome.QUEUED_AS_PREMOVE, choose(fen, move("e1", "e2")).outcome);
        String noKings = "8/8/8/8/8/8/8/2B5 w - - 0 1";
        assertEquals(MoveOutcome.QUEUED_AS_PREMOVE, choose(noKings, move("c1", "h6")).outcome);
    }

    @Test
    public void pawnsAllowEmptyDiagonalsOccupiedForwardSquaresAndStartingDoubleStep() {
        assertEquals(MoveOutcome.QUEUED_AS_PREMOVE, choose(START, move("e2", "d3")).outcome);
        assertEquals(MoveOutcome.QUEUED_AS_PREMOVE, choose(START, move("e2", "e4")).outcome);
        String blocked = "4k3/8/8/8/4r3/4R3/4P3/4K3 w - - 0 1";
        assertEquals(MoveOutcome.QUEUED_AS_PREMOVE, choose(blocked, move("e2", "e4")).outcome);
        String advanced = choose(START, move("e2", "e4")).intent.apply(START);
        assertEquals(MoveOutcome.Kind.REJECTED, choose(advanced, move("e4", "e6")).outcome.kind());
        assertEquals(
                MoveOutcome.QUEUED_AS_PREMOVE,
                PremoveRules.choose(START, Variant.STANDARD, BoardConstants.BLACK, move("e7", "d6"))
                        .outcome);
    }

    @Test
    public void promotionMustBeChosenAndThePromotedPieceCanBeMovedAgain() {
        String fen = "4k3/P7/8/8/8/8/8/4K3 w - - 0 1";
        assertEquals(MoveOutcome.NEEDS_PROMOTION, choose(fen, move("a7", "a8")).outcome);
        for (int type = BoardConstants.KNIGHT; type <= BoardConstants.QUEEN; type++) {
            PremoveRules.Intent intent = choose(fen, move("a7", "a8").withPromotion(type)).intent;
            assertNotNull(intent);
            assertEquals(
                    "PNBRQK".charAt(type),
                    new BoardPosition(intent.apply(fen)).squares[square("a8")]);
        }
        String promoted =
                choose(fen, move("a7", "a8").withPromotion(BoardConstants.KNIGHT))
                        .intent
                        .apply(fen);
        assertEquals(MoveOutcome.QUEUED_AS_PREMOVE, choose(promoted, move("a8", "b6")).outcome);
        assertEquals(
                MoveOutcome.Kind.REJECTED,
                choose(fen, move("a7", "a8").withPromotion(BoardConstants.KING)).outcome.kind());
        assertEquals(
                MoveOutcome.Kind.REJECTED,
                choose(START, move("e2", "e4").withPromotion(BoardConstants.QUEEN)).outcome.kind());
    }

    @Test
    public void castlingIgnoresCheckAndBlockersButRequiresRightsAndRook() {
        PremoveRules.Intent castle = choose(START, move("e1", "h1")).intent;
        assertNotNull(castle);
        BoardPosition result = new BoardPosition(castle.apply(START));
        assertEquals('K', result.squares[square("g1")]);
        assertEquals('R', result.squares[square("f1")]);
        assertEquals(0, result.squares[square("e1")]);
        assertEquals(0, result.squares[square("h1")]);
        assertFalse(result.canCastle(true, true));
        String noRights = START.replace("KQkq", "kq");
        assertEquals(MoveOutcome.Kind.REJECTED, choose(noRights, move("e1", "h1")).outcome.kind());
    }

    @Test
    public void chess960CastlingSupportsStationaryKingsAndOrdinaryKingChoice() {
        String fen = "4k3/8/8/8/8/8/8/5K1R w H - 0 1";
        assertEquals(MoveOutcome.NEEDS_CASTLE_CHOICE, choose(fen, move("f1", "g1")).outcome);
        BoardPosition castle =
                new BoardPosition(choose(fen, move("f1", "g1").withCastle(true)).intent.apply(fen));
        assertEquals('R', castle.squares[square("f1")]);
        BoardPosition ordinary =
                new BoardPosition(
                        choose(fen, move("f1", "g1").withCastle(false)).intent.apply(fen));
        assertEquals('R', ordinary.squares[square("h1")]);
        fen = "4k3/8/8/8/8/8/8/6KR w H - 0 1";
        assertNotNull(choose(fen, move("g1", "g1")).intent);
        assertNotNull(choose(fen, move("g1", "h1")).intent);
    }

    @Test
    public void captureAndCheckWordsDoNotAddLegalityRestrictionsToSpokenPremoves() {
        List<LegalMove> moves = PremoveRules.moves(START, Variant.STANDARD, BoardConstants.WHITE);
        assertEquals(
                MoveResolver.Resolution.Kind.MOVE,
                PremoveRules.spokenMove(moves, "Bxh6+", MoveResolver.LeadingB.EITHER).kind);
        assertEquals(
                MoveResolver.Resolution.Kind.MOVE,
                PremoveRules.spokenMove(moves, "exd3", MoveResolver.LeadingB.EITHER).kind);
    }

    @Test
    public void textAndDictationResolveAgainstGeometryInsteadOfEngineLegality() {
        List<LegalMove> moves = PremoveRules.moves(START, Variant.STANDARD, BoardConstants.WHITE);
        assertEquals(
                MoveResolver.Resolution.Kind.MOVE,
                MoveResolver.coordinates(moves, Variant.STANDARD, square("c1"), square("h6"), -1)
                        .kind);
        assertEquals(
                MoveResolver.Resolution.Kind.MOVE,
                MoveResolver.spokenSan(moves, "Bh6", MoveResolver.LeadingB.EITHER).kind);
        String fen = "4k3/P7/8/8/8/8/8/4K3 w - - 0 1";
        moves = PremoveRules.moves(fen, Variant.STANDARD, BoardConstants.WHITE);
        assertEquals(
                MoveResolver.Resolution.Kind.NEEDS_PROMOTION,
                MoveResolver.coordinates(moves, Variant.STANDARD, square("a7"), square("a8"), -1)
                        .kind);
    }
}
