package jwtc.android.chess.lichess;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import com.google.gson.JsonObject;

/** Retains the draft and the single creation request across rotation and backgrounding. */
public final class SwissCreationModel extends ViewModel {
    enum State {
        IDLE,
        CREATING,
        CREATED,
        FAILED
    }

    final SwissCreationDraft draft = new SwissCreationDraft(System.currentTimeMillis());
    final MutableLiveData<State> state = new MutableLiveData<>(State.IDLE);
    String createdJson;
    String error;
    boolean uncertain;

    boolean isCreating() {
        return state.getValue() == State.CREATING;
    }

    void create(LichessApi api, String teamId) {
        long now = System.currentTimeMillis();
        if (isCreating() || state.getValue() == State.CREATED || !draft.isValid(now)) {
            return;
        }
        state.setValue(State.CREATING);
        api.createSwiss(
                teamId,
                draft.fields(now),
                new OAuth2AuthCodePKCE.Callback<JsonObject, JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        createdJson = result.toString();
                        state.setValue(State.CREATED);
                    }

                    @Override
                    public void onError(JsonObject response) {
                        uncertain =
                                response.has("uncertain")
                                        && response.get("uncertain").getAsBoolean();
                        error = uncertain ? "" : LichessJsonError.message(response);
                        state.setValue(State.FAILED);
                    }
                });
    }

    void dismissError() {
        if (state.getValue() == State.FAILED) {
            state.setValue(State.IDLE);
        }
    }
}
