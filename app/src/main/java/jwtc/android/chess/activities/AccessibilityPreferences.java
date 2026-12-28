package jwtc.android.chess.activities;

import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeech.EngineInfo;
import android.speech.tts.Voice;
import android.view.View;
import android.widget.AdapterView;
import android.widget.CheckBox;
import com.google.android.material.slider.Slider;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.play.MoveEntry;
import jwtc.android.chess.services.GameApi;
import jwtc.android.chess.views.FixedDropdownView;

public class AccessibilityPreferences extends ChessBoardActivity {
    private static final String TAG = "AccessibilityPreferences";
    private CheckBox checkBoxShowPiecesDescriptions,
            checkBoxShowAccessibilityDrag,
            checkBoxFieldColorDescriptions,
            checkBoxLastMoveWhenOverEmptySquare,
            checkBoxUseLongMoveDescriptions,
            checkBoxAddTurnInMoveDescription,
            checkBoxIncludeAttackersAndDefenders,
            checkBoxProtectLastMoveSpeech;
    private Slider sliderSpeechRate,
            sliderSpeechPitch,
            sliderAccessibilityDelay,
            sliderAccessibilityLastMoveDelay;
    private FixedDropdownView dropDownSpeechVoice, dropDownSpeechEngine;
    private final ArrayList<String> speechVoiceNames = new ArrayList<>();
    private final ArrayList<String> speechEnginePackages = new ArrayList<>();

    private CheckBox checkBoxMoveEntry, checkBoxConfirmMoveEntry;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.accessibility_prefs);

        ActivityHelper.fixPaddings(this, findViewById(R.id.LayoutMain));

        checkBoxShowPiecesDescriptions = findViewById(R.id.CheckBoxShowPiecesDescriptions);
        checkBoxMoveEntry = findViewById(R.id.CheckBoxMoveEntry);
        checkBoxConfirmMoveEntry = findViewById(R.id.CheckBoxConfirmMoveEntry);
        checkBoxMoveEntry.setOnCheckedChangeListener(
                (button, checked) -> checkBoxConfirmMoveEntry.setEnabled(checked));
        checkBoxShowAccessibilityDrag = findViewById(R.id.CheckBoxShowAccessibilityDrag);
        checkBoxFieldColorDescriptions = findViewById(R.id.CheckBoxFieldColorDescriptions);
        checkBoxLastMoveWhenOverEmptySquare =
                findViewById(R.id.CheckBoxLastMoveWhenOverEmptySquare);
        checkBoxUseLongMoveDescriptions = findViewById(R.id.CheckBoxUseLongMoveDescriptions);
        checkBoxAddTurnInMoveDescription = findViewById(R.id.CheckBoxAddTurnInMoveDescription);
        checkBoxIncludeAttackersAndDefenders =
                findViewById(R.id.CheckBoxIncludeAttackersAndDefendersDescriptions);
        checkBoxProtectLastMoveSpeech = findViewById(R.id.CheckBoxProtectLastMoveSpeech);
        sliderSpeechRate = findViewById(R.id.SliderSpeechRate);
        sliderSpeechPitch = findViewById(R.id.SliderSpeechPitch);
        sliderAccessibilityDelay = findViewById(R.id.SliderAccessibilityDragDelay);
        sliderAccessibilityLastMoveDelay = findViewById(R.id.SliderAccessibilityDragLastMoveDelay);
        dropDownSpeechVoice = findViewById(R.id.DropDownSpeechVoice);
        dropDownSpeechEngine = findViewById(R.id.DropDownSpeechEngine);

        sliderSpeechRate.addOnChangeListener(
                (s, value, fromUser) -> {
                    textToSpeech.setSpeechRate(value);
                    textToSpeech.doSpeak(getPreviewMove());
                });

        sliderSpeechPitch.addOnChangeListener(
                (s, value, fromUser) -> {
                    textToSpeech.setSpeechPitch(value);
                    textToSpeech.doSpeak(getPreviewMove());
                });

        sliderAccessibilityDelay.addOnChangeListener(
                (s, value, fromUser) -> {
                    accessibilityDragDwellMs = (int) value;
                });
        sliderAccessibilityLastMoveDelay.addOnChangeListener(
                (s, value, fromUser) -> {
                    accessibilityDragLastMoveDelayMs = (int) value;
                });

        dropDownSpeechVoice.setOnItemClickListener(
                (AdapterView<?> parent, android.view.View view, int position, long id) -> {
                    if (position >= 0
                            && position < speechVoiceNames.size()
                            && textToSpeech != null) {
                        String voiceName = speechVoiceNames.get(position);
                        boolean voiceApplied =
                                voiceName == null
                                        ? textToSpeech.useSystemDefaultVoice()
                                        : textToSpeech.setVoiceByName(voiceName);
                        if (voiceApplied && textToSpeech.isVoiceLanguageDifferentFromApp()) {
                            showVoiceLanguageDialog();
                        } else {
                            textToSpeech.doSpeak(getPreviewMove());
                        }
                    }
                });

        dropDownSpeechEngine.setOnItemClickListener(
                (AdapterView<?> parent, android.view.View view, int position, long id) -> {
                    if (position < 0 || position >= speechEnginePackages.size()) {
                        return;
                    }

                    String selectedEnginePackage = speechEnginePackages.get(position);
                    String currentEnginePackage = getPrefs().getString("speechEngine", null);
                    if (Objects.equals(selectedEnginePackage, currentEnginePackage)) {
                        return;
                    }

                    SharedPreferences.Editor editor = getPrefs().edit();
                    if (selectedEnginePackage == null) {
                        editor.remove("speechEngine");
                    } else {
                        editor.putString("speechEngine", selectedEnginePackage);
                    }
                    editor.remove("speechVoice");
                    editor.apply();

                    textToSpeech.shutdown();
                    textToSpeech.setEnabled(true, getPrefs());
                });

        gameApi = new GameApi();

        afterCreate();
        View boardAreaLayout = findViewById(R.id.board_area);
        if (boardAreaLayout == null) {
            boardAreaLayout = findViewById(R.id.includeboard);
        }
        initBoardLayoutSizing(
                findViewById(R.id.LayoutMain),
                boardAreaLayout,
                findViewById(R.id.play_controls),
                null,
                null);
    }

    @Override
    protected void onResume() {
        super.onResume();

        SharedPreferences prefs = getPrefs();
        textToSpeech.setEnabled(true, prefs);

        gameApi.newGame();

        checkBoxShowPiecesDescriptions.setChecked(
                prefs.getBoolean("show_pieces_descriptions", true));

        accessibilityDragDwellMs = prefs.getInt("accessibilityDragDelay", 300);
        accessibilityDragLastMoveDelayMs = prefs.getInt("accessibilityDragLastMoveDelay", 1000);
        sliderSpeechRate.setValue(prefs.getFloat("speechRate", 1.0f));
        sliderSpeechPitch.setValue(prefs.getFloat("speechPitch", 1.0f));
        sliderAccessibilityDelay.setValue(accessibilityDragDwellMs);
        sliderAccessibilityLastMoveDelay.setValue(accessibilityDragLastMoveDelayMs);

        checkBoxMoveEntry.setChecked(prefs.getBoolean(MoveEntry.PREF_MOVE_ENTRY, false));
        checkBoxConfirmMoveEntry.setEnabled(checkBoxMoveEntry.isChecked());
        checkBoxConfirmMoveEntry.setChecked(
                prefs.getBoolean(MoveEntry.PREF_CONFIRM_MOVE_ENTRY, false));
        checkBoxShowAccessibilityDrag.setChecked(
                prefs.getBoolean("show_accessibility_drag_toggle", false));
        checkBoxFieldColorDescriptions.setChecked(
                prefs.getBoolean("field_color_descriptions", false));
        checkBoxLastMoveWhenOverEmptySquare.setChecked(
                prefs.getBoolean("announce_last_move_when_over_empty_square", false));
        checkBoxUseLongMoveDescriptions.setChecked(
                prefs.getBoolean("use_long_move_description", false));
        checkBoxAddTurnInMoveDescription.setChecked(
                prefs.getBoolean("add_turn_in_move_description", true));
        checkBoxIncludeAttackersAndDefenders.setChecked(
                prefs.getBoolean("include_attackers_defenders_in_field_description", false));
        checkBoxProtectLastMoveSpeech.setChecked(
                prefs.getBoolean("pref_protect_last_move_speech", false));
        useAccessibilityDrag = true;
        applySquareDragListeners();

        rebuildBoard();
    }

    @Override
    protected void onPause() {
        super.onPause();

        SharedPreferences.Editor editor = this.getPrefs().edit();

        editor.putBoolean(MoveEntry.PREF_MOVE_ENTRY, checkBoxMoveEntry.isChecked());
        editor.putBoolean(MoveEntry.PREF_CONFIRM_MOVE_ENTRY, checkBoxConfirmMoveEntry.isChecked());
        editor.putBoolean("show_pieces_descriptions", checkBoxShowPiecesDescriptions.isChecked());
        editor.putFloat("speechRate", sliderSpeechRate.getValue());
        editor.putFloat("speechPitch", sliderSpeechPitch.getValue());
        editor.putBoolean(
                "show_accessibility_drag_toggle", checkBoxShowAccessibilityDrag.isChecked());
        if (!checkBoxShowAccessibilityDrag.isChecked()) {
            editor.putBoolean("useAccessibilityDrag", false);
        }
        editor.putBoolean("field_color_descriptions", checkBoxFieldColorDescriptions.isChecked());
        editor.putBoolean(
                "announce_last_move_when_over_empty_square",
                checkBoxLastMoveWhenOverEmptySquare.isChecked());
        editor.putBoolean("use_long_move_description", checkBoxUseLongMoveDescriptions.isChecked());
        editor.putBoolean(
                "add_turn_in_move_description", checkBoxAddTurnInMoveDescription.isChecked());
        editor.putBoolean(
                "include_attackers_defenders_in_field_description",
                checkBoxIncludeAttackersAndDefenders.isChecked());
        editor.putBoolean(
                "pref_protect_last_move_speech", checkBoxProtectLastMoveSpeech.isChecked());

        editor.putInt("accessibilityDragDelay", (int) sliderAccessibilityDelay.getValue());
        editor.putInt(
                "accessibilityDragLastMoveDelay",
                (int) sliderAccessibilityLastMoveDelay.getValue());
        int selectedVoicePosition = dropDownSpeechVoice.getSelectedItemPosition();
        if (selectedVoicePosition >= 0 && selectedVoicePosition < speechVoiceNames.size()) {
            String selectedVoice = speechVoiceNames.get(selectedVoicePosition);
            if (selectedVoice == null) {
                editor.remove("speechVoice");
            } else {
                editor.putString("speechVoice", selectedVoice);
            }
        }

        editor.commit();
    }

    @Override
    protected void onTextToSpeechInitStateChanged(int initStatus, int languageStatus) {
        super.onTextToSpeechInitStateChanged(initStatus, languageStatus);
        if (initStatus == TextToSpeech.SUCCESS) {
            populateSpeechEngineDropdownAsync();
            populateSpeechVoiceDropdownAsync();
        }
    }

    @Override
    public boolean requestMove(int from, int to) {
        return false;
    }

    private void populateSpeechVoiceDropdownAsync() {
        if (textToSpeech == null) {
            return;
        }
        new Thread(
                        () -> {
                            List<Voice> supportedVoices = textToSpeech.getSupportedVoices();
                            runOnUiThread(() -> populateSpeechVoiceDropdown(supportedVoices));
                        },
                        "tts-voice-load")
                .start();
    }

    private void populateSpeechVoiceDropdown(List<Voice> supportedVoices) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        speechVoiceNames.clear();
        if (supportedVoices == null) {
            supportedVoices = new ArrayList<>();
        }
        ArrayList<String> labels = new ArrayList<>();
        speechVoiceNames.add(null);
        labels.add(getString(R.string.pref_speech_voice_system_default));

        for (Voice voice : supportedVoices) {
            if (voice == null || voice.getLocale() == null) {
                continue;
            }
            speechVoiceNames.add(voice.getName());
            labels.add(voice.getLocale().getDisplayName() + " - " + voice.getName());
        }

        dropDownSpeechVoice.setItems(labels);

        String selectedVoice = getPrefs().getString("speechVoice", null);
        if (selectedVoice == null || selectedVoice.isEmpty()) {
            dropDownSpeechVoice.setSelection(0);
            return;
        }

        for (int i = 0; i < speechVoiceNames.size(); i++) {
            if (selectedVoice.equals(speechVoiceNames.get(i))) {
                dropDownSpeechVoice.setSelection(i);
                return;
            }
        }
    }

    private void populateSpeechEngineDropdownAsync() {
        if (textToSpeech == null) {
            return;
        }
        new Thread(
                        () -> {
                            List<EngineInfo> engines = textToSpeech.getInstalledEngines();
                            runOnUiThread(() -> populateSpeechEngineDropdown(engines));
                        },
                        "tts-engine-load")
                .start();
    }

    private void populateSpeechEngineDropdown(List<EngineInfo> engines) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        speechEnginePackages.clear();
        ArrayList<String> labels = new ArrayList<>();
        speechEnginePackages.add(null);
        labels.add(getString(R.string.pref_speech_engine_system_default));

        if (engines == null) {
            engines = new ArrayList<>();
        }
        for (EngineInfo engine : engines) {
            if (engine == null || engine.name == null || engine.name.isEmpty()) {
                continue;
            }
            speechEnginePackages.add(engine.name);
            labels.add(engine.label + " - " + engine.name);
        }

        dropDownSpeechEngine.setItems(labels);

        String selectedEngine = getPrefs().getString("speechEngine", null);
        if (selectedEngine == null || selectedEngine.isEmpty()) {
            dropDownSpeechEngine.setSelection(0);
            return;
        }

        for (int i = 0; i < speechEnginePackages.size(); i++) {
            if (selectedEngine.equals(speechEnginePackages.get(i))) {
                dropDownSpeechEngine.setSelection(i);
                return;
            }
        }
        dropDownSpeechEngine.setSelection(0);
    }

    /** The preview waits for the dialog to close, so it does not talk over a screen reader. */
    private void showVoiceLanguageDialog() {
        new ChessAlertDialogBuilder(this)
                .setMessage(getString(R.string.tts_voice_language_differs_from_app))
                .setPositiveButton(getString(R.string.button_ok), null)
                .setOnDismissListener(dialog -> textToSpeech.doSpeak(getPreviewMove()))
                .show();
    }

    private String getPreviewMove() {
        Resources resources = textToSpeech.getLocalizedResources();
        return resources != null
                ? resources.getString(R.string.tts_example_move)
                : getString(R.string.tts_example_move);
    }
}
