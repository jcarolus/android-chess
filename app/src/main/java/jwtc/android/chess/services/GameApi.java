package jwtc.android.chess.services;

import android.content.res.Resources;
import android.util.Log;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import jwtc.android.chess.engine.PgnReplay;
import jwtc.android.chess.engine.RustBoard;
import jwtc.android.chess.lichess.watch.WatchAccess;
import jwtc.chess.GameRecord;
import jwtc.chess.GameTree;
import jwtc.chess.GameTree.Node;
import jwtc.chess.LegalMove;
import jwtc.chess.Move;
import jwtc.chess.MoveResolver;
import jwtc.chess.PGNEntry;
import jwtc.chess.Pgn;
import jwtc.chess.PgnDate;
import jwtc.chess.PgnDocument;
import jwtc.chess.PgnSyntaxError;
import jwtc.chess.PgnTimeControl;
import jwtc.chess.Pos;
import jwtc.chess.Variant;
import jwtc.chess.board.BoardConstants;
import jwtc.chess.board.BoardPosition;
import jwtc.chess.board.PositionAttacks;

/*
Owns game history and coordinates Rust-backed board operations
Implements PGN functionality
Deals with some parts of move notation
 */
public class GameApi {
    private static final String TAG = "GameApi";
    protected ArrayList<GameListener> listeners = new ArrayList<>();
    private final RustBoard board;
    private final DisplayPosition authoritativePosition;
    private DisplayPosition previewPosition;
    private DisplayPosition premovePosition;
    private PositionSnapshot previewOrigin;

    /** Read-only board queries for rendering and exploration; gameplay uses GameApi directly. */
    public final class DisplayPosition {
        private final RustBoard source;
        private final BoardPosition placement;
        private final Variant displayVariant;
        private final int displayedMove;
        private final String notation;

        private DisplayPosition(RustBoard source) {
            this.source = source;
            placement = null;
            displayVariant = null;
            displayedMove = 0;
            notation = null;
        }

        private DisplayPosition(String fen, int move, String notation) {
            source = null;
            placement = new BoardPosition(fen);
            displayVariant = GameApi.this.variant();
            displayedMove = move;
            this.notation = notation;
        }

        public Variant variant() {
            return placement == null ? source.variant() : displayVariant;
        }

        public String getFEN() {
            return placement == null ? source.toFEN() : placement.fen();
        }

        public int getTurn() {
            return placement != null
                    ? GameApi.this.getTurn()
                    : source == board ? GameApi.this.getTurn() : source.getTurn();
        }

        public int getState() {
            return placement != null
                    ? BoardConstants.PLAY
                    : source == board ? GameApi.this.getState() : source.getState();
        }

        public int getDuckPos() {
            return placement == null ? source.getDuckPos() : placement.duck();
        }

        public int pieceAt(int color, int square) {
            return placement == null
                    ? source.pieceAt(color, square)
                    : BoardPosition.pieceType(placement.squares[square], color);
        }

        public boolean hasAnyPieceOnPosition(int square) {
            return square == getDuckPos()
                    || pieceAt(BoardConstants.WHITE, square) != BoardConstants.FIELD
                    || pieceAt(BoardConstants.BLACK, square) != BoardConstants.FIELD;
        }

        public int getMyMove() {
            return placement == null ? source.getMyMove() : displayedMove;
        }

        /** Where the last move placed the Duck, or -1 when it did not place one. */
        public int getMyDuckPos() {
            return placement == null ? source.getMyDuckPos() : -1;
        }

        public String getMyMoveToString() {
            return placement != null
                    ? notation
                    : source == board ? GameApi.this.getMyMoveToString() : source.getMySan();
        }

        public int[] getAttackerPositionsTo(int square, int color) {
            return placement == null
                    ? source.getAttackerPositionsTo(square, color)
                    : PositionAttacks.attackers(placement, square, color);
        }
    }

    public DisplayPosition getDisplayedPosition() {
        return previewPosition != null
                ? previewPosition
                : premovePosition != null ? premovePosition : authoritativePosition;
    }

    public boolean hasPremovePosition() {
        return premovePosition != null;
    }

    /** Displays editable FEN data without asking the engine to accept a legal Position. */
    protected void showPremovePosition(String fen, int move, String notation) {
        if (fen == null && premovePosition == null) {
            return;
        }
        if (fen != null
                && premovePosition != null
                && fen.equals(premovePosition.getFEN())
                && move == premovePosition.getMyMove()) {
            return;
        }
        premovePosition = fen == null ? null : new DisplayPosition(fen, move, notation);
        dispatchPreviewPositionChanged();
    }

    public boolean hasMovePreview() {
        return previewPosition != null;
    }

    /** Applies a resolved legal move on a detached board, preserving repetition history. */
    public boolean previewMove(int move) {
        if (hasPendingDuckMove() || isEnded()) {
            return false;
        }
        RustBoard preview = board.copyPosition();
        if (preview.move(move) == 0) {
            return false;
        }
        previewOrigin = getPositionSnapshot(currentNode);
        previewPosition = new DisplayPosition(preview);
        dispatchPreviewPositionChanged();
        return true;
    }

    public void clearMovePreview() {
        if (previewPosition == null) {
            return;
        }
        previewPosition = null;
        previewOrigin = null;
        dispatchPreviewPositionChanged();
    }

    private void reconcileMovePreview() {
        if (previewPosition != null && (!isCurrentPosition(previewOrigin) || isEnded())) {
            clearMovePreview();
        }
    }

    private void dispatchPreviewPositionChanged() {
        for (GameListener listener : listeners) {
            listener.onPreviewPositionChanged();
        }
    }

    private final Map<Node, RustBoard.Snapshot> recordedPositions;
    public static final int MAX_PGN_SIZE = Pgn.MAX_GAME_SIZE;

    public final HashMap<String, String> pgnTags; //
    private GameTree gameTree;
    private Variant gameVariant;
    private Node currentNode;
    private PGNEntry pendingDuckMove;
    private int promotionPiece = BoardConstants.QUEEN;
    private String importedResult;
    private String lastPgnError;
    private boolean loadingPgn;
    private boolean treeChanged;
    private boolean overwriteContinuation;

    /** Local play replaces future moves; analysis and imports retain variations. */
    public void setOverwriteContinuation(boolean overwrite) {
        overwriteContinuation = overwrite;
    }

    public boolean hasContinuationToOverwrite() {
        return pendingDuckMove == null && currentNode.getNext() != null;
    }

    public boolean hasPendingDuckMove() {
        return pendingDuckMove != null;
    }

    public Variant variant() {
        return board.variant();
    }

    public Node getRootNode() {
        return gameTree.getRoot();
    }

    public String getRootComment() {
        return gameTree.getRootComment();
    }

    public Node getCurrentNode() {
        return currentNode;
    }

    public int getCurrentPly() {
        return currentNode.getPly() + (pendingDuckMove == null ? 0 : 1);
    }

    public boolean isOnMainLine() {
        return gameTree.isMainLine(currentNode);
    }

    public Node getCurrentVariationRoot() {
        return gameTree.variationRoot(currentNode);
    }

    public boolean isAtLineEnd() {
        return pendingDuckMove == null && currentNode.getNext() == null;
    }

    public List<Node> getMainLineNodes() {
        return gameTree.mainLine();
    }

    /** The selected path followed by its preferred continuation, for linear history controls. */
    public List<Node> getCurrentLineNodes() {
        List<Node> line = gameTree.pathTo(currentNode);
        for (Node node = currentNode.getNext(); node != null; node = node.getNext()) {
            line.add(node);
        }
        return Collections.unmodifiableList(line);
    }

    public String getMoveNumber(Node node) {
        return gameTree.moveNumber(node);
    }

    public String getLastPgnError() {
        return lastPgnError;
    }

    public List<Node> getContinuations(Node position) {
        return gameTree.contains(position) ? position.getChildren() : Collections.emptyList();
    }

    /** Immutable input for asynchronous analysis, including notation for legal recommendations. */
    public static final class PositionSnapshot {
        public final String fen;
        public final String initialFen;
        public final String positionCommand;
        private final int[] history;
        private final int[] duckHistory;

        public int[] getHistory() {
            return history.clone();
        }

        public int[] getDuckHistory() {
            return duckHistory.clone();
        }

        public final int turn;
        public final int state;
        public final List<PositionMove> moves;

        private PositionSnapshot(
                String fen,
                int turn,
                int state,
                List<PositionMove> moves,
                String initialFen,
                List<Node> path,
                String positionCommand) {
            this.initialFen = initialFen;
            history = new int[path.size()];
            duckHistory = new int[path.size()];
            for (int i = 0; i < path.size(); i++) {
                history[i] = path.get(i).getEntry().move;
                duckHistory[i] = path.get(i).getEntry().duckMove;
            }
            this.positionCommand = positionCommand;
            this.fen = fen;
            this.turn = turn;
            this.state = state;
            this.moves = Collections.unmodifiableList(moves);
        }

        /**
         * Resolves an engine's move. In Chess 960, castling is the king moving onto its own rook,
         * because its destination can also be an ordinary king move. The destination still means
         * castling when no other move goes there.
         */
        public PositionMove findMove(String uci) {
            for (PositionMove move : moves) {
                if (move.boardCoordinate.equals(uci)) {
                    return move;
                }
            }
            for (PositionMove move : moves) {
                if (move.uci.equals(uci)) {
                    return move;
                }
            }
            return null;
        }

        /** Resolves a search turn, whose Duck placement is a suffix on the piece move. */
        public PositionMove findTurn(String uci) {
            int placement = uci == null ? -1 : uci.indexOf('@');
            if (placement == -1) {
                return findMove(uci);
            }
            PositionMove pieceMove = findMove(uci.substring(0, placement));
            if (pieceMove == null) {
                return null;
            }
            try {
                int duck = Pos.fromString(uci.substring(placement + 1));
                return new PositionMove(
                        pieceMove.move, pieceMove.san, pieceMove.boardCoordinate, duck);
            } catch (Exception invalidSquare) {
                return null;
            }
        }
    }

    /** Main-thread only; both placement and history must match the live board. */
    public boolean isCurrentPosition(PositionSnapshot position) {
        return pendingDuckMove == null
                && position.fen.equals(board.toFEN())
                && position.positionCommand.equals(gameTree.positionCommand(currentNode));
    }

    public static final class PositionMove {
        public final int move;
        public final int duckMove;
        public final String uci;

        /** Rust's coordinate, which uses the rook square for Chess960 castling. */
        public final String boardCoordinate;

        public final String san;

        private PositionMove(LegalMove move) {
            this(move.packed, move.san, move.coordinate, -1);
        }

        private PositionMove(int move, String san, String boardCoordinate, int duckMove) {
            this.move = move;
            this.duckMove = duckMove;
            String placement = duckMove == -1 ? "" : "@" + Pos.toString(duckMove);
            this.boardCoordinate = boardCoordinate + placement;
            this.san = san + placement;
            this.uci =
                    Pos.toString(Move.getFrom(move))
                            + Pos.toString(Move.getTo(move))
                            + (Move.isPromotionMove(move)
                                    ? "pnbrqk".charAt(Move.getPromotionPiece(move))
                                    : "")
                            + placement;
        }
    }

    private static List<PositionMove> positionMoves(List<LegalMove> legalMoves) {
        List<PositionMove> moves = new ArrayList<>();
        for (LegalMove move : legalMoves) {
            moves.add(new PositionMove(move));
        }
        return moves;
    }

    /** Resolves the selected promotion and castling gesture through Rust's legal moves. */
    private PositionMove resolveLegalMove(int from, int to) {
        LegalMove resolved = board.resolveMove(from, to, promotionPiece);
        return resolved == null ? null : new PositionMove(resolved);
    }

    /** Resolves and applies a legal move to the Java-owned snapshot history. */
    private PositionMove applyRustMove(int from, int to) {
        PositionMove resolved = resolveLegalMove(from, to);
        return resolved != null && board.move(resolved.move) != 0 ? resolved : null;
    }

    /**
     * Main-thread only. Inspect a recorded position without dispatching navigation or changing the
     * tree.
     */
    public PositionSnapshot getPositionSnapshot(Node node) {
        if (pendingDuckMove != null || !gameTree.contains(node)) {
            return null;
        }
        if (recordedPositions != null) {
            RustBoard.Snapshot position = recordedPositions.get(node);
            return new PositionSnapshot(
                    position.fen(),
                    node.getTurn(),
                    node.getBoardState(),
                    positionMoves(position.moves),
                    gameTree.getInitialFen(),
                    gameTree.pathTo(node),
                    gameTree.positionCommand(node));
        }
        Node original = currentNode;
        try {
            if (!navigateTo(node)) {
                return null;
            }
            String fen = board.toFEN();
            List<PositionMove> moves = positionMoves(board.legalMoves());
            return new PositionSnapshot(
                    fen,
                    board.getTurn(),
                    board.getState(),
                    moves,
                    gameTree.getInitialFen(),
                    gameTree.pathTo(node),
                    gameTree.positionCommand(node));
        } finally {
            if (!navigateTo(original)) {
                restoreBoard(original, null);
            }
        }
    }

    /** Call after the board has been initialized, never merely to clear a move list. */
    protected final void resetPGNHistory() {
        resetPGNHistory(board.toFEN());
    }

    private void resetPGNHistory(String initialFen) {
        gameVariant = board.variant();
        gameTree =
                new GameTree(
                        initialFen,
                        board.getState(),
                        board.getTurn(),
                        gameVariant == Variant.CHESS_960);
        currentNode = gameTree.getRoot();
        rememberRecordedPosition();
        pendingDuckMove = null;
        importedResult = null;
        treeChanged = true;
    }

    public GameApi() {
        this(false);
    }

    public static GameApi forAnalysis() {
        return new GameApi(true);
    }

    private GameApi(boolean retainRecordedPositions) {
        this.board = new RustBoard();
        authoritativePosition = new DisplayPosition(board);
        // Positions remain available while their nodes are part of the game.
        recordedPositions = retainRecordedPositions ? new WeakHashMap<>() : null;
        pgnTags = new HashMap<String, String>();
        resetPGNHistory();
    }

    private void rememberRecordedPosition() {
        if (recordedPositions != null) {
            recordedPositions.put(currentNode, board.capturePosition());
        }
    }

    protected GameApi(String initialFen, Variant variant) {
        this();
        if (!board.initFEN(initialFen, variant)) {
            throw new IllegalArgumentException("Invalid starting Position");
        }
        resetPGNHistory();
    }

    public void addListener(GameListener listener) {
        this.listeners.add(listener);
    }

    public void removeListener(GameListener listener) {
        this.listeners.remove(listener);
    }

    public String getOpponentPlayerName(int myTurn) {
        return getPGNHeadProperty(myTurn == BoardConstants.BLACK ? "White" : "Black");
    }

    public String getMyPlayerName(int myTurn) {
        return getPGNHeadProperty(myTurn == BoardConstants.WHITE ? "White" : "Black");
    }

    public boolean isEnded() {
        return getFinalState() != -1 || isPositionEnded();
    }

    public boolean isStandardVariant() {
        return board.variant() == Variant.STANDARD;
    }

    public int getState() {
        int finalState = getFinalState();
        if (finalState != -1) {
            return finalState;
        }
        return getEngineState();
    }

    /** Returns the board state without the recorded game's final state. */
    public int getEngineState() {
        return board.getState();
    }

    public int getFinalState() {
        return isAtLineEnd() ? currentNode.getFinalState() : -1;
    }

    public boolean setFinalState(int state) {
        if (!isAtLineEnd() || !gameTree.setFinalState(currentNode, state)) {
            return false;
        }
        if (isOnMainLine()) {
            importedResult = null;
        }
        if (state == BoardConstants.WHITE_FORFEIT_TIME) {
            dispatchPlayerForfeitedOnTime(BoardConstants.WHITE);
        } else if (state == BoardConstants.BLACK_FORFEIT_TIME) {
            dispatchPlayerForfeitedOnTime(BoardConstants.BLACK);
        }
        dispatchState();
        return true;
    }

    /**
     * Ends the Game because the player ran out of time, whichever Position is being viewed. A Duck
     * turn that still misses its placement was not completed, so its piece move is taken back.
     * Returns false, changing nothing, when the Game already has a result.
     */
    public boolean forfeitOnTime(int player) {
        if (!gameTree.forfeitOnTime(player)) {
            return false;
        }
        takeBackPendingDuckMove();
        importedResult = null;
        dispatchPlayerForfeitedOnTime(player);
        dispatchState();
        return true;
    }

    /**
     * The board coordinate of the castling move that takes the king from {@code from} to {@code
     * to}, or null when there is none. Chess 960 castling is written king to rook square.
     */
    public String castleCoordinate(int from, int to) {
        for (LegalMove move : board.legalMoves()) {
            if ((Move.isOO(move.packed) || Move.isOOO(move.packed))
                    && Move.getFrom(move.packed) == from
                    && Move.getTo(move.packed) == to) {
                return move.coordinate;
            }
        }
        return null;
    }

    /** The legal moves of the current position, for {@link MoveResolver}. */
    public List<LegalMove> legalMoves() {
        return board.legalMoves();
    }

    /** Resolves a user's move without changing the position or selected promotion piece. */
    public LegalMove resolveUserMove(int from, int to, int promotion, boolean castle) {
        if (castle) {
            for (LegalMove move : board.legalMoves()) {
                if (Move.getFrom(move.packed) == from
                        && Move.getTo(move.packed) == to
                        && (Move.isOO(move.packed) || Move.isOOO(move.packed))) {
                    return move;
                }
            }
            return null;
        }
        return board.resolveMove(from, to, promotion < 0 ? promotionPiece : promotion);
    }

    public boolean requestMove(int from, int to) {
        Log.i(TAG, "requestMove");
        if (pendingDuckMove != null || isEnded()) {
            return false;
        }

        PositionMove resolved = applyRustMove(from, to);
        if (resolved == null) {
            dispatchIllegalMove();
            return false;
        }

        final int move = board.getMyMove();

        addPGNEntry(board.getNumBoard(), resolved.san, "", move, -1);

        dispatchMove(move);

        return true;
    }

    /**
     * Applies and records a server move without notifying listeners or checking the recorded final
     * state. A null promotion leaves the engine's promotion selection unchanged. Returns the
     * applied move, or zero if the engine rejects it.
     */
    public int applyServerMove(int from, int to, Integer promo) {
        if (promo != null) {
            setPromo(promo);
        }
        PositionMove resolved = applyRustMove(from, to);
        if (resolved == null) {
            return 0;
        }
        int move = board.getMyMove();
        addPGNEntry(board.getNumBoard(), resolved.san, "", move, -1);
        return move;
    }

    public boolean requestMoveCastle(int from, int to) {
        if (pendingDuckMove != null || isEnded()) {
            return false;
        }

        if (board.doCastleMove(from, to) == 0) {
            dispatchIllegalMove();
            return false;
        }
        final int move = board.getMyMove();

        addPGNEntry(board.getNumBoard(), board.getMySan(), "", move, -1);

        dispatchMove(move);

        return true;
    }

    public boolean requestDuckMove(int duckPos) {
        if (!moveDuck(duckPos)) {
            dispatchIllegalMove();
            return false;
        }

        dispatchDuckMove(duckPos);

        return true;
    }

    public boolean isPromotionMove(int from, int to) {
        if (pendingDuckMove != null || isEnded()) {
            return false;
        }
        for (LegalMove move : board.legalMoves()) {
            if (Move.getFrom(move.packed) == from
                    && Move.getTo(move.packed) == to
                    && Move.isPromotionMove(move.packed)) {
                return true;
            }
        }
        return false;
    }

    public void move(int move, int duckMove) {
        if (applyMove(move, duckMove)) {
            dispatchMove(move);
        }
    }

    /** Applies and records a move without notifications; used by importers and engine batches. */
    public boolean applyMove(int move, int duckMove) {
        if (pendingDuckMove != null) {
            return false;
        }
        if (board.move(move) == 0) {
            return false;
        }
        String san = board.getMySan();
        if (duckMove != -1 && board.requestDuckMove(duckMove) == 0) {
            board.undo();
            return false;
        }
        addPGNEntry(board.getNumBoard(), san, "", board.getMyMove(), duckMove);
        return true;
    }

    public void undoMove() {
        stepBack();
    }

    public void nextMove() {
        stepForward();
    }

    public boolean stepBack() {
        if (takeBackPendingDuckMove()) {
            dispatchNavigation();
            return true;
        }
        return currentNode.getParent() != null && goTo(currentNode.getParent());
    }

    private boolean takeBackPendingDuckMove() {
        if (pendingDuckMove == null) {
            return false;
        }
        if (recordedPositions != null) {
            restoreRecordedPosition(currentNode);
        } else {
            board.undo();
        }
        pendingDuckMove = null;
        return true;
    }

    /** Remove a rejected puzzle move. Unlike stepBack, this deliberately discards its subtree. */
    protected final boolean discardLastMove() {
        if (pendingDuckMove != null || currentNode.getParent() == null) {
            return false;
        }
        Node rejected = currentNode;
        if (!navigateTo(rejected.getParent())) {
            return false;
        }
        gameTree.removeContinuation(rejected);
        treeChanged = true;
        return true;
    }

    public boolean stepForward() {
        return currentNode.getNext() != null && goTo(currentNode.getNext());
    }

    public boolean stepInto(Node continuation) {
        return continuation != null
                && continuation.getParent() == currentNode
                && goTo(continuation);
    }

    public boolean goTo(Node target) {
        if (pendingDuckMove != null || !navigateTo(target)) {
            return false;
        }
        dispatchNavigation();
        return true;
    }

    private boolean navigateTo(Node target) {
        if (!gameTree.contains(target)) {
            return false;
        }
        if (recordedPositions != null) {
            if (target != currentNode) {
                restoreRecordedPosition(target);
            }
            return true;
        }
        Node original = currentNode;
        Node common = currentNode, other = target;
        while (common.getPly() > other.getPly()) {
            common = common.getParent();
        }
        while (other.getPly() > common.getPly()) {
            other = other.getParent();
        }
        while (common != other) {
            common = common.getParent();
            other = other.getParent();
        }
        while (currentNode != common) {
            int ply = board.getNumBoard();
            board.undo();
            if (board.getNumBoard() != ply - 1) {
                return false;
            }
            currentNode = currentNode.getParent();
        }
        Deque<Node> path = new ArrayDeque<>();
        for (Node node = target; node != common; node = node.getParent()) {
            path.push(node);
        }
        while (!path.isEmpty()) {
            Node node = path.pop();
            if (!replay(node.getEntry())) {
                restoreBoard(original, null);
                return false;
            }
            currentNode = node;
        }
        return true;
    }

    private boolean replay(PGNEntry entry) {
        if (board.move(entry.move) == 0) {
            return false;
        }
        if (entry.duckMove != -1 && board.requestDuckMove(entry.duckMove) == 0) {
            board.undo();
            return false;
        }
        return true;
    }

    private void restoreBoard(Node target, PGNEntry pending) {
        if (recordedPositions != null) {
            restoreRecordedPosition(target);
        } else {
            if (!board.initFEN(gameTree.getInitialFen(), gameVariant)) {
                throw new IllegalStateException("Cannot restore starting board");
            }
            currentNode = gameTree.getRoot();
            for (Node node : gameTree.pathTo(target)) {
                if (!replay(node.getEntry())) {
                    throw new IllegalStateException("Cannot restore recorded move");
                }
                currentNode = node;
            }
        }
        pendingDuckMove = pending;
        if (pending != null && !replay(pending)) {
            throw new IllegalStateException("Cannot restore pending duck move");
        }
    }

    private void restoreRecordedPosition(Node target) {
        List<RustBoard.Snapshot> path = new ArrayList<>(target.getPly() + 1);
        path.add(recordedPositions.get(gameTree.getRoot()));
        for (Node step : gameTree.pathTo(target)) {
            path.add(recordedPositions.get(step));
        }
        board.restorePath(path);
        currentNode = target;
    }

    /** Returns to the preferred sibling of the nearest variation ancestor. */
    public boolean returnToParentLine() {
        for (Node node = currentNode; node.getParent() != null; node = node.getParent()) {
            if (node.getParent().getNext() != node) {
                return goTo(node.getParent().getNext());
            }
        }
        return false;
    }

    public boolean returnToMainLine() {
        Node target = currentNode;
        for (Node node = currentNode; node.getParent() != null; node = node.getParent()) {
            if (node.getParent().getNext() != node) {
                target = node.getParent().getNext();
            }
        }
        return target != currentNode && goTo(target);
    }

    /** SAN includes the duck square for duck chess. Failure preserves the original position. */
    public Node createVariation(Node branchPoint, String firstMove) {
        if (pendingDuckMove != null || !gameTree.contains(branchPoint)) {
            return null;
        }
        Node original = currentNode;
        if (!navigateTo(branchPoint)) {
            return null;
        }
        if (!applyPGNMove(firstMove)) {
            navigateTo(original);
            return null;
        }
        dispatchNavigation();
        return currentNode;
    }

    public boolean deleteVariation(Node variationRoot) {
        if (pendingDuckMove != null
                || !gameTree.contains(variationRoot)
                || variationRoot.getParent() == null
                || variationRoot.getParent().getNext() == variationRoot) {
            return false;
        }
        for (Node node = currentNode; node != null; node = node.getParent()) {
            if (node == variationRoot && !navigateTo(variationRoot.getParent())) {
                return false;
            }
        }
        gameTree.deleteVariation(variationRoot);
        treeChanged = true;
        dispatchNavigation();
        return true;
    }

    /**
     * Deletes the continuation and every move after it, including nested variations, and returns to
     * its parent position. A cut in the main line also drops an imported game result.
     */
    public boolean truncateAfter(Node continuation) {
        if (pendingDuckMove != null
                || !gameTree.contains(continuation)
                || continuation.getParent() == null) {
            return false;
        }
        boolean mainLine = gameTree.isMainLine(continuation);
        if (!navigateTo(continuation.getParent()) || !gameTree.removeContinuation(continuation)) {
            return false;
        }
        if (mainLine) {
            importedResult = null;
        }
        treeChanged = true;
        dispatchNavigation();
        return true;
    }

    public int countMoves(Node node) {
        return gameTree.countMoves(node);
    }

    /** Replays the retained subtree from a new Starting Position, discarding earlier history. */
    public boolean useCurrentPositionAsStart() {
        if (pendingDuckMove != null || currentNode == gameTree.getRoot()) {
            return false;
        }
        HashMap<String, String> tags = new HashMap<>(pgnTags);
        tags.remove("Setup");
        tags.put("SetUp", "1");
        tags.put("FEN", board.toFEN());
        if (gameVariant.pgnTag() != null) {
            tags.put("Variant", gameVariant.pgnTag());
        }
        String result = gameTree.isMainLine(currentNode) ? gameResult() : "*";
        tags.put("Result", result);
        String moves = gameTree.exportMovesFrom(currentNode);
        if (!loadPGN(Pgn.writeTags(tags) + '\n' + moves + ' ' + result + '\n')) {
            return false;
        }
        pgnTags.put("PlyCount", Integer.toString(getPGNSize()));
        return goTo(gameTree.getRoot());
    }

    public boolean hasVariationsFrom(Node node) {
        return gameTree.hasVariationsFrom(node);
    }

    public boolean isMainLine(Node node) {
        return gameTree.isMainLine(node);
    }

    public boolean promoteVariation(Node variationRoot) {
        if (pendingDuckMove != null || !gameTree.promoteVariation(variationRoot)) {
            return false;
        }
        importedResult = null;
        treeChanged = true;
        dispatchNavigation();
        return true;
    }

    private void dispatchNavigation() {
        dispatchHistoryPositionChanged(getCurrentPly());
        dispatchState();
    }

    /** Compatibility navigation: board numbers always refer to the main line. */
    public void jumpToBoardNum(int toNumBoard) {
        goTo(gameTree.mainLineAt(toNumBoard));
    }

    public int getPGNSize() {
        return gameTree.mainLineEnd().getPly();
    }

    public boolean isAtEndOfPGN() {
        return pendingDuckMove == null && currentNode == gameTree.mainLineEnd();
    }

    public synchronized boolean isLegalMove(int from, int to) {
        int checkMove = Move.makeMove(from, to);
        int size = board.getMoveArraySize();
        int move;
        for (int i = 0; i < size; i++) {
            move = board.getMoveArrayAt(i);
            if (Move.equalPositions(checkMove, move)) {
                return true;
            }
        }
        return false;
    }

    public void newGame() {
        newGame(Variant.STANDARD);
    }

    /** Chess 960 starts from a random arrangement; see {@link #newGameRandomFischer(int)}. */
    public void newGame(Variant variant) {
        if (variant == Variant.CHESS_960) {
            newGameRandomFischer(-1);
            return;
        }

        pgnTags.clear();
        pgnTags.put("Event", "?");
        pgnTags.put("Site", "?");
        pgnTags.put("Round", "?");
        pgnTags.put("White", "?");
        pgnTags.put("Black", "?");
        pgnTags.put("Date", PgnDate.format(new Date()));

        board.newGame(variant);
        resetPGNHistory();
        if (variant.pgnTag() != null) {
            pgnTags.put("Variant", variant.pgnTag());
        }

        if (variant == Variant.DUCK) {
            pgnTags.put("Setup", "1");
            pgnTags.put("FEN", board.toFEN());
        }

        dispatchNewGameStarted(variant);
        dispatchState();
    }

    public boolean initFEN(String sFEN, boolean resetHead) {
        return initFEN(sFEN, resetHead, null);
    }

    protected boolean initFEN(String sFEN, boolean resetHead, Variant variant) {
        try {
            sFEN = new BoardPosition(sFEN).fen();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        Node oldNode = currentNode;
        PGNEntry oldPending = pendingDuckMove;
        if (variant == null ? board.initFEN(sFEN) : board.initFEN(sFEN, variant)) {

            if (resetHead) {
                pgnTags.clear();
                pgnTags.put("Event", "?");
                pgnTags.put("Site", "?");
                pgnTags.put("Round", "?");
                pgnTags.put("White", Resources.getSystem().getString(android.R.string.unknownName));
                pgnTags.put("Black", Resources.getSystem().getString(android.R.string.unknownName));
            }
            pgnTags.put("Setup", "1");
            pgnTags.put("FEN", sFEN);
            if (variant() == Variant.CHESS_960) {
                pgnTags.put("Variant", Variant.CHESS_960.pgnTag());
            }

            resetPGNHistory(sFEN);

            dispatchState();
            dispatchGameLoaded();
            return true;
        }
        restoreBoard(oldNode, oldPending);
        return false;
    }

    public int getNumBoard() {
        return board.getNumBoard();
    }

    public int getNumCaptured(int turnAt, int piece) {
        return board.getNumCaptured(turnAt, piece);
    }

    /** Incremental compatibility hash for the existing ECO opening book. */
    public long getHashKey() {
        return board.getHashKey();
    }

    public int getDuckPos() {
        return board.getDuckPos();
    }

    public int getMyDuckPos() {
        return board.getMyDuckPos();
    }

    /** Selects the piece {@link #requestMove} and {@link #applyServerMove} promote a pawn to. */
    public void setPromo(int piece) {
        promotionPiece = piece;
        board.setPromo(piece);
    }

    /** Raw board edits leave PGN history, tags and listeners untouched. */
    public void reset() {
        board.reset();
    }

    public void putPiece(int pos, int piece, int color) {
        board.putPiece(pos, piece, color);
    }

    public void removePiece(int turn, int pos) {
        board.removePiece(turn, pos);
    }

    public void setTurn(int turn) {
        board.setTurn(turn);
    }

    public void setCastlingsEPAnd50(int wccl, int wccs, int bccl, int bccs, int ep, int r50) {
        board.setCastlingsEPAnd50(wccl, wccs, bccl, bccs, ep, r50);
    }

    public void commitBoard() {
        board.commitBoard();
    }

    public int isLegalPosition() {
        return board.isLegalPosition();
    }

    public int getWhiteCanCastleLong() {
        return board.getWhiteCanCastleLong();
    }

    public int getWhiteCanCastleShort() {
        return board.getWhiteCanCastleShort();
    }

    public int getBlackCanCastleLong() {
        return board.getBlackCanCastleLong();
    }

    public int getBlackCanCastleShort() {
        return board.getBlackCanCastleShort();
    }

    public int getEnpassantPosition() {
        return board.getEnpassantPosition();
    }

    public void setVariant(Variant variant) {
        board.setVariant(variant);
    }

    /** Places the duck directly, without recording a move or dispatching events. */
    public int placeDuck(int pos) {
        return board.placeDuck(pos);
    }

    /** Checks only the board position, ignoring the recorded game's final state. */
    public boolean isPositionEnded() {
        int state = getEngineState();
        return state != BoardConstants.PLAY && state != BoardConstants.CHECK;
    }

    /** Resets the board to standard chess without changing PGN data or dispatching events. */
    public void resetToStandardPositionWithoutHistory() {
        board.newGame();
    }

    /** Loads the board without changing PGN data or dispatching events. */
    public boolean loadFENWithoutHistory(String fen) {
        return board.initFEN(fen);
    }

    public int pieceAt(int turn, int pos) {
        return board.pieceAt(turn, pos);
    }

    public int getMyMove() {
        return board.getMyMove();
    }

    public String getMyMoveToString() {
        PGNEntry entry = pendingDuckMove != null ? pendingDuckMove : currentNode.getEntry();
        return entry == null ? "" : entry.sMove;
    }

    public int[] getAttackerPositionsTo(int pos, int byTurn) {
        return board.getAttackerPositionsTo(pos, byTurn);
    }

    public int isAmbiguousCastle(int from, int to) {
        return board.isAmbiguousCastle(from, to);
    }

    public int getMoveArraySize() {
        return board.getMoveArraySize();
    }

    public int getMoveArrayAt(int index) {
        return board.getMoveArrayAt(index);
    }

    public String getFEN() {
        return board.toFEN();
    }

    public int newGameRandomFischer(int seed) {

        int ret = board.initRandomFisher(seed);

        pgnTags.clear();
        pgnTags.put("Event", "?");
        pgnTags.put("Site", "?");
        pgnTags.put("Round", "?");
        pgnTags.put("White", Resources.getSystem().getString(android.R.string.unknownName));
        pgnTags.put("Black", Resources.getSystem().getString(android.R.string.unknownName));

        pgnTags.put("Variant", Variant.CHESS_960.pgnTag());
        pgnTags.put("Setup", "1");
        pgnTags.put("FEN", board.toFEN());

        resetPGNHistory();

        dispatchNewGameStarted(board.variant());
        dispatchState();
        return ret;
    }

    public boolean loadPGN(String s) {
        lastPgnError = null;
        if (s == null || s.length() > MAX_PGN_SIZE) {
            lastPgnError = "PGN is missing or exceeds the size limit";
            return false;
        }
        PgnDocument document;
        try {
            document = Pgn.parse(s);
        } catch (PgnSyntaxError ex) {
            lastPgnError = ex.getMessage();
            return false;
        }
        GameTree oldTree = gameTree;
        Variant oldVariant = gameVariant;
        Node oldNode = currentNode;
        PGNEntry oldPending = pendingDuckMove;
        String oldResult = importedResult;
        boolean oldChanged = treeChanged;
        HashMap<String, String> oldTags = new HashMap<>(pgnTags);
        loadingPgn = true;
        try {
            pgnTags.clear();
            pgnTags.putAll(document.tags);
            WatchAccess.capture(pgnTags);
            PgnReplay.StartingPosition start = PgnReplay.startingPosition(document);
            if (!board.initFEN(start.fen, start.variant)) {
                throw new IllegalArgumentException("Invalid FEN");
            }
            if (pgnTags.containsKey("FEN")) {
                pgnTags.put("FEN", start.fen);
            }
            if (start.variant == Variant.CHESS_960) {
                pgnTags.put("Variant", Variant.CHESS_960.pgnTag());
            }
            resetPGNHistory(pgnTags.getOrDefault("FEN", board.toFEN()));
            gameTree.setRootComment(document.rootComment);
            try (RustBoard.Replay replay = board.beginReplay()) {
                replayLine(document.mainLine);
                if (!navigateTo(gameTree.mainLineEnd())) {
                    throw new IllegalArgumentException("Cannot restore main line");
                }
            }
            importedResult = document.result;
            if (board.isEnded() == 0) {
                if ("1-0".equals(importedResult)) {
                    gameTree.setFinalState(currentNode, BoardConstants.BLACK_RESIGNED);
                } else if ("0-1".equals(importedResult)) {
                    gameTree.setFinalState(currentNode, BoardConstants.WHITE_RESIGNED);
                } else if ("1/2-1/2".equals(importedResult)) {
                    gameTree.setFinalState(currentNode, BoardConstants.DRAW_AGREEMENT);
                }
            }
        } catch (IllegalArgumentException ex) {
            lastPgnError = ex.getMessage();
            gameTree = oldTree;
            gameVariant = oldVariant;
            importedResult = oldResult;
            pgnTags.clear();
            pgnTags.putAll(oldTags);
            treeChanged = oldChanged;
            restoreBoard(oldNode, oldPending);
            return false;
        } finally {
            loadingPgn = false;
        }
        dispatchGameLoaded();
        dispatchState();
        return true;
    }

    /**
     * Loads a stored Game: its PGN, with the tags the user edits taken from the record's columns.
     * Nothing is changed when the PGN cannot be loaded.
     */
    public boolean loadGame(GameRecord record) {
        if (!loadPGN(record.pgn)) {
            return false;
        }
        for (Map.Entry<String, String> tag : record.tagOverrides().entrySet()) {
            setPGNTag(tag.getKey(), tag.getValue());
        }
        return true;
    }

    public boolean requestMove(String sMove) {
        if (isEnded() || !applyPGNMove(sMove)) {
            return false;
        }
        dispatchMove(board.getMyMove());
        return true;
    }

    /**
     * Apply a complete SAN move without dispatching, for import/replay batches. In Duck chess the
     * token must place the Duck unless the move ends the Game.
     */
    public synchronized boolean applyPGNMove(String sMove) {
        if (pendingDuckMove != null) {
            return false;
        }
        MoveResolver.SanMove resolved = MoveResolver.san(board.legalMoves(), sMove);
        if (resolved == null || board.move(resolved.move.packed) == 0) {
            return false;
        }
        String san = board.getMySan();
        if (resolved.duckSquare != -1
                ? board.requestDuckMove(resolved.duckSquare) == 0
                : board.variant() == Variant.DUCK && board.isEnded() == 0) {
            board.undo();
            return false;
        }
        addPGNEntry(board.getNumBoard(), san, "", board.getMyMove(), resolved.duckSquare);
        return true;
    }

    /**
     * Lets a resigned or forfeited Game continue from the end of the viewed line. A time forfeit is
     * also withdrawn while an earlier Position is being viewed.
     */
    public void resetForfeitTime() {
        int finalState = getFinalState();
        if (finalState == BoardConstants.WHITE_FORFEIT_TIME
                || finalState == BoardConstants.BLACK_FORFEIT_TIME
                || finalState == BoardConstants.WHITE_RESIGNED
                || finalState == BoardConstants.BLACK_RESIGNED) {
            gameTree.setFinalState(currentNode, -1);
            if (isOnMainLine()) {
                importedResult = null;
            }
            dispatchGameResumed();
            dispatchState();
        } else if (gameTree.withdrawTimeForfeit()) {
            dispatchGameResumed();
            dispatchState();
        }
    }

    protected void dispatchMove(final int move) {
        dispatchTreeChanged();
        //        Log.d(TAG, "dispatchMove " + move);

        for (GameListener listener : listeners) {
            listener.onMoveApplied(move);
        }
    }

    protected void dispatchDuckMove(final int duckMove) {
        dispatchTreeChanged();
        Log.d(TAG, "dispatchDuckMove " + duckMove);

        for (GameListener listener : listeners) {
            listener.onDuckMoveApplied(duckMove);
        }
    }

    protected void dispatchState() {
        dispatchTreeChanged();
        //        Log.d(TAG, "dispatchState");

        for (GameListener listener : listeners) {
            listener.OnState();
        }
    }

    protected void dispatchIllegalMove() {
        Log.d(TAG, "dispatchIllegalMove");

        for (GameListener listener : listeners) {
            listener.onIllegalMoveAttempted();
        }
    }

    private void dispatchTreeChanged() {
        reconcileMovePreview();
        if (!treeChanged || loadingPgn) {
            return;
        }
        treeChanged = false;
        for (GameListener listener : listeners) {
            listener.onGameTreeChanged();
        }
    }

    protected void dispatchHistoryPositionChanged(final int boardNumber) {
        dispatchTreeChanged();
        for (GameListener listener : listeners) {
            listener.onPositionChanged(currentNode);
        }
        for (GameListener listener : listeners) {
            listener.onHistoryPositionChanged(boardNumber);
        }
    }

    protected void dispatchNewGameStarted(final Variant variant) {
        for (GameListener listener : listeners) {
            listener.onNewGameStarted(variant);
        }
    }

    protected void dispatchGameLoaded() {
        for (GameListener listener : listeners) {
            listener.onGameLoaded();
        }
    }

    protected void dispatchGameResumed() {
        for (GameListener listener : listeners) {
            listener.onGameResumed();
        }
    }

    protected void dispatchPlayerResigned(final int color) {
        for (GameListener listener : listeners) {
            listener.onPlayerResigned(color);
        }
    }

    protected void dispatchDrawAgreed() {
        for (GameListener listener : listeners) {
            listener.onDrawAgreed();
        }
    }

    protected void dispatchPlayerForfeitedOnTime(final int color) {
        for (GameListener listener : listeners) {
            listener.onPlayerForfeitedOnTime(color);
        }
    }

    private boolean moveDuck(int duckMove) {
        if (pendingDuckMove == null || board.requestDuckMove(duckMove) == 0) {
            return false;
        }
        PGNEntry entry = pendingDuckMove;
        pendingDuckMove = null;
        entry.duckMove = duckMove;
        recordEntry(entry);
        return true;
    }

    /**
     * Plays a document line from the current position; each variation is an alternative to the move
     * it follows.
     */
    private void replayLine(List<PgnDocument.Move> line) {
        for (PgnDocument.Move move : line) {
            if (!applyPGNMove(move.san)) {
                throw new IllegalArgumentException(
                        "Illegal or unsupported move: "
                                + move.san
                                + " at character "
                                + move.offset);
            }
            Node played = currentNode;
            if (!move.leadingComment.isEmpty()) {
                gameTree.setLeadingComment(played, move.leadingComment);
            }
            if (!move.comment.isEmpty()) {
                gameTree.setAnnotation(played, move.comment);
            }
            for (int nag : move.nags) {
                gameTree.addNag(played, nag);
            }
            for (List<PgnDocument.Move> variation : move.variations) {
                if (!navigateTo(played.getParent())) {
                    throw new IllegalArgumentException(
                            "Cannot enter variation at character " + move.offset);
                }
                replayLine(variation);
            }
            if (!move.variations.isEmpty() && !navigateTo(played)) {
                throw new IllegalArgumentException(
                        "Cannot exit variation at character " + move.offset);
            }
        }
    }

    /** Compatibility entry point for subclasses that have just executed exactly one board move. */
    public void addPGNEntry(int ply, String san, String annotation, int move, int duckMove) {
        if (pendingDuckMove != null
                || ply != currentNode.getPly() + 1
                || ply != board.getNumBoard()) {
            throw new IllegalStateException("Move must follow the current tree position");
        }
        PGNEntry entry = new PGNEntry(san, annotation == null ? "" : annotation, move, duckMove);
        if (board.variant() == Variant.DUCK && duckMove == -1 && board.isEnded() == 0) {
            pendingDuckMove = entry;
        } else {
            recordEntry(entry);
        }
    }

    private void recordEntry(PGNEntry entry) {
        Node old = currentNode;
        int previousChildren = old.getChildren().size();
        if (overwriteContinuation && !loadingPgn) {
            currentNode =
                    gameTree.replaceContinuation(old, entry, board.getState(), board.getTurn());
            rememberRecordedPosition();
            importedResult = null;
            treeChanged = true;
            return;
        }
        currentNode = gameTree.append(old, entry, board.getState(), board.getTurn(), !loadingPgn);
        rememberRecordedPosition();
        if (old.getChildren().size() != previousChildren && gameTree.isMainLine(currentNode)) {
            if (!loadingPgn) {
                importedResult = null;
            }
        }
        treeChanged |= old.getChildren().size() != previousChildren;
    }

    public void setAnnotation(Node node, String annotation) {
        gameTree.setAnnotation(node, annotation);
        treeChanged = true;
        dispatchTreeChanged();
    }

    /** Compatibility annotation index is zero-based on the main line. */
    public void setAnnotation(int index, String annotation) {
        Node node = index < 0 ? null : gameTree.mainLineAt(index + 1);
        if (node != null) {
            setAnnotation(node, annotation);
        }
    }

    private String gameResult() {
        if (importedResult != null) {
            return importedResult;
        }
        Node end = gameTree.mainLineEnd();
        int state = end.getFinalState() == -1 ? end.getBoardState() : end.getFinalState();
        switch (state) {
            case BoardConstants.DRAW_50:
            case BoardConstants.DRAW_AGREEMENT:
            case BoardConstants.DRAW_MATERIAL:
            case BoardConstants.DRAW_REPEAT:
            case BoardConstants.STALEMATE:
                return "1/2-1/2";
            case BoardConstants.HILL_WIN:
            case BoardConstants.MATE:
                return end.getTurn() == BoardConstants.WHITE ? "0-1" : "1-0";
            case BoardConstants.DUCK_STALEMATE_WIN:
                return end.getTurn() == BoardConstants.WHITE ? "1-0" : "0-1";
            case BoardConstants.BLACK_RESIGNED:
            case BoardConstants.BLACK_FORFEIT_TIME:
                return "1-0";
            case BoardConstants.WHITE_RESIGNED:
            case BoardConstants.WHITE_FORFEIT_TIME:
                return "0-1";
            default:
                return "*";
        }
    }

    public String exportFullPGN() {
        pgnTags.put("Result", gameResult());
        pgnTags.put("PlyCount", Integer.toString(getPGNSize()));
        return Pgn.writeTags(pgnTags) + '\n' + exportMovesPGN() + ' ' + gameResult() + '\n';
    }

    /** All lines, without a termination marker (exportFullPGN adds that marker). */
    public String exportMovesPGN() {
        return gameTree.exportMoves();
    }

    /** Legacy practice fragment: main line only, renumbered from 1 as before. */
    public String exportMovesPGNFromPly(int ply) {
        StringBuilder out = new StringBuilder();
        List<Node> line = gameTree.mainLine();
        int start = Math.max(0, ply - 1);
        for (int i = start; i < line.size(); i++) {
            PGNEntry entry = line.get(i).getEntry();
            if ((i - start) % 2 == 0) {
                out.append((i - start) / 2 + 1).append(". ");
            }
            out.append(entry.sMove);
            if (entry.duckMove != -1) {
                out.append('@').append(Pos.toString(entry.duckMove));
            }
            out.append(' ');
            if (!entry.sAnnotation.isEmpty()) {
                out.append('{').append(entry.sAnnotation.replace('}', ']')).append("} ");
            }
        }
        return out.toString();
    }

    /** Detached copies: mutating the returned entries cannot corrupt recorded history. */
    public ArrayList<PGNEntry> getPGNEntries() {
        ArrayList<PGNEntry> entries = new ArrayList<>();
        for (Node node : gameTree.mainLine()) {
            entries.add(node.getEntry());
        }
        return entries;
    }

    public void setPGNTag(String sProp, String sValue) {
        pgnTags.put(sProp, sValue);
    }

    public void setDateLong(long lTime) {
        setPGNTag("Date", PgnDate.format(new Date(lTime)));
    }

    public String getPGNHeadProperty(String sProp) {
        return pgnTags.get(sProp);
    }

    /** Structured TimeControl metadata, independent of the running clocks. */
    public PgnTimeControl getTimeControl() {
        return PgnTimeControl.parse(pgnTags.get("TimeControl"));
    }

    public int getTurn() {
        return board.getTurn();
    }

    public String getWhite() {
        return getPGNHeadProperty("White");
    }

    public String getBlack() {
        return getPGNHeadProperty("Black");
    }

    public Date getDate() {
        String s = getPGNHeadProperty("Date");
        return PgnDate.parse(s);
    }

    public boolean hasAnyPieceOnPosition(int pos) {
        return pos == board.getDuckPos()
                || board.pieceAt(BoardConstants.WHITE, pos) != BoardConstants.FIELD
                || board.pieceAt(BoardConstants.BLACK, pos) != BoardConstants.FIELD;
    }
}
