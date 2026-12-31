package jwtc.android.chess.links;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.lichess.watch.WatchAccess;
import jwtc.android.chess.services.GameApi;
import jwtc.chess.GameTree.Node;
import jwtc.chess.Pgn;

public final class LinkSharing {
    private LinkSharing() {}

    public static void share(Context context, String text) {
        send(context, text, "text/plain");
    }

    private static void send(Context context, String text, String type) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(type);
        intent.putExtra(Intent.EXTRA_TEXT, text);
        context.startActivity(Intent.createChooser(intent, null));
    }

    private static void sharePgn(Context context, String pgn) {
        if (!WatchAccess.fromTags(Pgn.readHeaderTags(pgn)).canPersist()) {
            return;
        }
        try {
            File directory = new File(context.getCacheDir(), "shared-games");
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new IOException("Cannot create sharing directory");
            }
            File file = File.createTempFile("game-", ".pgn", directory);
            try (FileOutputStream output = new FileOutputStream(file)) {
                output.write(pgn.getBytes(StandardCharsets.UTF_8));
            }
            Uri uri =
                    FileProvider.getUriForFile(
                            context, context.getPackageName() + ".sharedgames", file);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("application/x-chess-pgn");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.setClipData(ClipData.newRawUri("PGN", uri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(Intent.createChooser(intent, null));
        } catch (IOException e) {
            Toast.makeText(context, R.string.share_failed, Toast.LENGTH_LONG).show();
        }
    }

    private enum Choice {
        GAME,
        POSITION,
        PGN
    }

    public static void show(Context context, GameApi game) {
        ArrayList<Choice> choices = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        boolean fullGame = WatchAccess.fromTags(game.pgnTags).canPersist();
        if (fullGame) {
            choices.add(Choice.GAME);
            labels.add(context.getString(R.string.share_game_link));
        }
        choices.add(Choice.POSITION);
        labels.add(context.getString(R.string.share_position_link));
        if (fullGame) {
            choices.add(Choice.PGN);
            labels.add(context.getString(R.string.share_pgn));
        }
        new ChessAlertDialogBuilder(context)
                .setItems(
                        labels.toArray(new String[0]),
                        (dialog, which) -> {
                            Choice choice = choices.get(which);
                            if (choice == Choice.POSITION) {
                                share(context, AppLink.position(game.getFEN(), game.variant()));
                                return;
                            }
                            if (!WatchAccess.fromTags(game.pgnTags).canPersist()) {
                                return;
                            }
                            if (choice == Choice.PGN) {
                                sharePgn(context, game.exportFullPGN());
                                return;
                            }
                            shareGameLink(context, game);
                        })
                .show();
    }

    private static void shareGameLink(Context context, GameApi game) {
        try {
            ArrayList<Integer> reversed = new ArrayList<>();
            for (Node node = game.getCurrentNode();
                    node.getParent() != null;
                    node = node.getParent()) {
                reversed.add(game.getContinuations(node.getParent()).indexOf(node));
            }
            int[] path = new int[reversed.size()];
            for (int i = 0; i < path.length; i++) {
                path[i] = reversed.get(path.length - i - 1);
            }
            share(context, AppLink.game(game.exportFullPGN(), path));
        } catch (IllegalArgumentException e) {
            if (!WatchAccess.fromTags(game.pgnTags).canPersist()) {
                return;
            }
            new ChessAlertDialogBuilder(context)
                    .setMessage(R.string.app_link_too_large)
                    .setPositiveButton(
                            R.string.share_pgn, (d, w) -> sharePgn(context, game.exportFullPGN()))
                    .setNegativeButton(R.string.button_cancel, null)
                    .show();
        }
    }
}
