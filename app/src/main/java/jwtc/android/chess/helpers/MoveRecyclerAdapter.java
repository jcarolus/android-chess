package jwtc.android.chess.helpers;

import android.content.Context;
import android.graphics.Paint;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import jwtc.android.chess.R;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.services.MoveSpeech;
import jwtc.chess.GameTree.Node;
import jwtc.chess.PGNEntry;
import jwtc.chess.Pos;
import jwtc.chess.board.BoardConstants;

public class MoveRecyclerAdapter extends RecyclerView.Adapter<MoveRecyclerAdapter.ViewHolder> {
    private final ArrayList<HashMap<String, String>> mapMoves =
            new ArrayList<HashMap<String, String>>();
    private final OnItemClickListener listener;
    private final GameApi gameApi;
    private final Context context;
    private List<Node> displayedLine = java.util.Collections.emptyList();
    private int selectedIndex = -1;

    public interface OnItemClickListener {
        void onMoveItemClick(int position);
    }

    public MoveRecyclerAdapter(Context context, GameApi gameApi, OnItemClickListener listener) {
        this.context = context;
        this.gameApi = gameApi;
        this.listener = listener;
    }

    /**
     * The move list never animates its rows. A move changes the selected row and scrolls the list
     * in the same layout pass, and a new move can arrive while the previous animation still runs.
     * RecyclerView then loses track of the rows it keeps for the animation and throws from a later
     * layout pass.
     */
    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onAttachedToRecyclerView(recyclerView);
        recyclerView.setItemAnimator(null);
    }

    public void update() {
        update(gameApi.getCurrentLineNodes());
    }

    public void update(List<Node> nodes) {
        int nextSelection = nodes.indexOf(gameApi.getCurrentNode());
        if (displayedLine.equals(nodes)) {
            if (selectedIndex != nextSelection) {
                updateSelection(selectedIndex, false);
                updateSelection(nextSelection, true);
                selectedIndex = nextSelection;
            }
            return;
        }
        ArrayList<HashMap<String, String>> newMapMoves = new ArrayList<HashMap<String, String>>();

        for (Node node : nodes) {
            PGNEntry entry = node.getEntry();
            String sMove = entry.sMove;
            String spoken =
                    MoveSpeech.describe(context.getResources(), entry.sMove, entry.move, false);
            if (entry.duckMove != -1) {
                String duckSquare = Pos.toString(entry.duckMove);
                sMove += "@" + duckSquare;
                spoken +=
                        ", "
                                + context.getString(
                                        R.string.square_with_duck_description,
                                        context.getString(R.string.piece_duck),
                                        duckSquare.toUpperCase(Locale.ROOT));
            }
            HashMap<String, String> item = new HashMap<String, String>();
            item.put(
                    "nr",
                    node.getParent().getTurn() == BoardConstants.WHITE
                            ? gameApi.getMoveNumber(node) + " "
                            : "");
            item.put("move", sMove);
            item.put("spoken", spoken);
            item.put("turn", gameApi.getCurrentNode() == node ? "yes" : "no");

            newMapMoves.add(item);
        }

        DiffUtil.DiffResult diffResult =
                DiffUtil.calculateDiff(
                        new DiffUtil.Callback() {
                            @Override
                            public int getOldListSize() {
                                return mapMoves.size();
                            }

                            @Override
                            public int getNewListSize() {
                                return newMapMoves.size();
                            }

                            @Override
                            public boolean areItemsTheSame(int oldPos, int newPos) {
                                HashMap<String, String> item = mapMoves.get(oldPos);
                                HashMap<String, String> newItem = newMapMoves.get(newPos);
                                return MoveRecyclerAdapter.this.equalsItem(item, newItem);
                            }

                            @Override
                            public boolean areContentsTheSame(int oldPos, int newPos) {
                                HashMap<String, String> item = mapMoves.get(oldPos);
                                HashMap<String, String> newItem = newMapMoves.get(newPos);
                                return MoveRecyclerAdapter.this.equalsItem(item, newItem);
                            }
                        });
        mapMoves.clear();
        mapMoves.addAll(newMapMoves);
        displayedLine = new ArrayList<>(nodes);
        selectedIndex = nextSelection;
        diffResult.dispatchUpdatesTo(this);
    }

    private void updateSelection(int index, boolean selected) {
        if (index >= 0) {
            mapMoves.get(index).put("turn", selected ? "yes" : "no");
            notifyItemChanged(index);
        }
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        TextView textViewNumMove;
        TextView textViewMove;
        private boolean isCurrentMove;

        public ViewHolder(View itemView, OnItemClickListener listener) {
            super(itemView);
            textViewNumMove = itemView.findViewById(R.id.TextViewNumMove);
            textViewMove = itemView.findViewById(R.id.TextViewMove);

            // Marked here rather than with setSelected(), which also sends an event on every move.
            ViewCompat.setAccessibilityDelegate(
                    itemView,
                    new AccessibilityDelegateCompat() {
                        @Override
                        public void onInitializeAccessibilityNodeInfo(
                                @NonNull View host, @NonNull AccessibilityNodeInfoCompat info) {
                            super.onInitializeAccessibilityNodeInfo(host, info);
                            info.setSelected(isCurrentMove);
                        }
                    });
            itemView.setOnClickListener(
                    v -> {
                        int pos = getBindingAdapterPosition();
                        if (pos != RecyclerView.NO_POSITION && listener != null) {
                            listener.onMoveItemClick(pos);
                        }
                    });
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view =
                LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.pgn_item_view, parent, false);
        return new ViewHolder(view, listener);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        HashMap<String, String> item = mapMoves.get(position);

        holder.isCurrentMove = "yes".equals(item.get("turn"));
        if (holder.isCurrentMove) {
            holder.textViewMove.setPaintFlags(
                    holder.textViewMove.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
            holder.textViewMove.setTextColor(ContextCompat.getColor(context, R.color.primaryColor));
        } else {
            holder.textViewMove.setTextColor(
                    ContextCompat.getColor(context, R.color.surfaceTextColor));
            holder.textViewMove.setPaintFlags(
                    holder.textViewMove.getPaintFlags() & (~Paint.UNDERLINE_TEXT_FLAG));
        }
        String moveNumber = item.get("nr");
        holder.textViewNumMove.setVisibility(moveNumber.isEmpty() ? View.GONE : View.VISIBLE);
        holder.textViewNumMove.setText(moveNumber);
        holder.textViewMove.setText(item.get("move"));
        holder.itemView.setContentDescription(moveNumber + item.get("spoken"));
    }

    @Override
    public int getItemCount() {
        return mapMoves.size();
    }

    protected boolean equalsItem(HashMap<String, String> item, HashMap<String, String> newItem) {
        if (!item.get("nr").equals(newItem.get("nr"))) {
            return false;
        }
        if (!item.get("turn").equals(newItem.get("turn"))) {
            return false;
        }
        if (!item.get("move").equals(newItem.get("move"))) {
            return false;
        }
        return true;
    }
}
