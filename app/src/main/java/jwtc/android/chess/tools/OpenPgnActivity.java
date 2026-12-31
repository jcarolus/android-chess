package jwtc.android.chess.tools;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import androidx.appcompat.app.AlertDialog;
import java.util.Locale;
import jwtc.android.chess.R;
import jwtc.android.chess.activities.BaseActivity;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.play.PlayActivity;

/** A single entry point for opening PGN documents from other apps. */
public class OpenPgnActivity extends BaseActivity {
    private AlertDialog choiceDialog;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Uri uri = getIntent().getData();
        if (uri == null) {
            finish();
            return;
        }
        // Downloads uses a generic MIME type and opaque document IDs for both PGN and FEN.
        if ("application/octet-stream".equals(getIntent().getType())) {
            String name = fileName(uri).toLowerCase(Locale.ROOT);
            if (name.endsWith(".fen")) {
                open(PlayActivity.class, 0);
                return;
            }
            if (!name.endsWith(".pgn")) {
                doToast(getString(R.string.gameslist_load_failed));
                finish();
                return;
            }
        }
        CharSequence[] choices = {
            getString(R.string.open_pgn_play),
            getString(R.string.open_pgn_database),
            getString(R.string.open_pgn_practice),
            getString(R.string.open_pgn_puzzles)
        };
        int[] modes = {
            0,
            ImportService.IMPORT_GAMES,
            ImportService.IMPORT_PRACTICE,
            ImportService.IMPORT_PUZZLES
        };
        choiceDialog =
                new ChessAlertDialogBuilder(this)
                        .setTitle(R.string.open_pgn_title)
                        .setItems(
                                choices,
                                (dialog, which) ->
                                        open(
                                                which == 0
                                                        ? PlayActivity.class
                                                        : ImportActivity.class,
                                                modes[which]))
                        .setNegativeButton(R.string.button_cancel, (dialog, which) -> finish())
                        .setOnCancelListener(dialog -> finish())
                        .show();
    }

    private void open(Class<?> destination, int mode) {
        // Preserve the document's ClipData and read grant while forwarding it.
        Intent intent = new Intent(getIntent());
        intent.setClass(this, destination);
        intent.setFlags(intent.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.putExtra("mode", mode);
        startActivity(intent);
        finish();
    }

    private String fileName(Uri uri) {
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor =
                    getContentResolver()
                            .query(
                                    uri,
                                    new String[] {OpenableColumns.DISPLAY_NAME},
                                    null,
                                    null,
                                    null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                    return cursor.getString(0);
                }
            } catch (RuntimeException ignored) {
                // Fall back to the URI for providers without a display name.
            }
        }
        String name = uri.getLastPathSegment();
        return name == null ? "" : name;
    }

    @Override
    protected void onDestroy() {
        if (choiceDialog != null) {
            choiceDialog.dismiss();
        }
        super.onDestroy();
    }
}
