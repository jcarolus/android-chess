package jwtc.chess;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import jwtc.chess.board.BoardConstants;
import jwtc.chess.board.BoardPosition;

/**
 * Recorded moves, independent of the board currently being viewed. Child zero is the main
 * continuation.
 */
public final class GameTree {
    public static final class Node {
        private final Node parent;
        private final PGNEntry entry;
        private final int ply;
        private final int boardState;
        private final int turn;
        private int finalState = -1;
        private final ArrayList<Node> children = new ArrayList<>();
        private final ArrayList<Integer> nags = new ArrayList<>();
        private String leadingComment = "";

        private Node(Node parent, PGNEntry entry, int boardState, int turn) {
            this.parent = parent;
            this.entry = copy(entry);
            this.ply = parent == null ? 0 : parent.ply + 1;
            this.boardState = boardState;
            this.turn = turn;
        }

        public Node getParent() {
            return parent;
        }

        public int getPly() {
            return ply;
        }

        public int getBoardState() {
            return boardState;
        }

        public int getTurn() {
            return turn;
        }

        public int getFinalState() {
            return finalState;
        }

        public PGNEntry getEntry() {
            return copy(entry);
        }

        /** Recorded remaining time after this move; the root has no move clock. */
        public Long getClockMillis() {
            return entry == null ? null : entry.getClockMillis();
        }

        public List<Node> getChildren() {
            return Collections.unmodifiableList(children);
        }

        public List<Integer> getNags() {
            return Collections.unmodifiableList(nags);
        }

        public String getLeadingComment() {
            return leadingComment;
        }

        public Node getNext() {
            return children.isEmpty() ? null : children.get(0);
        }
    }

    private final Node root;
    private final String initialFen;
    private final int startingPly;
    private final int[][] castlingFiles;
    private String rootComment = "";

    public GameTree(String initialFen, int boardState, int turn) {
        this(initialFen, boardState, turn, new BoardPosition(initialFen).chess960());
    }

    public GameTree(String initialFen, int boardState, int turn, boolean chess960) {
        this.initialFen = initialFen;
        BoardPosition position = chess960 ? new BoardPosition(initialFen) : null;
        castlingFiles =
                position == null
                        ? null
                        : new int[][] {position.chess960Files(false), position.chess960Files(true)};
        String[] fields = initialFen.split("\\s+");
        int fullmove = fields.length > 5 ? Integer.parseInt(fields[5]) : 1;
        startingPly = 2 * (Math.max(1, fullmove) - 1) + ("b".equals(fields[1]) ? 1 : 0);
        root = new Node(null, null, boardState, turn);
    }

    public Node getRoot() {
        return root;
    }

    public String getInitialFen() {
        return initialFen;
    }

    public String getRootComment() {
        return rootComment;
    }

    public void setRootComment(String text) {
        rootComment = text == null ? "" : text;
    }

    /** Node identity is stable until deletion or reset; detached and foreign nodes are rejected. */
    public boolean contains(Node node) {
        if (node == null) {
            return false;
        }
        while (node.parent != null) {
            if (!node.parent.children.contains(node)) {
                return false;
            }
            node = node.parent;
        }
        return node == root;
    }

    public Node append(Node parent, PGNEntry entry, int boardState, int turn, boolean reuse) {
        requireMember(parent);
        if (reuse) {
            for (Node child : parent.children) {
                if (child.entry.move == entry.move && child.entry.duckMove == entry.duckMove) {
                    return child;
                }
            }
        }
        Node child = new Node(parent, entry, boardState, turn);
        parent.finalState = -1;
        parent.children.add(child);
        return child;
    }

    /** Replace all future moves at this position with a new preferred continuation. */
    public Node replaceContinuation(Node parent, PGNEntry entry, int boardState, int turn) {
        requireMember(parent);
        parent.children.clear();
        return append(parent, entry, boardState, turn, false);
    }

    /** Resignation, time forfeit or agreed draw belongs to one line's endpoint. */
    public boolean setFinalState(Node node, int state) {
        requireMember(node);
        if (node.getNext() != null) {
            return false;
        }
        node.finalState = state;
        return true;
    }

    /**
     * Records that the player ran out of time. The forfeit goes to the end of the main line, which
     * holds the result of the Game, whichever Position is being viewed. Returns false, changing
     * nothing, when the Game already has a result.
     */
    public boolean forfeitOnTime(int player) {
        Node end = mainLineEnd();
        boolean ongoing =
                end.finalState == -1
                        && (end.boardState == BoardConstants.PLAY
                                || end.boardState == BoardConstants.CHECK);
        return ongoing
                && setFinalState(
                        end,
                        player == BoardConstants.WHITE
                                ? BoardConstants.WHITE_FORFEIT_TIME
                                : BoardConstants.BLACK_FORFEIT_TIME);
    }

    /** Lets a Game that was lost on time continue. Any other result stays. */
    public boolean withdrawTimeForfeit() {
        Node end = mainLineEnd();
        boolean forfeited =
                end.finalState == BoardConstants.WHITE_FORFEIT_TIME
                        || end.finalState == BoardConstants.BLACK_FORFEIT_TIME;
        return forfeited && setFinalState(end, -1);
    }

    public void setAnnotation(Node node, String text) {
        requireMember(node);
        if (node == root) {
            setRootComment(text);
        } else {
            node.entry.sAnnotation = text == null ? "" : text;
        }
    }

    public void setLeadingComment(Node node, String text) {
        requireMember(node);
        node.leadingComment = text == null ? "" : text;
    }

    public void addNag(Node node, int nag) {
        requireMember(node);
        if (node == root || nag < 0 || nag > 255) {
            throw new IllegalArgumentException("Invalid NAG");
        }
        node.nags.add(nag);
    }

    public boolean isMainLine(Node node) {
        if (!contains(node)) {
            return false;
        }
        while (node.parent != null) {
            if (node.parent.getNext() != node) {
                return false;
            }
            node = node.parent;
        }
        return true;
    }

    /** First move of the innermost variation containing the node, or null on the main line. */
    public Node variationRoot(Node node) {
        requireMember(node);
        for (; node.parent != null; node = node.parent) {
            if (node.parent.getNext() != node) {
                return node;
            }
        }
        return null;
    }

    public Node mainLineEnd() {
        Node node = root;
        while (node.getNext() != null) {
            node = node.getNext();
        }
        return node;
    }

    public Node mainLineAt(int ply) {
        if (ply < 0) {
            return null;
        }
        Node node = root;
        while (node != null && node.ply < ply) {
            node = node.getNext();
        }
        return node;
    }

    public List<Node> mainLine() {
        ArrayList<Node> nodes = new ArrayList<>();
        for (Node node = root.getNext(); node != null; node = node.getNext()) {
            nodes.add(node);
        }
        return Collections.unmodifiableList(nodes);
    }

    public List<Node> pathTo(Node node) {
        requireMember(node);
        ArrayList<Node> path = new ArrayList<>();
        for (; node.parent != null; node = node.parent) {
            path.add(node);
        }
        Collections.reverse(path);
        return path;
    }

    /**
     * UCI input and cache identity include only the selected path, preserving repetition history.
     */
    public String positionCommand(Node node) {
        List<Node> path = pathTo(node);
        StringBuilder command = new StringBuilder("position fen ").append(initialFen);
        if (!path.isEmpty()) {
            command.append(" moves");
        }
        for (Node step : path) {
            int move = step.entry.move;
            int from = Move.getFrom(move), to = Move.getTo(move);
            if (castlingFiles != null && (Move.isOO(move) || Move.isOOO(move))) {
                int[] files = castlingFiles[from / 8 == 7 ? 1 : 0];
                to = from / 8 * 8 + files[Move.isOO(move) ? 2 : 1];
            }
            command.append(' ').append(Pos.toString(from)).append(Pos.toString(to));
            if (Move.isPromotionMove(move)) {
                command.append("pnbrqk".charAt(Move.getPromotionPiece(move)));
            }
            if (step.entry.duckMove != -1) {
                command.append('@').append(Pos.toString(step.entry.duckMove));
            }
        }
        return command.toString();
    }

    public boolean deleteVariation(Node node) {
        if (!contains(node) || node == root || node.parent.getNext() == node) {
            return false;
        }
        return node.parent.children.remove(node);
    }

    /**
     * Removes the node and every move after it, including nested variations. When the node was the
     * main continuation, the next variation from its parent becomes the main continuation.
     */
    public boolean removeContinuation(Node node) {
        if (!contains(node) || node == root) {
            return false;
        }
        return node.parent.children.remove(node);
    }

    /**
     * Number of moves in the node's subtree, the node itself and all nested variations included.
     */
    public int countMoves(Node node) {
        requireMember(node);
        int count = 0;
        Deque<Node> pending = new ArrayDeque<>();
        pending.push(node);
        while (!pending.isEmpty()) {
            Node next = pending.pop();
            if (next.entry != null) {
                count++;
            }
            for (Node child : next.children) {
                pending.push(child);
            }
        }
        return count;
    }

    /** Whether the subtree below the node holds moves other than its main continuations. */
    public boolean hasVariationsFrom(Node node) {
        requireMember(node);
        for (Node next = node; next != null; next = next.getNext()) {
            if (next.children.size() > 1) {
                return true;
            }
        }
        return false;
    }

    public boolean promoteVariation(Node node) {
        if (!contains(node) || node == root || node.parent.getNext() == node) {
            return false;
        }
        node.parent.children.remove(node);
        node.parent.children.add(0, node);
        return true;
    }

    public String moveNumber(Node node) {
        requireMember(node);
        return formatMoveNumber(node, true);
    }

    private String formatMoveNumber(Node node, boolean includeBlack) {
        int absolutePly = startingPly + node.ply - 1;
        boolean whiteMove = absolutePly % 2 == 0;
        if (!whiteMove && !includeBlack) {
            return "";
        }
        return (absolutePly / 2 + 1) + (whiteMove ? "." : "...");
    }

    /** Iterative traversal also handles very long lines without consuming the Java call stack. */
    public String exportMoves() {
        return exportMoves(root, rootComment, false);
    }

    /** Exports only continuations of this Position, with its comment as the new introduction. */
    public String exportMovesFrom(Node position) {
        requireMember(position);
        return exportMoves(
                position, position == root ? rootComment : position.entry.sAnnotation, true);
    }

    private String exportMoves(Node position, String comment, boolean includeFirstMoveNumber) {
        StringBuilder out = new StringBuilder();
        boolean followsComment = appendComment(out, comment) || includeFirstMoveNumber;
        Deque<Object> work = new ArrayDeque<>();
        pushContinuations(work, position);
        while (!work.isEmpty()) {
            Object item = work.pop();
            if (item instanceof String) {
                out.append(item);
                followsComment = false;
            } else if (item instanceof Node) {
                Node node = (Node) item;
                boolean hasLeadingComment = appendComment(out, node.leadingComment);
                String number = formatMoveNumber(node, hasLeadingComment || followsComment);
                if (!number.isEmpty()) {
                    out.append(number).append(' ');
                }
                out.append(node.entry.sMove);
                if (node.entry.duckMove != -1) {
                    out.append('@').append(Pos.toString(node.entry.duckMove));
                }
                out.append(' ');
                for (int nag : node.nags) {
                    out.append('$').append(nag).append(' ');
                }
                followsComment = appendComment(out, node.entry.sAnnotation);
            } else {
                pushContinuations(work, ((Continuation) item).node);
            }
        }
        return out.toString().trim();
    }

    private static final class Continuation {
        final Node node;

        Continuation(Node node) {
            this.node = node;
        }
    }

    private static void pushContinuations(Deque<Object> work, Node parent) {
        if (parent.children.isEmpty()) {
            return;
        }
        Node first = parent.getNext();
        work.push(new Continuation(first));
        for (int i = parent.children.size() - 1; i > 0; i--) {
            Node alternative = parent.children.get(i);
            work.push(") ");
            work.push(new Continuation(alternative));
            work.push(alternative);
            work.push("( ");
        }
        work.push(first);
    }

    private static boolean appendComment(StringBuilder out, String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        out.append('{').append(text.replace('{', '[').replace('}', ']')).append("} ");
        return true;
    }

    private void requireMember(Node node) {
        if (!contains(node)) {
            throw new IllegalArgumentException("Node is not in this game");
        }
    }

    private static PGNEntry copy(PGNEntry entry) {
        if (entry == null) {
            return null;
        }
        PGNEntry result =
                new PGNEntry(
                        entry.sMove,
                        entry.sAnnotation == null ? "" : entry.sAnnotation,
                        entry.move,
                        entry.duckMove);
        result.finalState = entry.finalState;
        return result;
    }
}
