package jwtc.android.chess.play;

import android.content.Context;
import android.os.Bundle;
import androidx.annotation.NonNull;
import java.util.ArrayList;
import jwtc.android.chess.helpers.MaterialResultDialog;
import jwtc.android.chess.helpers.ResultDialogListener;
import org.json.JSONArray;
import org.json.JSONObject;

public class EcoDialog extends MaterialResultDialog<Bundle> {
    private static final String TAG = "EcoDialog";

    public EcoDialog(
            @NonNull Context context,
            ResultDialogListener<Bundle> listener,
            int requestCode,
            String title,
            JSONArray jArray) {
        super(context, listener, requestCode);

        setTitle(title);
        ArrayList<String> itemList = new ArrayList<>();
        for (int i = 0; i < jArray.length(); i++) {
            try {
                JSONObject obj = jArray.getJSONObject(i);
                String name = obj.getString("name");
                String move = obj.getString("move");
                itemList.add(move + ": " + name);
            } catch (Exception ignored) {
            }
        }

        builder.setItems(
                itemList.toArray(new String[0]),
                (dialog, position) -> {
                    Bundle data = new Bundle();
                    try {
                        JSONObject jObj = jArray.getJSONObject(position);
                        data.putCharSequence("item", jObj.getString("move"));
                    } catch (Exception ignored) {
                    }
                    setResult(data);
                });
    }
}
