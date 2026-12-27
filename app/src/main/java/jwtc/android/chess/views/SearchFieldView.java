package jwtc.android.chess.views;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.android.material.textfield.TextInputLayout;
import jwtc.android.chess.R;

/**
 * The search field for lists. The keyboard's Search key submits, so it needs no button, and an icon
 * clears it. The screen owns the submitted query, which can differ from the text being typed.
 */
public class SearchFieldView extends TextInputLayout {
    public interface OnSearchListener {
        /**
         * Receives the trimmed text on submit, or an empty string as soon as the field is empty.
         */
        void onSearch(@NonNull String query);
    }

    private final EditText input;
    private OnSearchListener listener;

    public SearchFieldView(Context context) {
        this(context, null);
    }

    public SearchFieldView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        // getContext() carries the outlined box theme, which the given context lacks.
        LayoutInflater.from(getContext()).inflate(R.layout.search_field, this, true);
        input = findViewById(R.id.SearchFieldInput);
        // Unlike END_ICON_CLEAR_TEXT, a custom icon also shows while the field has no focus.
        setEndIconMode(END_ICON_CUSTOM);
        setEndIconDrawable(R.drawable.search_clear);
        setEndIconContentDescription(R.string.msg_setup_clear);
        setEndIconOnClickListener(v -> clear());
        setEndIconVisible(false);
        input.setOnEditorActionListener(
                (view, action, event) -> {
                    boolean enterKey =
                            action == EditorInfo.IME_NULL
                                    && event != null
                                    && event.getAction() == KeyEvent.ACTION_DOWN;
                    if (action != EditorInfo.IME_ACTION_SEARCH && !enterKey) {
                        return false;
                    }
                    String query = input.getText().toString().trim();
                    if (!query.isEmpty()) {
                        hideKeyboard();
                        notifySearch(query);
                    }
                    return true;
                });
        input.addTextChangedListener(
                new TextWatcher() {
                    @Override
                    public void beforeTextChanged(
                            CharSequence s, int start, int count, int after) {}

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) {}

                    @Override
                    public void afterTextChanged(Editable text) {
                        setEndIconVisible(text.length() > 0);
                        if (text.length() == 0) {
                            notifySearch("");
                        }
                    }
                });
    }

    public void setOnSearchListener(@Nullable OnSearchListener listener) {
        this.listener = listener;
    }

    public void clear() {
        input.setText("");
    }

    public void hideKeyboard() {
        input.clearFocus();
        getContext()
                .getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(getWindowToken(), 0);
    }

    private void notifySearch(String query) {
        if (listener != null) {
            listener.onSearch(query);
        }
    }
}
