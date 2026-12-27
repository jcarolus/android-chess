package jwtc.android.chess.play;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.textfield.TextInputEditText;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.helpers.Utils;
import jwtc.android.chess.lichess.watch.WatchAccess;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.views.PGNDateView;
import jwtc.chess.GameRecord;
import jwtc.chess.Pgn;
import jwtc.chess.PgnDate;

public final class SaveGameDialog {

    private static final String PREF_LAST_SAVE_GAME_TOPIC = "lastSaveGameTopic";

    private final SharedPreferences prefs;
    private final AlertDialog dialog;
    private GameApi gameApi;
    private TextInputEditText editTextWhite, editTextBlack, editTextEvent, editTextTopic;
    private PGNDateView dateView;
    private SaveGameResult result;
    private OnResultListener onResultListener;

    public SaveGameDialog(
            @NonNull Context context, GameApi gameApi, long lGameID, OnResultListener onResult) {
        prefs = context.getSharedPreferences("ChessPlayer", Context.MODE_PRIVATE);
        this.gameApi = gameApi;
        result = new SaveGameResult();
        result.lGameID = lGameID;
        this.onResultListener = onResult;

        ChessAlertDialogBuilder builder = new ChessAlertDialogBuilder(context);
        View form = LayoutInflater.from(builder.getContext()).inflate(R.layout.savegame, null);
        dialog =
                builder.setTitle(R.string.title_save_game)
                        .setView(form)
                        .setPositiveButton(R.string.button_save, (dialog, which) -> save(false))
                        .setNeutralButton(R.string.button_save_copy, (dialog, which) -> save(true))
                        .setNegativeButton(R.string.button_cancel, null)
                        .create();
        dialog.setOnShowListener(
                ignored -> {
                    boolean allowed = WatchAccess.fromTags(gameApi.pgnTags).canPersist();
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(allowed);
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                            .setEnabled(allowed && lGameID != 0);
                });

        editTextEvent = form.findViewById(R.id.EditTextSaveEvent);
        editTextTopic = form.findViewById(R.id.EditTextSaveTopic);
        editTextWhite = form.findViewById(R.id.EditTextSaveWhite);
        editTextBlack = form.findViewById(R.id.EditTextSaveBlack);

        dateView = form.findViewById(R.id.DateView);

        editTextEvent.setText(gameApi.pgnTags.get("Event"));
        String topic = Pgn.optionalTagValue(gameApi.pgnTags.get("Topic"));
        editTextTopic.setText(
                topic == null ? prefs.getString(PREF_LAST_SAVE_GAME_TOPIC, null) : topic);
        editTextWhite.setText(gameApi.pgnTags.get("White"));
        editTextBlack.setText(gameApi.pgnTags.get("Black"));

        dateView.setDate(PgnDate.parse(gameApi.pgnTags.get("Date")));
    }

    public void show() {
        dialog.show();
    }

    protected void save(boolean bCopy) {
        if (!WatchAccess.fromTags(gameApi.pgnTags).canPersist()) {
            return;
        }
        gameApi.pgnTags.put("Event", Utils.getTrimmedOrDefault(editTextEvent.getText(), "Event?"));
        String topic = Pgn.optionalTagValue(editTextTopic.getText().toString());
        prefs.edit().putString(PREF_LAST_SAVE_GAME_TOPIC, topic).apply();
        if (topic == null) {
            gameApi.pgnTags.remove("Topic");
        } else {
            gameApi.pgnTags.put("Topic", topic);
        }
        gameApi.pgnTags.put("White", Utils.getTrimmedOrDefault(editTextWhite.getText(), "White?"));
        gameApi.pgnTags.put("Black", Utils.getTrimmedOrDefault(editTextBlack.getText(), "Black?"));
        gameApi.pgnTags.put("Date", PgnDate.format(dateView.getDate()));
        result.createCopy = bCopy;

        this.onResultListener.onResult(result);
    }

    public class SaveGameResult {
        public long lGameID;
        public boolean createCopy = false;

        public GameRecord getRecord() {
            return GameRecord.of(gameApi.exportFullPGN(), gameApi.pgnTags);
        }
    }

    public interface OnResultListener {
        public void onResult(SaveGameResult result);
    }
}
