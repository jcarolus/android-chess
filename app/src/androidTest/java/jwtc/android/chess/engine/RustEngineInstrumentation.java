package jwtc.android.chess.engine;

import android.app.Instrumentation;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import jwtc.android.chess.hotspotboard.HotspotBoardApi;
import jwtc.android.chess.hotspotboard.HotspotVariantInstrumentation;
import jwtc.android.chess.services.DisplayedPosition;
import jwtc.android.chess.services.EcoService;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.tools.ImportApi;
import jwtc.chess.GameRecord;
import jwtc.chess.LegalMove;
import jwtc.chess.Move;
import jwtc.chess.MoveResolver;
import jwtc.chess.Pgn;
import jwtc.chess.Pos;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;
import jwtc.chess.board.BoardPosition;

/** Device smoke test of the real JNI and EngineSession path, with no Activity. */
public final class RustEngineInstrumentation extends Instrumentation {
    private static final String START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";
    private boolean ecoOnly;
    private boolean bulkEditOnly;
    private boolean analysisOnly;
    private boolean importOnly;
    private boolean ownershipOnly;
    private boolean textMoveOnly;
    private boolean hotspotOnly;
    private boolean startingPositionOnly;
    private boolean previewOnly;
    private boolean premoveOnly;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        bulkEditOnly = arguments != null && "bulk-edit".equals(arguments.getString("suite"));
        ecoOnly = arguments != null && "eco".equals(arguments.getString("suite"));
        analysisOnly = arguments != null && "analysis".equals(arguments.getString("suite"));
        importOnly = arguments != null && "import".equals(arguments.getString("suite"));
        ownershipOnly = arguments != null && "ownership".equals(arguments.getString("suite"));
        textMoveOnly = arguments != null && "text-move".equals(arguments.getString("suite"));
        hotspotOnly = arguments != null && "hotspot".equals(arguments.getString("suite"));
        startingPositionOnly =
                arguments != null && "starting-position".equals(arguments.getString("suite"));
        previewOnly = arguments != null && "preview".equals(arguments.getString("suite"));
        premoveOnly = arguments != null && "premove".equals(arguments.getString("suite"));
        start();
    }

    @Override
    public void onStart() {
        Bundle report = new Bundle();
        try {
            if (premoveOnly) {
                runOnMainSync(jwtc.android.chess.lichess.PremoveInstrumentation::verify);
                report.putString(
                        "stream",
                        "Multiple premoves, speculative Positions, execution legality and Clock isolation passed\n");
                finish(-1, report);
                return;
            }
            if (previewOnly) {
                runOnMainSync(jwtc.android.chess.services.MovePreviewInstrumentation::verify);
                report.putString(
                        "stream",
                        "Move previews, accessibility queries and Clock isolation passed\n");
                finish(-1, report);
                return;
            }
            if (bulkEditOnly) {
                jwtc.chess.BulkGameEditInstrumentation.verify(getTargetContext());
                report.putString("stream", "Bulk Game edits and transaction rollback passed\n");
                finish(-1, report);
                return;
            }
            if (startingPositionOnly) {
                jwtc.android.chess.analyze.AnalysisInstrumentation.verifyStartingPosition();
                report.putString("stream", "Starting Position and retained continuations passed\n");
                finish(-1, report);
                return;
            }
            if (hotspotOnly) {
                HotspotVariantInstrumentation.verify();
                report.putString("stream", "Hotspot variant compatibility passed\n");
                finish(-1, report);
                return;
            }
            if (textMoveOnly) {
                textMoveEntry();
                report.putString("stream", "Text move resolution and execution passed\n");
                finish(-1, report);
                return;
            }
            if (ownershipOnly) {
                boardOwnership();
                report.putString(
                        "stream", "Independent Games and displayed Hotspot Position passed\n");
                finish(-1, report);
                return;
            }
            if (importOnly) {
                jwtc.android.chess.tools.ImportPipelineInstrumentation.verify(this);
                jwtc.android.chess.matecollection.PracticePositionSelectionInstrumentation.verify(
                        this);
                jwtc.chess.ImportFingerprintInstrumentation.verify(getTargetContext());
                importedGamesValidateOnOpening();
                explicitRookFileCastling();
                pgnReplayPreservesBranchesAndRollback();
                report.putString(
                        "stream",
                        "Deferred import validation, PGN replay, variants, branches and rollback passed\n");
                finish(-1, report);
                return;
            }
            if (ecoOnly) {
                ecoLookupPreservesLivePosition();
                report.putString("stream", "ECO lookup, and live-position preservation passed\n");
                finish(-1, report);
                return;
            }
            jwtc.android.chess.analyze.AnalysisInstrumentation.verify(this);
            sessionSequentialAnalysis(false);
            sessionSequentialAnalysis(true);
            if (analysisOnly) {
                report.putString("stream", "Sequential analysis passed\n");
                finish(-1, report);
                return;
            }
            jwtc.android.chess.tools.ImportPipelineInstrumentation.verify(this);
            jwtc.android.chess.matecollection.PracticePositionSelectionInstrumentation.verify(this);
            jwtc.chess.ImportFingerprintInstrumentation.verify(getTargetContext());
            runOnMainSync(jwtc.android.chess.services.MovePreviewInstrumentation::verify);
            runOnMainSync(jwtc.android.chess.lichess.PremoveInstrumentation::verify);
            boardSnapshots();
            boardOwnership();
            HotspotVariantInstrumentation.verify();
            importedGamesValidateOnOpening();
            explicitRookFileCastling();
            pgnReplayPreservesBranchesAndRollback();
            kingOfTheHillPersistence();
            nativeContract();
            nativeBoardContract();
            sessionMove();
            sessionAbort();
            nativeProgress();
            sessionTimedStop();
            sessionRestart();
            sessionSuppressQueued(false);
            sessionSuppressQueued(true);
            sessionAnalysisAndError();
            sessionForAnalysisSelectsRustForStandardHistory();
            sessionForAnalysisUsesRustForDuck();
            sessionForAnalysisUsesRustForChess960Castling();
            sessionPlaysAChess960Game();
            sessionCastlesWhenTheKingCouldAlsoStepThere();
            sessionPuzzleMateScoreIsSideToMove();
            sessionDuckTurns(false);
            sessionDuckTurns(true);
            sessionDuckPendingAndStale();
            duckPositionIdentity();
            textMoveEntry();
            gameApiSanDisambiguationUsesRustBoardApi();
            gameApiPromotionRequiresLegalMove();
            ecoLookupPreservesLivePosition();
            report.putString(
                    "stream",
                    "Rust engine: replay, progress, timing, stop ordering, abort/restart, navigation, teardown, terminal, errors, Analysis backend selection (Standard, Duck, Chess 960), the stateless board-operations API, GameApi SAN disambiguation, and ECO lookup/non-mutation passed\n");
            finish(-1, report);
        } catch (Throwable error) {
            report.putString("stream", "FAIL: " + error + "\n");
            finish(0, report);
        }
    }

    private void textMoveEntry() {
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    check(
                            game.initFEN("4k3/8/8/8/8/8/8/1R2KR2 w KQ - 0 1", true),
                            "Text Chess960 castling setup failed");
                    check(
                            text(game, 60, 63, -1).kind != MoveResolver.Resolution.Kind.MOVE,
                            "Empty rook square accepted");
                    LegalMove textCastle = text(game, 60, 61, -1).move;
                    check(textCastle != null, "Text Chess960 king-to-rook castle rejected");
                    check(
                            "e1f1".equals(textCastle.coordinate),
                            "Chess960 UCI must target the rook");
                    game.move(textCastle.packed, -1);
                    check(game.getCurrentPly() == 1, "Text Chess960 castle was not recorded");

                    GameApi standard = new GameApi();
                    check(
                            standard.initFEN("4k3/8/8/8/8/8/8/R3K2R w KQ - 0 1", true),
                            "Text standard castling setup failed");
                    check(
                            text(standard, 60, 62, -1).kind != MoveResolver.Resolution.Kind.MOVE,
                            "King destination accepted");
                    LegalMove standardCastle = text(standard, 60, 63, -1).move;
                    check(standardCastle != null, "Rook destination rejected");
                    check(
                            "e1g1".equals(standardCastle.coordinate),
                            "Standard UCI must target the king destination");
                    GameApi promotion = new GameApi();
                    check(
                            promotion.initFEN("8/P6k/8/8/8/8/7K/8 w - - 0 1", true),
                            "Text promotion setup failed");
                    check(
                            text(promotion, 8, 0, -1).kind != MoveResolver.Resolution.Kind.MOVE,
                            "Missing promotion accepted");
                    LegalMove knight = text(promotion, 8, 0, BoardConstants.KNIGHT).move;
                    check(
                            knight != null && knight.coordinate.equals("a7a8n"),
                            "Explicit knight rejected");
                    check("a7a8n".equals(knight.coordinate), "Knight promotion UCI is invalid");
                    GameApi enPassant = new GameApi();
                    check(
                            enPassant.initFEN("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1", true),
                            "Text en passant setup failed");
                    LegalMove capture = text(enPassant, 28, 19, -1).move;
                    check(capture != null, "Text en passant rejected");
                    enPassant.move(capture.packed, -1);
                    check(
                            enPassant.getFEN().startsWith("4k3/8/3P4/8/"),
                            "En passant did not remove the pawn");
                });
    }

    private static MoveResolver.Resolution text(GameApi game, int from, int to, int promotion) {
        return MoveResolver.coordinates(game.legalMoves(), game.variant(), from, to, promotion);
    }

    private void kingOfTheHillPersistence() throws Exception {
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame(Variant.KING_OF_THE_HILL);
                    check(
                            game.variant() == Variant.KING_OF_THE_HILL
                                    && !game.variant().supportsOexEngine(),
                            "Hill variant not selected");
                    EngineSession session =
                            EngineSession.forPlay(getTargetContext(), game, new Listener());
                    session.selectForPlay(true, null, !game.variant().supportsOexEngine(), true);
                    check(session.isBuiltin(), "Hill game selected an OEX engine");
                    session.close();
                    check(game.requestMove("e4") && game.requestMove("e5"), "Hill opening failed");
                    String saved = game.exportFullPGN();
                    check(saved.contains("[Variant \"King of the Hill\"]"), "Missing variant tag");
                    game.newGame();
                    check(
                            game.loadPGN(saved) && game.variant() == Variant.KING_OF_THE_HILL,
                            "Hill PGN reload failed");
                    check(game.variant() == Variant.KING_OF_THE_HILL, "PGN reload lost hill rules");
                    check(
                            game.loadPGN(
                                    "[Variant \"King of the Hill\"]\n[FEN \"7k/8/8/8/8/3K4/8/8 w - - 0 1\"]\n\n*"),
                            "Hill FEN import failed");
                    check(game.requestMove("Kd4"), "Hill move failed");
                    check(
                            game.getState() == BoardConstants.HILL_WIN && game.isEnded(),
                            "Hill move did not end game");
                    saved = game.exportFullPGN();
                    check(saved.contains("[Result \"1-0\"]"), "Hill winner not exported");
                    check(
                            game.stepBack()
                                    && !game.isEnded()
                                    && game.variant() == Variant.KING_OF_THE_HILL,
                            "Hill undo failed");
                    check(
                            game.stepForward() && game.getState() == BoardConstants.HILL_WIN,
                            "Hill redo failed");
                    check(
                            game.loadPGN(saved) && game.getState() == BoardConstants.HILL_WIN,
                            "Completed hill PGN reload failed");
                    check(
                            game.loadPGN(
                                    "[Variant \"King of the Hill\"]\n[FEN \"7k/8/8/8/8/3K4/8/8 w - - 99 1\"]\n\n*"),
                            "Draw position import failed");
                    check(
                            game.requestMove("Kd4") && game.getState() == BoardConstants.DRAW_50,
                            "Hill overrode fifty-move draw");
                    check(
                            game.exportFullPGN().contains("[Result \"1/2-1/2\"]"),
                            "Draw result not exported");
                });
    }

    private void boardSnapshots() {
        RustBoard board = new RustBoard();
        assertSnapshot(board);
        check(board.requestMove(52, 36) != 0, "Snapshot e4 failed");
        String afterE4 = board.toFEN();
        assertSnapshot(board);
        check(board.requestMove(12, 28) != 0, "Snapshot e5 failed");
        assertSnapshot(board);
        board.undo();
        check(afterE4.equals(board.toFEN()), "Undo lost snapshot");
        assertSnapshot(board);
        board.removePiece(BoardConstants.WHITE, 36);
        check(
                board.pieceAt(BoardConstants.WHITE, 36) == BoardConstants.FIELD,
                "Edit retained piece");
        assertSnapshot(board);
        board.putPiece(36, BoardConstants.QUEEN, BoardConstants.WHITE);
        board.setTurn(BoardConstants.WHITE);
        board.setCastlingsEPAnd50(0, 0, 0, 0, -1, 0);
        board.commitBoard();
        assertSnapshot(board);
        check(
                board.getWhiteCanCastleShort() == 0 && board.getTurn() == BoardConstants.WHITE,
                "Setup retained old metadata");
        board.reset();
        assertSnapshot(board);
        board.initRandomFisher(42);
        assertSnapshot(board);
        board.newGame(Variant.DUCK);
        String duckStart = board.toFEN();
        assertSnapshot(board);
        check(board.requestMove(52, 36) != 0, "Snapshot Duck preview failed");
        assertSnapshot(board);
        check(board.requestDuckMove(27) != 0, "Snapshot Duck placement failed");
        check(board.getDuckPos() == 27, "Duck snapshot retained old square");
        assertSnapshot(board);
        board.undo();
        check(duckStart.equals(board.toFEN()), "Duck undo mutated earlier snapshot");
        assertSnapshot(board);
        board.setVariant(Variant.STANDARD);
        check(board.getDuckPos() == -1, "Variant change retained duck");
        assertSnapshot(board);
        check(board.initFEN(START), "Snapshot load failed");
        check(!board.initFEN("invalid"), "Invalid FEN accepted");
        check(START.equals(board.toFEN()), "Invalid load changed snapshot");
        assertSnapshot(board);
    }

    private void assertSnapshot(RustBoard board) {
        BoardPosition expected = new BoardPosition(board.toFEN());
        check(
                board.getTurn() == (expected.white ? BoardConstants.WHITE : BoardConstants.BLACK),
                "Snapshot turn mismatch");
        check(board.getDuckPos() == expected.duck(), "Snapshot duck mismatch");
        check(board.getEnpassantPosition() == expected.ep, "Snapshot en passant mismatch");
        check(
                board.getWhiteCanCastleLong() == (expected.canCastle(true, false) ? 1 : 0),
                "Snapshot white long castle mismatch");
        check(
                board.getWhiteCanCastleShort() == (expected.canCastle(true, true) ? 1 : 0),
                "Snapshot white short castle mismatch");
        check(
                board.getBlackCanCastleLong() == (expected.canCastle(false, false) ? 1 : 0),
                "Snapshot black long castle mismatch");
        check(
                board.getBlackCanCastleShort() == (expected.canCastle(false, true) ? 1 : 0),
                "Snapshot black short castle mismatch");
        for (int square = 0; square < 64; square++) {
            for (int colour : new int[] {BoardConstants.WHITE, BoardConstants.BLACK}) {
                check(
                        board.pieceAt(colour, square)
                                == BoardPosition.pieceType(expected.squares[square], colour),
                        "Snapshot piece mismatch at " + square);
            }
        }
    }

    private void boardOwnership() {
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    for (String san :
                            new String[] {"Nf3", "Nf6", "Ng1", "Ng8", "Nf3", "Nf6", "Ng1", "Ng8"}) {
                        check(game.requestMove(san), "Repetition move failed: " + san);
                    }
                    check(
                            game.getEngineState() == BoardConstants.DRAW_REPEAT,
                            "Queries lost repetition history");
                    check(
                            game.stepBack() && game.getEngineState() != BoardConstants.DRAW_REPEAT,
                            "Undo retained repetition draw");
                    check(
                            game.stepForward()
                                    && game.getEngineState() == BoardConstants.DRAW_REPEAT,
                            "Redo lost repetition draw");
                    String fen = game.getFEN();
                    GameApi observer = new GameApi();
                    check(observer.getFEN().equals(START), "New Game did not start independently");
                    check(observer.requestMove("d4"), "Second Game could not move");
                    String observerFen = observer.getFEN();
                    check(game.getFEN().equals(fen), "Second Game changed first Position");
                    game.newGame();
                    check(
                            observer.getFEN().equals(observerFen),
                            "First Game reset changed second Position");
                    DisplayedPosition.publish(observer);
                    HotspotBoardApi hotspot = new HotspotBoardApi();
                    check(hotspot.getFEN().equals(observerFen), "Hotspot lost displayed Position");
                    observer.newGame();
                    check(
                            hotspot.getFEN().equals(observerFen),
                            "Hotspot Position changed with another Game");
                    check(
                            game.loadPGN("1. e4 e5 (1... c5 2. Nf3) 2. Nf3 *"),
                            "Variation import failed");
                    String pgn = game.exportFullPGN();
                    fen = game.getFEN();
                    check(!game.loadPGN("1. e4 e5 2. Ke4 *"), "Illegal PGN accepted");
                    check(
                            fen.equals(game.getFEN()) && pgn.equals(game.exportFullPGN()),
                            "Failed import changed game");
                    game.newGameRandomFischer(518);
                    check(
                            game.variant() == Variant.CHESS_960,
                            "Chess960 seed 518 lost its variant");
                    observer.newGame();
                    check(
                            game.variant() == Variant.CHESS_960,
                            "Second Game changed Chess960 variant");
                    DisplayedPosition.publish(game);
                    check(
                            new HotspotBoardApi().variant() == Variant.CHESS_960,
                            "Hotspot lost displayed Chess960 variant");
                    check(
                            game.initFEN("4k3/8/8/8/8/8/8/1R2K1R1 w KQ - 0 1", true),
                            "Chess960 setup failed");
                    check(
                            game.requestMove("O-O") && game.variant() == Variant.CHESS_960,
                            "Castling lost Chess960 variant");
                    check(
                            game.variant() == Variant.CHESS_960,
                            "Castled Position lost Chess960 variant");
                    check(
                            game.initFEN("4k3/8/8/8/8/8/8/R5KR w KQ - 0 1", true),
                            "Stationary king setup failed");
                    check(
                            game.isAmbiguousCastle(62, 62) != 0 && game.requestMoveCastle(62, 62),
                            "Stationary king castle failed");
                    check(
                            game.initFEN("4k3/8/8/8/8/8/8/R3K2R w KQ - 0 1", true),
                            "King-to-rook setup failed");
                    check(game.requestMove(60, 63), "King-to-rook castle request failed");
                    game.newGame(Variant.KING_OF_THE_HILL);
                    DisplayedPosition.publish(game);
                    check(
                            new HotspotBoardApi().variant() == Variant.KING_OF_THE_HILL,
                            "Hotspot lost displayed Hill variant");
                    game.reset();
                    check(
                            game.isLegalPosition() == 0 && game.getMoveArraySize() == 0,
                            "Empty setup accepted");
                    game.putPiece(60, BoardConstants.KING, BoardConstants.WHITE);
                    game.putPiece(4, BoardConstants.KING, BoardConstants.BLACK);
                    game.commitBoard();
                    check(game.isLegalPosition() == 1, "Valid edited board rejected");
                    game.newGame(Variant.DUCK);
                    check(
                            game.getMyDuckPos() == game.getDuckPos(),
                            "Starting Duck position appears unfinished");
                    String start = game.getFEN();
                    check(game.requestMove(52, 36), "Duck piece preview failed");
                    check(
                            game.hasPendingDuckMove()
                                    && game.getMyDuckPos() == -1
                                    && game.pieceAt(BoardConstants.WHITE, 36)
                                            == BoardConstants.PAWN,
                            "Duck preview not displayed");
                    check(!game.requestDuckMove(36), "Duck placed on occupied square");
                    check(
                            game.stepBack() && start.equals(game.getFEN()),
                            "Duck preview undo failed");
                    check(
                            game.requestMove(52, 36) && game.requestDuckMove(27),
                            "Duck completion failed");
                    fen = game.getFEN();
                    check(
                            game.stepBack() && game.stepForward() && fen.equals(game.getFEN()),
                            "Duck replay failed");
                });
    }

    private void explicitRookFileCastling() {
        for (String[] example :
                new String[][] {
                    {"8/4k3/8/8/8/8/8/4KR1R w F - 0 1", "O-O", "5RKR", "7"},
                    {"8/4k3/8/8/8/8/8/RR2K3 w B - 0 1", "O-O-O", "R1KR4", "7"},
                    {"4kr1r/8/8/8/8/8/4K3/8 b f - 0 1", "O-O", "5rkr", "0"},
                    {"rr2k3/8/8/8/8/8/4K3/8 b b - 0 1", "O-O-O", "r1kr4", "0"}
                }) {
            GameApi game = new GameApi();
            check(game.loadPGN("[FEN \"" + example[0] + "\"]\n*"), "Rook-file PGN rejected");
            check(game.variant() == Variant.CHESS_960, "Rook-file rights did not select Chess 960");
            check(
                    "Chess960".equals(game.getPGNHeadProperty("Variant")),
                    "Imported Variant tag missing");
            GameApi.PositionSnapshot start = game.getPositionSnapshot(game.getRootNode());
            check(game.requestMove(example[1]), "Explicit-rook castle rejected");
            check(
                    game.getFEN()
                            .split(" ")[0]
                            .split("/")[Integer.parseInt(example[3])]
                            .equals(example[2]),
                    "Wrong rook moved during castling");
            RustSearchRequest request =
                    RustSearchRequest.fromSnapshot(
                            1,
                            game.getPositionSnapshot(game.getCurrentNode()),
                            1,
                            0,
                            true,
                            Variant.CHESS_960);
            check(
                    request.getHistory()[0].endsWith(
                            example[0].contains(" F ")
                                    ? "f1"
                                    : example[0].contains(" B ")
                                            ? "b1"
                                            : example[0].contains(" f ") ? "f8" : "b8"),
                    "Engine history lost explicit rook");
            check(game.stepBack() && game.getFEN().equals(start.fen), "Undo lost explicit rights");
            check(game.stepForward(), "Castling replay failed");
            String pgn = game.exportFullPGN();
            GameApi restored = new GameApi();
            check(
                    restored.loadPGN(pgn)
                            && restored.variant() == Variant.CHESS_960
                            && restored.getFEN().equals(game.getFEN()),
                    "Export lost castling position or variant");
        }
        GameApi orthodox = new GameApi();
        check(
                orthodox.initFEN("4k3/8/8/8/8/8/8/R3K2R w HA - 0 1", true)
                        && orthodox.variant() == Variant.CHESS_960,
                "Orthodox file-letter rights did not select Chess 960");
    }

    private void importedGamesValidateOnOpening() {
        GameApi game = new ImportApi();
        GameRecord record =
                GameRecord.fromPgn("[Event \"Imported\"]\n1. e4 e5 (1... c5 2. Nf3) 2. Nf3 *");
        check(game.loadGame(record), "Valid imported game did not open");
        String saved = game.exportFullPGN(), fen = game.getFEN();
        for (String pgn :
                new String[] {
                    "1. e4 e5 2. Ke4 *", "1. e4 e5 (1... c5 2. Ke4) *", "[FEN \"invalid\"]\n1. e4 *"
                }) {
            record = GameRecord.fromPgn(pgn);
            check(pgn.equals(record.pgn), "Import changed the original PGN");
            check(!game.loadGame(record), "Opening accepted illegal imported PGN");
            check(game.getLastPgnError() != null, "Opening omitted the validation error");
            check(
                    saved.equals(game.exportFullPGN()) && fen.equals(game.getFEN()),
                    "Opening invalid import changed the previous game");
        }
    }

    private void pgnReplayPreservesBranchesAndRollback() {
        GameApi game = new ImportApi();
        String illegalBranch = "1. e4 e5 (1... c5 2. Ke4) *";
        try {
            PgnReplay.validate(Pgn.parse(illegalBranch));
            throw new AssertionError("SAN batch accepted an illegal branch");
        } catch (IllegalArgumentException expected) {
            check(
                    expected.getMessage().contains("SAN token"),
                    "SAN batch omitted the failing move");
        }
        for (String pgn :
                new String[] {
                    "[Event \"Branches\"]\n\n{root} 1. e4 $1 {main} e5 (1... c5 {Sicilian} 2. Nf3 (2. Nc3) d6) (1... e6 2. d4) 2. Nf3 Nc6 *",
                    "1. Ng1f3 Nf6 2. Ng1 Ng8 3. Nf3 Nf6 4. Ng1 Ng8 *",
                    "[Variant \"Fischerandom\"]\n[FEN \"4k3/8/8/8/8/8/8/1R2K1R1 w KQ - 0 1\"]\n\n1. O-O (1. O-O-O) *",
                    "[Variant \"Duck\"]\n\n1. e4@d5 (1. d4@e5 d5@e4) e5@d4 2. Nf3@c6 *",
                    "[Variant \"Duck\"]\n[FEN \"4k3/8/8/8/8/8/4R3/4K3 w - - 0 1\"]\n\n1. Rxe8 *",
                    "[Variant \"King of the Hill\"]\n[FEN \"7k/8/8/8/8/3K4/8/8 w - - 0 1\"]\n\n1. Kd4 (1. Ke4) *",
                    "[FEN \"4k3/P7/8/8/8/8/7p/4K3 w - - 0 1\"]\n\n1. a8=Q+ *",
                    "[FEN \"4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1\"]\n\n1. exd6 *"
                }) {
            check(game.loadPGN(pgn), "Replay rejected " + pgn);
            RustBoardResult batch = PgnReplay.validate(Pgn.parse(pgn));
            check(
                    batch.fen.equals(game.getFEN())
                            && batch.hashKey == game.getHashKey()
                            && batch.boardState() == game.getEngineState(),
                    "SAN batch differed from Java replay: " + pgn);
            String saved = game.exportFullPGN();
            String fen = game.getFEN();
            int state = game.getEngineState();
            if (game.variant() == Variant.CHESS_960) {
                check(saved.contains("[Variant \"Chess960\"]"), "Exported Variant is not Chess960");
            }
            check(!game.loadPGN(illegalBranch), "Illegal branch accepted");
            check(
                    saved.equals(game.exportFullPGN()) && fen.equals(game.getFEN()),
                    "Failed replay changed game");
            check(game.loadPGN(saved), "Exported replay rejected");
            check(
                    saved.equals(game.exportFullPGN())
                            && fen.equals(game.getFEN())
                            && state == game.getEngineState(),
                    "Replay round trip changed game");
        }
        check(
                game.loadPGN("1. Nf3 Nf6 2. Ng1 Ng8 3. Nf3 Nf6 4. Ng1 Ng8 *"),
                "Repetition replay failed");
        check(game.getEngineState() == BoardConstants.DRAW_REPEAT, "Replay lost repetition draw");
        check(game.loadPGN("[Variant \"Duck\"]\n\n1. e4@d5 *"), "Duck replay failed");
        String saved = game.exportFullPGN(), fen = game.getFEN();
        for (String invalid :
                new String[] {
                    "[Variant \"Duck\"]\n\n1. e4 *", "[Variant \"Duck\"]\n\n1. e4@a1 *"
                }) {
            check(!game.loadPGN(invalid), "Unfinished or illegal Duck turn accepted");
            check(
                    saved.equals(game.exportFullPGN()) && fen.equals(game.getFEN()),
                    "Failed Duck replay changed game");
        }
        check(game.requestMove("e5@d4"), "Replay retained stale native position after close");
    }

    private void nativeContract() {
        long handle = RustNative.create();
        try {
            RustSearchResult result =
                    RustNative.search(
                            handle,
                            new RustSearchRequest(
                                    248,
                                    Variant.STANDARD,
                                    START,
                                    new String[] {"e2e4", "e7e5"},
                                    2,
                                    0,
                                    true));
            check(
                    result.searchId == 248
                            && result.completedDepth == 2
                            && result.hasEvaluation
                            && !result.bestMove.isEmpty(),
                    "Native replay did not complete");
            boolean failed = false;
            try {
                RustNative.search(
                        handle,
                        new RustSearchRequest(
                                249, Variant.STANDARD, START, new String[] {"e2e5"}, 1, 0, true));
            } catch (IllegalArgumentException expected) {
                failed = true;
            }
            check(failed, "Invalid history was accepted");
            RustSearchResult duck =
                    RustNative.search(
                            handle,
                            new RustSearchRequest(
                                    250,
                                    Variant.DUCK,
                                    START,
                                    new String[] {"e2e4@d5", "e7e5"},
                                    1,
                                    0,
                                    true));
            RustSearchResult completeDuck =
                    RustNative.search(
                            handle,
                            new RustSearchRequest(
                                    250,
                                    Variant.DUCK,
                                    START,
                                    new String[] {"e2e4@d5"},
                                    1,
                                    0,
                                    true));
            check(
                    duck.bestMove.equals(completeDuck.bestMove)
                            && duck.score == completeDuck.score
                            && duck.bestMove.contains("@"),
                    "Pending history not prepared at complete position");
            failed = false;
            try {
                RustNative.search(
                        handle,
                        new RustSearchRequest(
                                250,
                                Variant.DUCK,
                                START,
                                new String[] {"e2e4", "e7e5@d5"},
                                1,
                                0,
                                true));
            } catch (IllegalArgumentException expected) {
                failed = true;
            }
            check(failed, "Incomplete middle history accepted");
            RustSearchResult chess960 =
                    RustNative.search(
                            handle,
                            new RustSearchRequest(
                                    251,
                                    Variant.CHESS_960,
                                    "4k3/8/8/8/8/8/8/1R2K1R1 w KQ - 0 1",
                                    new String[0],
                                    2,
                                    0,
                                    true));
            check(
                    chess960.searchId == 251
                            && chess960.hasEvaluation
                            && !chess960.bestMove.isEmpty(),
                    "Chess 960 variant was rejected by the native search");
        } finally {
            RustNative.destroy(handle);
        }
    }

    /**
     * Round-trips a snapshot through every RustBoardNative entry point, without touching GameApi.
     */
    private void nativeBoardContract() {
        RustBoardResult query = RustBoardNative.query(Variant.STANDARD, START, new String[0]);
        check(
                query.turnWhite
                        && query.gameState == 0
                        && !query.inCheck
                        && query.halfmoveClock == 0
                        && query.repetitionCount == 0
                        && query.castleWhiteKingside
                        && query.castleWhiteQueenside
                        && query.castleBlackKingside
                        && query.castleBlackQueenside
                        && query.fen.equals(START),
                "Board query did not reproduce the starting position");
        for (int count : query.captured) {
            check(count == 0, "Opening position reported a capture");
        }

        RustBoardResult legal = RustBoardNative.legalMoves(Variant.STANDARD, START, new String[0]);
        String[] moves = RustBoardResult.words(legal.moves);
        check(
                moves.length == 20,
                "Expected 20 legal moves from the starting position, got " + moves.length);
        boolean hasE4 = false;
        for (String move : moves) {
            if (move.equals("e2e4")) {
                hasE4 = true;
            }
        }
        check(hasE4, "Legal moves omitted e2e4");

        RustBoardResult san = RustBoardNative.san(Variant.STANDARD, START, new String[0], "e2e4");
        check(san.san.equals("e4"), "Wrong SAN for e2e4: " + san.san);

        RustBoardResult applied =
                RustBoardNative.applyMove(Variant.STANDARD, START, new String[0], "e2e4");
        check(
                !applied.turnWhite
                        && applied.gameState == 0
                        && applied.fen.equals(
                                "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1"),
                "Move application did not advance the position: " + applied.fen);

        RustBoardResult king =
                RustBoardNative.pieceAt(Variant.STANDARD, START, new String[0], "e1");
        check(king.piece == 'K', "Expected a White king on e1");
        RustBoardResult empty =
                RustBoardNative.pieceAt(Variant.STANDARD, START, new String[0], "e4");
        check(empty.piece == 0, "Expected e4 to be empty on the starting position");

        String attackersFen = "4k3/8/8/8/8/8/PPPPPPPP/RNBQKBNR w - - 0 1";
        RustBoardResult attackers =
                RustBoardNative.attackers(
                        Variant.STANDARD, attackersFen, new String[0], true, "d3");
        String[] attackerSquares = RustBoardResult.words(attackers.attackers);
        check(
                attackerSquares.length == 2,
                "Expected two attackers of d3, got " + attackerSquares.length);

        boolean failed = false;
        try {
            RustBoardNative.query(Variant.STANDARD, "not a fen", new String[0]);
        } catch (IllegalArgumentException expected) {
            failed = true;
        }
        check(failed, "Invalid FEN was accepted");
    }

    private void sessionMove() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    session[0] =
                            EngineSession.forRustTesting(
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            try {
                                                check(
                                                        game.getCurrentPly() == 0
                                                                && game.getFEN().equals(START),
                                                        "Rust changed the live board during search");
                                                check(
                                                        game.applyMove(move, duck)
                                                                && game.getCurrentPly() == 1,
                                                        "Rust move could not be applied through GameApi");
                                            } catch (Throwable error) {
                                                failure.set(error);
                                            } finally {
                                                done.countDown();
                                            }
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(
                                                    new AssertionError("Session search failed"));
                                            done.countDown();
                                        }
                                    });
                    session[0].play(SearchLimit.ply(2));
                });
        try {
            check(done.await(30, TimeUnit.SECONDS), "Session search timed out");
            if (failure.get() != null) {
                throw new AssertionError(failure.get());
            }
        } finally {
            runOnMainSync(() -> session[0].close());
        }
    }

    private void sessionAbort() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    session[0] =
                            EngineSession.forRustTesting(
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            failure.set(
                                                    new AssertionError(
                                                            "Aborted search delivered a move"));
                                        }
                                    });
                    session[0].play(SearchLimit.ply(10));
                    session[0].abort(
                            () -> {
                                if (!session[0].isReady() || game.getCurrentPly() != 0) {
                                    failure.set(
                                            new AssertionError(
                                                    "Abort did not leave the game idle"));
                                }
                                done.countDown();
                            });
                });
        try {
            check(done.await(10, TimeUnit.SECONDS), "Abort timed out");
            if (failure.get() != null) {
                throw new AssertionError(failure.get());
            }
        } finally {
            runOnMainSync(() -> session[0].close());
        }
    }

    private void nativeProgress() {
        final long progressHandle = RustNative.create();
        ArrayList<RustSearchResult> progress = new ArrayList<>();
        try {
            RustSearchResult result =
                    RustNative.search(
                            progressHandle,
                            new RustSearchRequest(
                                    300, Variant.STANDARD, START, new String[0], 0, 60_000, false),
                            event -> {
                                check(
                                        Looper.myLooper() != Looper.getMainLooper(),
                                        "Native search ran on UI thread");
                                progress.add(event);
                                RustNative.stop(progressHandle);
                            });
            check(
                    progress.size() == 1 && result.interrupted && result.completedDepth == 1,
                    "Stop did not retain completed progress");
            check(
                    result.searchId == 300
                            && progress.get(0).searchId == 300
                            && result.bestMove.equals(progress.get(0).bestMove)
                            && result.nodes >= progress.get(0).nodes
                            && result.elapsedMicros >= progress.get(0).elapsedMicros
                            && !result.principalVariation.isEmpty(),
                    "Invalid typed progress");
        } finally {
            RustNative.destroy(progressHandle);
        }
        long handle = RustNative.create();
        try {
            RustNative.stop(handle);
            RustSearchResult result =
                    RustNative.search(
                            handle,
                            new RustSearchRequest(
                                    301, Variant.STANDARD, START, new String[0], 10, 0, true));
            check(
                    result.interrupted && !result.hasEvaluation && result.bestMove.isEmpty(),
                    "Pre-depth interruption fabricated a result");
        } finally {
            RustNative.destroy(handle);
        }
    }

    private void sessionTimedStop() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        AtomicInteger moves = new AtomicInteger();
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame();
                    session[0] =
                            EngineSession.forRustTesting(
                                    game,
                                    new Listener() {
                                        boolean stopping;

                                        @Override
                                        public void OnEngineInfo(String message, float score) {
                                            if (stopping) {
                                                return;
                                            }
                                            stopping = true;
                                            session[0].stop(
                                                    () -> {
                                                        try {
                                                            check(
                                                                    Looper.myLooper()
                                                                            == Looper
                                                                                    .getMainLooper(),
                                                                    "Completion off main thread");
                                                            check(
                                                                    moves.get() == 1
                                                                            && session[0].isReady(),
                                                                    "Stop completed before move delivery");
                                                        } catch (Throwable error) {
                                                            failure.set(error);
                                                        }
                                                        done.countDown();
                                                    });
                                        }

                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            if (Looper.myLooper() != Looper.getMainLooper()) {
                                                failure.set(
                                                        new AssertionError("Move off main thread"));
                                            }
                                            moves.incrementAndGet();
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(new AssertionError("Timed search failed"));
                                            done.countDown();
                                        }
                                    });
                    session[0].play(SearchLimit.millis(60_000));
                });
        await(done, failure, session);
    }

    private void sessionRestart() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        AtomicInteger phase = new AtomicInteger();
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame();
                    session[0] =
                            EngineSession.forRustTesting(
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            if (phase.get() != 1) {
                                                failure.set(
                                                        new AssertionError(
                                                                "Obsolete move after abort"));
                                            }
                                            done.countDown();
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(new AssertionError("Restart failed"));
                                            done.countDown();
                                        }
                                    });
                    session[0].play(SearchLimit.ply(10));
                    session[0].abort(
                            () -> {
                                if (!session[0].isReady()) {
                                    failure.set(new AssertionError("Restart not safe"));
                                }
                                phase.set(1);
                                session[0].play(SearchLimit.ply(2));
                            });
                    session[0].play(
                            SearchLimit.ply(
                                    1)); // Busy requests must not replace the aborted worker.
                });
        await(done, failure, session);
    }

    private void sessionSuppressQueued(boolean close) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame();
                    session[0] =
                            EngineSession.forRustTesting(
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            failure.set(
                                                    new AssertionError(
                                                            "Obsolete queued move delivered"));
                                        }
                                    });
                    session[0].play(SearchLimit.ply(1));
                    // Keep the main queue blocked while the worker queues its result.
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                    }
                    if (close) {
                        session[0].close();
                        session[0].close();
                        session[0].play(SearchLimit.ply(1));
                        new Handler(Looper.getMainLooper()).postDelayed(done::countDown, 200);
                    } else {
                        GameApi.PositionMove move =
                                game.getPositionSnapshot(game.getCurrentNode()).findMove("e2e4");
                        game.applyMove(move.move, -1);
                        session[0].stop(done::countDown);
                    }
                });
        await(done, failure, session);
    }

    private void sessionSequentialAnalysis(boolean navigate) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        AtomicInteger completed = new AtomicInteger();
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame();
                    GameApi.PositionSnapshot parent =
                            game.getPositionSnapshot(game.getCurrentNode());
                    game.applyMove(parent.findMove("e2e4").move, -1);
                    GameApi.PositionSnapshot current =
                            game.getPositionSnapshot(game.getCurrentNode());
                    session[0] =
                            EngineSession.forRustTesting(
                                    game,
                                    new Listener() {
                                        @Override
                                        public void onAnalysisComplete(
                                                String fen, String best, EngineEvaluation value) {
                                            if (completed.incrementAndGet() == 1) {
                                                new Handler(Looper.getMainLooper())
                                                        .post(
                                                                () ->
                                                                        session[0].analyze(
                                                                                current, 100));
                                            } else {
                                                done.countDown();
                                            }
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(
                                                    new AssertionError(
                                                            "Sequential analysis failed"));
                                            done.countDown();
                                        }
                                    });
                    session[0].analyze(parent, 100);
                    if (navigate) {
                        game.undoMove();
                        session[0].abort(() -> session[0].analyze(parent, 100));
                    }
                });
        await(done, failure, session);
    }

    private void sessionAnalysisAndError() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        AtomicInteger completed = new AtomicInteger();
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame();
                    session[0] =
                            EngineSession.forRustTesting(
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            failure.set(
                                                    new AssertionError(
                                                            "Analysis delivered a Play move"));
                                        }

                                        @Override
                                        public void onAnalysisComplete(
                                                String fen,
                                                String best,
                                                EngineEvaluation evaluation) {
                                            try {
                                                check(
                                                        Looper.myLooper() == Looper.getMainLooper(),
                                                        "Analysis off main thread");
                                                check(
                                                        best.isEmpty()
                                                                && evaluation != null
                                                                && evaluation.mate
                                                                && evaluation.value == 0,
                                                        "Terminal mate is not mate 0");
                                                check(
                                                        completed.incrementAndGet() == 1,
                                                        "Duplicate completion");
                                                session[0].stop(
                                                        () ->
                                                                session[0].analyze(
                                                                        "invalid fen", 100));
                                            } catch (Throwable error) {
                                                failure.set(error);
                                                done.countDown();
                                            }
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            if (completed.incrementAndGet() != 2) {
                                                failure.set(
                                                        new AssertionError(
                                                                "Wrong or duplicate error"));
                                            }
                                            session[0].stop(done::countDown);
                                        }
                                    });
                    session[0].analyze("7k/6Q1/5K2/8/8/8/8/8 b - - 0 1", 100);
                });
        await(done, failure, session);
    }

    /** Exercises the production EngineSession.forAnalysis entry point, not forRustTesting. */
    private void sessionForAnalysisSelectsRustForStandardHistory() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame();
                    GameApi.PositionMove e4 =
                            game.getPositionSnapshot(game.getCurrentNode()).findMove("e2e4");
                    game.applyMove(e4.move, -1);
                    GameApi.PositionMove e5 =
                            game.getPositionSnapshot(game.getCurrentNode()).findMove("e7e5");
                    game.applyMove(e5.move, -1);
                    check(game.isStandardVariant(), "Fresh game was not Standard");
                    session[0] =
                            EngineSession.forAnalysis(
                                    getContext(),
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            failure.set(
                                                    new AssertionError(
                                                            "Analysis delivered a Play move"));
                                        }

                                        @Override
                                        public void onAnalysisComplete(
                                                String fen,
                                                String best,
                                                EngineEvaluation evaluation) {
                                            try {
                                                check(
                                                        fen.equals(
                                                                game.getPositionSnapshot(
                                                                                game
                                                                                        .getCurrentNode())
                                                                        .fen),
                                                        "Wrong position reported");
                                                check(
                                                        best != null && !best.isEmpty(),
                                                        "Standard analysis with history produced no move");
                                            } catch (Throwable error) {
                                                failure.set(error);
                                            } finally {
                                                done.countDown();
                                            }
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(
                                                    new AssertionError("Standard analysis failed"));
                                            done.countDown();
                                        }
                                    },
                                    EngineSession.LOCAL_ENGINE_ID);
                    check(
                            session[0].supportsAnalysis(),
                            "Built-in Analysis session did not support analysis");
                    session[0].analyzeCurrentPosition(500);
                });
        await(done, failure, session);
    }

    /** Duck Analysis uses the Rust Engine. */
    private void sessionForAnalysisUsesRustForDuck() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame(Variant.DUCK);
                    check(game.requestMove("e4@d5"), "Duck recorded turn");
                    String original = game.getFEN();
                    check(!game.isStandardVariant(), "Duck game was reported as Standard");
                    session[0] =
                            EngineSession.forAnalysis(
                                    getContext(),
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            failure.set(
                                                    new AssertionError(
                                                            "Analysis delivered a Play move"));
                                        }

                                        @Override
                                        public void onAnalysisComplete(
                                                String fen,
                                                String best,
                                                EngineEvaluation evaluation) {
                                            try {
                                                check(
                                                        best.contains("@"),
                                                        "Duck analysis omitted placement");
                                                check(
                                                        game.getFEN().equals(original),
                                                        "Analysis mutated Duck board");
                                            } catch (Throwable error) {
                                                failure.set(error);
                                            } finally {
                                                done.countDown();
                                            }
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(new AssertionError("Duck analysis failed"));
                                            done.countDown();
                                        }
                                    },
                                    EngineSession.LOCAL_ENGINE_ID);
                    session[0].analyze(game.getPositionSnapshot(game.getRootNode()), 500);
                });
        await(done, failure, session);
    }

    /**
     * A FEN-only position can carry Chess 960 castling rights with no Variant tag at all, and such
     * a game is now Rust-eligible: it must resolve to a move the live board still recognizes.
     */
    private void sessionForAnalysisUsesRustForChess960Castling() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    check(
                            game.initFEN("4k3/8/8/8/8/8/8/1R2K1R1 w KQ - 0 1", true),
                            "Could not load a Chess 960-shaped FEN");
                    check(
                            game.variant() == Variant.CHESS_960,
                            "Off-square castling rights were not reported as Chess 960");
                    session[0] =
                            EngineSession.forAnalysis(
                                    getContext(),
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            failure.set(
                                                    new AssertionError(
                                                            "Analysis delivered a Play move"));
                                        }

                                        @Override
                                        public void onAnalysisComplete(
                                                String fen,
                                                String best,
                                                EngineEvaluation evaluation) {
                                            try {
                                                check(
                                                        best != null && !best.isEmpty(),
                                                        "Chess 960 analysis produced no move");
                                                GameApi.PositionMove move =
                                                        game.getPositionSnapshot(
                                                                        game.getCurrentNode())
                                                                .findMove(best);
                                                check(
                                                        move != null,
                                                        "Resolved Chess 960 move "
                                                                + best
                                                                + " did not match a legal move");
                                            } catch (Throwable error) {
                                                failure.set(error);
                                            } finally {
                                                done.countDown();
                                            }
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(
                                                    new AssertionError(
                                                            "Chess 960 analysis failed"));
                                            done.countDown();
                                        }
                                    },
                                    EngineSession.LOCAL_ENGINE_ID);
                    session[0].analyzeCurrentPosition(500);
                });
        await(done, failure, session);
    }

    /**
     * Drives a full Chess 960 Play search through {@link RustLocalEngine}: the returned move,
     * castling or not, must resolve and apply through the live board.
     */
    private void sessionPlaysAChess960Game() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    check(
                            game.initFEN("4k3/8/8/8/8/8/8/1R2K1R1 w KQ - 0 1", true),
                            "Could not load a Chess 960-shaped FEN");
                    session[0] =
                            EngineSession.forRustTesting(
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            try {
                                                check(
                                                        game.applyMove(move, duck)
                                                                && game.getCurrentPly() == 1,
                                                        "Chess 960 move could not be applied through GameApi");
                                            } catch (Throwable error) {
                                                failure.set(error);
                                            } finally {
                                                done.countDown();
                                            }
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(
                                                    new AssertionError(
                                                            "Chess 960 Play search failed"));
                                            done.countDown();
                                        }
                                    });
                    session[0].play(SearchLimit.ply(2));
                });
        await(done, failure, session);
    }

    /**
     * Castling moves this king to g1, where it can also step, but only castling mates. Both Play
     * and Analysis must deliver the castling move.
     */
    private void sessionCastlesWhenTheKingCouldAlsoStepThere() throws Exception {
        String mateByCastling = "5k2/R7/8/1B6/2B5/8/7P/5K1R w H - 0 1";
        for (boolean analysis : new boolean[] {false, true}) {
            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<Throwable> failure = new AtomicReference<>();
            EngineSession[] session = new EngineSession[1];
            runOnMainSync(
                    () -> {
                        GameApi game = new GameApi();
                        check(game.initFEN(mateByCastling, true), "Could not load mate position");
                        GameApi.PositionSnapshot position =
                                game.getPositionSnapshot(game.getCurrentNode());
                        check(Move.isOO(position.findMove("f1h1").move), "f1h1 is not castling");
                        check(!Move.isOO(position.findMove("f1g1").move), "f1g1 is castling");
                        Listener listener =
                                new Listener() {
                                    private void verify(int move) {
                                        if (!Move.isOO(move)) {
                                            failure.set(
                                                    new AssertionError(
                                                            "Engine stepped instead of castling"));
                                        }
                                        done.countDown();
                                    }

                                    @Override
                                    public void OnEngineMove(int move, int duck, int score) {
                                        verify(move);
                                    }

                                    @Override
                                    public void onAnalysisComplete(
                                            String fen, String best, EngineEvaluation evaluation) {
                                        verify(position.findTurn(best).move);
                                    }

                                    @Override
                                    public void OnEngineError() {
                                        failure.set(new AssertionError("Castling search failed"));
                                        done.countDown();
                                    }
                                };
                        if (analysis) {
                            session[0] =
                                    EngineSession.forAnalysis(
                                            getContext(),
                                            game,
                                            listener,
                                            EngineSession.LOCAL_ENGINE_ID);
                            session[0].analyzeCurrentPosition(500);
                        } else {
                            session[0] = EngineSession.forRustTesting(game, listener);
                            session[0].play(SearchLimit.ply(2));
                        }
                    });
            await(done, failure, session);
        }
    }

    /** Black to move mates in one: the puzzle session must deliver the side-to-move mate score. */
    private void sessionPuzzleMateScoreIsSideToMove() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    check(
                            game.initFEN(
                                    "rnbqkbnr/pppp1ppp/8/4p3/6P1/5P2/PPPPP2P/RNBQKBNR b KQkq g3 0 2",
                                    true),
                            "Could not load the Black-to-move mate position");
                    session[0] =
                            EngineSession.forPuzzles(
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            try {
                                                check(
                                                        score == BoardConstants.VALUATION_MATE,
                                                        "Expected the side-to-move mate score but got "
                                                                + score);
                                            } catch (Throwable error) {
                                                failure.set(error);
                                            } finally {
                                                done.countDown();
                                            }
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(new AssertionError("Puzzle search failed"));
                                            done.countDown();
                                        }
                                    });
                    session[0].play(SearchLimit.ply(2));
                });
        await(done, failure, session);
    }

    /**
     * {@code GameApi.requestMove(String)} resolves SAN tokens against the Rust board's legal moves:
     * a pinned piece sharing a destination with another of the same kind must not count as a second
     * candidate, and Chess 960 castling SAN must still resolve and apply.
     */
    private void gameApiSanDisambiguationUsesRustBoardApi() {
        runOnMainSync(
                () -> {
                    GameApi pinned = new GameApi();
                    check(
                            pinned.initFEN("8/8/1N2k3/8/4n3/1n6/8/3KQ3 b - - 0 1", true),
                            "Could not load the pin position");
                    check(
                            pinned.requestMove("Nc5"),
                            "Nc5 should resolve to the sole legal, unpinned knight");
                    check(
                            pinned.getFEN().startsWith("8/8/1N2k3/2n5/4n3/8/8/3KQ3"),
                            "Wrong knight moved for Nc5: " + pinned.getFEN());

                    GameApi capture = new GameApi();
                    check(
                            capture.requestMove("e4")
                                    && capture.requestMove("d5")
                                    && capture.requestMove("exd5"),
                            "Capturing SAN token should resolve via Rust's reported capture flag");

                    GameApi promotion = new GameApi();
                    check(
                            promotion.initFEN("8/P6k/8/8/8/8/7K/8 w - - 0 1", true),
                            "Could not load the promotion position");
                    check(
                            promotion.requestMove("a8=Q"),
                            "Promotion SAN token should resolve and apply");
                    check(
                            promotion.getFEN().startsWith("Q7/7k"),
                            "Wrong promotion result: " + promotion.getFEN());

                    GameApi castle960 = new GameApi();
                    check(
                            castle960.initFEN("4k3/8/8/8/8/8/8/1R2K1R1 w KQ - 0 1", true),
                            "Could not load a Chess 960-shaped FEN");
                    check(
                            castle960.variant() == Variant.CHESS_960,
                            "Off-square castling rights were not reported as Chess 960");
                    check(
                            castle960.requestMove("O-O"),
                            "Chess 960 O-O should resolve via the Rust board API");
                    check(castle960.getCurrentPly() == 1, "Castling move was not recorded");
                });
    }

    private void gameApiPromotionRequiresLegalMove() throws Exception {
        int e7 = Pos.fromString("e7");
        int e8 = Pos.fromString("e8");
        int d8 = Pos.fromString("d8");
        int h8 = Pos.fromString("h8");
        int e2 = Pos.fromString("e2");
        int e1 = Pos.fromString("e1");
        int d1 = Pos.fromString("d1");
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    check(
                            game.initFEN("3r4/4P2k/8/8/8/8/7K/8 w - - 0 1", true),
                            "Could not load white promotion position");
                    String fen = game.getFEN();
                    check(game.isPromotionMove(e7, e8), "Legal forward promotion rejected");
                    check(game.isPromotionMove(e7, d8), "Legal capture promotion rejected");
                    check(!game.isPromotionMove(e7, h8), "Illegal sideways promotion accepted");
                    check(fen.equals(game.getFEN()), "Promotion query changed the position");
                    check(
                            game.initFEN("4r3/4P2k/8/8/8/8/7K/8 w - - 0 1", true),
                            "Could not load blocked promotion position");
                    check(!game.isPromotionMove(e7, e8), "Blocked forward promotion accepted");
                    check(
                            !game.isPromotionMove(e7, d8),
                            "Promotion capture onto empty square accepted");
                    check(
                            game.initFEN("3rr3/4P2k/8/8/8/8/8/4K3 w - - 0 1", true),
                            "Could not load pinned promotion position");
                    check(!game.isPromotionMove(e7, d8), "Illegal pinned promotion accepted");
                    check(
                            game.initFEN("8/7k/8/8/8/8/4p2K/3R4 b - - 0 1", true),
                            "Could not load black promotion position");
                    check(game.isPromotionMove(e2, e1), "Legal black forward promotion rejected");
                    check(game.isPromotionMove(e2, d1), "Legal black capture promotion rejected");
                });
    }

    private void ecoLookupPreservesLivePosition() throws Exception {
        GameApi[] game = new GameApi[1];
        EcoService[] eco = new EcoService[1];
        runOnMainSync(
                () -> {
                    game[0] = new GameApi();
                    eco[0] = new EcoService(game[0]);
                    check(
                            eco[0].getAvailableMoves().isEmpty(),
                            "Unloaded ECO book should be empty");
                    eco[0].load(getTargetContext().getAssets());
                });
        long deadline = android.os.SystemClock.uptimeMillis() + 10000;
        boolean[] loaded = {false};
        while (!loaded[0] && android.os.SystemClock.uptimeMillis() < deadline) {
            Thread.sleep(100);
            runOnMainSync(() -> loaded[0] = !eco[0].getAvailableMoves().isEmpty());
        }
        check(loaded[0], "ECO book did not load");
        runOnMainSync(
                () -> {
                    assertEcoProbePreservesPosition(game[0], eco[0]);
                    for (String san :
                            new String[] {"e4", "e5", "Nf3", "Nc6", "Bb5", "a6", "Ba4", "Nf6"}) {
                        check(game[0].requestMove(san), "Could not play opening move " + san);
                        assertEcoProbePreservesPosition(game[0], eco[0]);
                    }
                    check(game[0].requestMove("O-O"), "Could not castle in opening");
                    assertEcoProbePreservesPosition(game[0], eco[0]);
                    check(
                            "Ruy Lopez: Morphy Defense"
                                    .equals(eco[0].getEcoNameByHash(game[0].getHashKey())),
                            "Opening not named");
                    check(
                            game[0].goTo(game[0].getRootNode()),
                            "Could not navigate to opening root");
                    assertEcoProbePreservesPosition(game[0], eco[0]);
                    check(
                            game[0].initFEN(START.replace("0 1", "100 1"), true),
                            "Could not load drawn position");
                    assertEcoProbePreservesPosition(game[0], eco[0]);
                    game[0].newGame(Variant.DUCK);
                    assertEcoProbePreservesPosition(game[0], eco[0]);
                    check(game[0].requestMove("e4@d5"), "Could not play Duck turn");
                    assertEcoProbePreservesPosition(game[0], eco[0]);
                    check(
                            game[0].initFEN("4k3/8/8/8/8/8/8/R5KR w KQ - 0 1", true),
                            "Could not load Chess 960");
                    assertEcoProbePreservesPosition(game[0], eco[0]);
                    // The book lists this position only as 1. d4 d5 2. Nf3.
                    game[0].newGame();
                    for (String san : new String[] {"Nf3", "d5", "d4"}) {
                        check(game[0].requestMove(san), "Could not play transposition " + san);
                    }
                    check(
                            "Queen's Pawn Game: Zukertort Variation"
                                    .equals(eco[0].getEcoNameByHash(game[0].getHashKey())),
                            "Transposed opening not named");
                });
    }

    private void assertEcoProbePreservesPosition(GameApi game, EcoService eco) {
        String fen = game.getFEN();
        long hash = game.getHashKey();
        Object node = game.getCurrentNode();
        int ply = game.getCurrentPly();
        ArrayList<Integer> legal = new ArrayList<>();
        for (int i = 0; i < game.getMoveArraySize(); i++) {
            legal.add(game.getMoveArrayAt(i));
        }
        check(
                fen.equals(game.getFEN()) && hash == game.getHashKey(),
                "ECO probe mutated live position");
        check(
                node == game.getCurrentNode() && ply == game.getCurrentPly(),
                "ECO probe changed navigation");
        check(legal.size() == game.getMoveArraySize(), "ECO probe changed legal moves");
        for (int i = 0; i < legal.size(); i++) {
            check(legal.get(i) == game.getMoveArrayAt(i), "ECO probe changed move ordering");
        }
    }

    private void duckPositionIdentity() {
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame(Variant.DUCK);
                    check(
                            game.requestMove("e4@d5") && game.requestMove("e5@e2"),
                            "First Duck path");
                    GameApi.PositionSnapshot original =
                            game.getPositionSnapshot(game.getCurrentNode());
                    game.undoMove();
                    game.undoMove();
                    check(
                            game.requestMove("e4@a5") && game.requestMove("e5@e2"),
                            "Second Duck path");
                    check(original.fen.equals(game.getFEN()), "Expected equal final FENs");
                    check(!game.isCurrentPosition(original), "Duck history identity lost");
                });
    }

    private void sessionDuckTurns(boolean terminal) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame(Variant.DUCK);
                    if (terminal) {
                        check(
                                game.initFEN("4k3/4R3/8/3$4/8/8/8/4K3 w - - 0 1", true),
                                "Duck terminal setup");
                    }
                    session[0] =
                            EngineSession.forPlay(
                                    getContext(),
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            try {
                                                check(
                                                        terminal ? duck == -1 : duck >= 0,
                                                        "Duck result placement");
                                                check(
                                                        game.applyMove(move, duck),
                                                        "Duck result application");
                                                check(
                                                        !game.hasPendingDuckMove(),
                                                        "Engine left incomplete turn");
                                                GameApi.PositionSnapshot snapshot =
                                                        game.getPositionSnapshot(
                                                                game.getCurrentNode());
                                                RustSearchRequest request =
                                                        RustSearchRequest.fromSnapshot(
                                                                252,
                                                                snapshot,
                                                                1,
                                                                0,
                                                                false,
                                                                Variant.DUCK);
                                                check(
                                                        request.getHistory().length == 1,
                                                        "Duck history length");
                                                check(
                                                        terminal
                                                                ? request.getHistory()[0].equals(
                                                                        "e7e8")
                                                                : request.getHistory()[0].contains(
                                                                        "@"),
                                                        "Duck history coordinate");
                                                if (terminal) {
                                                    check(
                                                            game.isEnded(),
                                                            "King capture did not end game");
                                                } else {
                                                    String fen = snapshot.fen;
                                                    game.undoMove();
                                                    game.nextMove();
                                                    check(
                                                            game.getFEN().equals(fen),
                                                            "History lost duck placement");
                                                }
                                            } catch (Throwable error) {
                                                failure.set(error);
                                            } finally {
                                                done.countDown();
                                            }
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(new AssertionError("Duck Play failed"));
                                            done.countDown();
                                        }
                                    });
                    session[0].selectForPlay(false, EngineSession.LOCAL_ENGINE_ID, true, false);
                    session[0].play(SearchLimit.ply(2));
                });
        await(done, failure, session);
    }

    private void sessionDuckPendingAndStale() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineSession[] session = new EngineSession[1];
        AtomicInteger callbacks = new AtomicInteger();
        runOnMainSync(
                () -> {
                    GameApi game = new GameApi();
                    game.newGame(Variant.DUCK);
                    GameApi.PositionSnapshot root = game.getPositionSnapshot(game.getCurrentNode());
                    session[0] =
                            EngineSession.forAnalysis(
                                    getContext(),
                                    game,
                                    new Listener() {
                                        @Override
                                        public void OnEngineStarted() {
                                            callbacks.incrementAndGet();
                                        }

                                        @Override
                                        public void OnEngineMove(int move, int duck, int score) {
                                            failure.set(new AssertionError("Stale Duck move"));
                                        }

                                        @Override
                                        public void onAnalysisComplete(
                                                String fen, String best, EngineEvaluation value) {
                                            failure.set(new AssertionError("Stale Duck analysis"));
                                        }

                                        @Override
                                        public void OnEngineError() {
                                            failure.set(new AssertionError("Pending Duck error"));
                                        }
                                    },
                                    EngineSession.LOCAL_ENGINE_ID);
                    check(game.requestMove(52, 36), "Interactive piece move");
                    String pending = game.getFEN();
                    session[0].play(SearchLimit.ply(1));
                    session[0].analyzeCurrentPosition(100);
                    session[0].analyze(root, 100);
                    session[0].analyze(START, 100);
                    check(
                            session[0].isReady() && game.getFEN().equals(pending),
                            "Pending request changed board or dispatched");
                    new Handler(Looper.getMainLooper())
                            .post(
                                    () -> {
                                        try {
                                            check(
                                                    callbacks.get() == 0,
                                                    "Pending search dispatched");
                                            check(
                                                    game.requestDuckMove(27),
                                                    "Complete interactive placement");
                                            session[0].analyzeCurrentPosition(100);
                                            game.undoMove();
                                            session[0].stop(done::countDown);
                                        } catch (Throwable error) {
                                            failure.set(error);
                                            done.countDown();
                                        }
                                    });
                });
        await(done, failure, session);
    }

    private void await(
            CountDownLatch done, AtomicReference<Throwable> failure, EngineSession[] session)
            throws Exception {
        try {
            check(done.await(30, TimeUnit.SECONDS), "Session check timed out");
            if (failure.get() != null) {
                throw new AssertionError(failure.get());
            }
        } finally {
            runOnMainSync(() -> session[0].close());
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static class Listener implements EngineListener {
        public void OnEngineMove(int move, int duck, int score) {}

        public void OnEngineInfo(String message, float value) {}

        public void OnEngineStarted() {}

        public void OnEngineAborted() {}

        public void OnEngineError() {}
    }
}
