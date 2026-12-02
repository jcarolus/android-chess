package jwtc.android.chess.play;

import android.content.Context;
import android.os.Bundle;
import androidx.annotation.ArrayRes;
import androidx.annotation.NonNull;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.MaterialResultDialog;
import jwtc.android.chess.helpers.ResultDialogListener;

public class MenuDialog extends MaterialResultDialog<Bundle> {
    public MenuDialog(
            @NonNull Context context,
            ResultDialogListener<Bundle> listener,
            int requestCode,
            @ArrayRes int menuItems) {
        this(context, listener, requestCode, context.getResources().getStringArray(menuItems));
    }

    public MenuDialog(
            @NonNull Context context,
            ResultDialogListener<Bundle> listener,
            int requestCode,
            String[] menuItems) {
        super(context, listener, requestCode);

        setTitle(R.string.title_menu);
        builder.setItems(
                menuItems,
                (dialog, position) -> {
                    Bundle data = new Bundle();
                    data.putCharSequence("item", menuItems[position]);
                    setResult(data);
                });
    }
}
