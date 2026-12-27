package jwtc.android.chess.lichess;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;

/** Tells the user why a Lichess screen has nothing to show and offers to try again. */
final class LichessRetryDialog {
    private AlertDialog dialog;

    void show(Activity activity, String message, Runnable retry, Runnable cancel) {
        dismiss();
        if (activity.isFinishing()) {
            return;
        }
        dialog =
                new ChessAlertDialogBuilder(activity)
                        .setMessage(message)
                        .setPositiveButton(R.string.button_retry, (ignored, which) -> retry.run())
                        .setNegativeButton(R.string.button_cancel, (ignored, which) -> cancel.run())
                        .setOnCancelListener(ignored -> cancel.run())
                        .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
    }

    void dismiss() {
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
    }
}
