package jwtc.android.chess.helpers;

import android.content.Context;
import android.content.DialogInterface;
import android.view.LayoutInflater;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

/** A Material dialog with custom content and a result callback. */
public class MaterialResultDialog<T> {
    protected final ChessAlertDialogBuilder builder;
    private final ResultDialogListener<T> listener;
    private final int requestCode;
    private View content;
    private AlertDialog dialog;
    private View.OnClickListener positiveAction;
    private View.OnClickListener negativeAction;
    private boolean positiveEnabled = true;
    private DialogInterface.OnDismissListener dismissListener;

    public MaterialResultDialog(
            @NonNull Context context, ResultDialogListener<T> listener, int requestCode) {
        builder = new ChessAlertDialogBuilder(context);
        this.listener = listener;
        this.requestCode = requestCode;
    }

    protected void setContentView(int layout) {
        content = LayoutInflater.from(getContext()).inflate(layout, null);
        builder.setView(content);
    }

    public <V extends View> V findViewById(int id) {
        return content.findViewById(id);
    }

    protected Context getContext() {
        return builder.getContext();
    }

    protected void setTitle(int title) {
        builder.setTitle(title);
    }

    protected void setTitle(String title) {
        builder.setTitle(title);
    }

    protected void setPositiveButton(int text, View.OnClickListener action) {
        builder.setPositiveButton(text, null);
        positiveAction = action;
    }

    protected void setNegativeButton(int text, View.OnClickListener action) {
        builder.setNegativeButton(text, null);
        negativeAction = action;
    }

    protected void setPositiveButtonEnabled(boolean enabled) {
        positiveEnabled = enabled;
        if (dialog != null && dialog.isShowing()) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(enabled);
        }
    }

    public void setOnDismissListener(DialogInterface.OnDismissListener listener) {
        dismissListener = listener;
    }

    public void show() {
        if (dialog == null) {
            dialog = builder.create();
            dialog.setOnDismissListener(
                    dismissed -> {
                        onDismiss();
                        if (dismissListener != null) {
                            dismissListener.onDismiss(dismissed);
                        }
                    });
        }
        dialog.show();
        // Custom actions dismiss explicitly so validation can keep the form open.
        if (positiveAction != null) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(positiveAction);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(positiveEnabled);
        }
        if (negativeAction != null) {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(negativeAction);
        }
    }

    public void dismiss() {
        if (dialog != null) {
            dialog.dismiss();
        }
    }

    protected void onDismiss() {}

    protected void setResult(T data) {
        listener.OnDialogResult(requestCode, data);
    }
}
