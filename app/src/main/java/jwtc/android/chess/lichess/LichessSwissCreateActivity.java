package jwtc.android.chess.lichess;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.ViewModelProvider;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.textfield.TextInputLayout;
import com.google.gson.Gson;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import jwtc.android.chess.R;
import jwtc.android.chess.helpers.ActivityHelper;
import jwtc.android.chess.helpers.ChessAlertDialogBuilder;
import jwtc.android.chess.lichess.models.Team;

/** Creates a Swiss tournament for the selected team; Lichess checks management permission. */
public class LichessSwissCreateActivity extends LichessBaseActivity {
    static final String EXTRA_TEAM = "swissCreateTeam";
    static final String EXTRA_TOURNAMENT = "swissCreatedTournament";
    private SwissCreationModel model;
    private Team team;
    private TextInputLayout nameInput, roundsInput;
    private TextView clockInfo, startInfo;
    private View form, createButton, cancelButton, progress;
    private AlertDialog errorDialog, discardDialog;
    private DatePickerDialog dateDialog;
    private TimePickerDialog timeDialog;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String teamJson = getIntent().getStringExtra(EXTRA_TEAM);
        team = teamJson == null ? null : new Gson().fromJson(teamJson, Team.class);
        if (team == null || team.id == null) {
            finish();
            return;
        }
        model = new ViewModelProvider(this).get(SwissCreationModel.class);
        setContentView(R.layout.lichess_swiss_create);
        ActivityHelper.fixPaddings(this, findViewById(R.id.SwissCreateRoot));
        ((TextView) findViewById(R.id.SwissCreateTeam))
                .setText(team.name != null ? team.name : team.id);
        form = findViewById(R.id.SwissCreateFields);
        createButton = findViewById(R.id.SwissCreateSubmit);
        cancelButton = findViewById(R.id.SwissCreateCancel);
        progress = findViewById(R.id.SwissCreateProgress);
        nameInput = findViewById(R.id.SwissCreateNameInput);
        roundsInput = findViewById(R.id.SwissCreateRoundsInput);
        clockInfo = findViewById(R.id.SwissCreateClockInfo);
        startInfo = findViewById(R.id.SwissCreateStartInfo);
        bindFields();
        createButton.setOnClickListener(v -> submit());
        cancelButton.setOnClickListener(v -> leave());
        getOnBackPressedDispatcher()
                .addCallback(
                        this,
                        new OnBackPressedCallback(true) {
                            @Override
                            public void handleOnBackPressed() {
                                leave();
                            }
                        });
        model.state.observe(
                this,
                state -> {
                    updateControls();
                    if (state == SwissCreationModel.State.CREATED) {
                        setResult(
                                RESULT_OK,
                                new Intent()
                                        .putExtra(EXTRA_TEAM, teamJson)
                                        .putExtra(EXTRA_TOURNAMENT, model.createdJson));
                        finish();
                    } else if (state == SwissCreationModel.State.FAILED) {
                        showCreationError();
                    }
                });
        updateControls();
    }

    private void bindFields() {
        SwissCreationDraft draft = model.draft;
        bindText(
                R.id.SwissCreateName,
                draft.name,
                value -> {
                    draft.name = value;
                    nameInput.setError(null);
                });
        bindText(
                R.id.SwissCreateDescription, draft.description, value -> draft.description = value);
        bindText(R.id.SwissCreatePassword, draft.password, value -> draft.password = value);
        bindText(
                R.id.SwissCreateRounds,
                draft.rounds,
                value -> {
                    draft.rounds = value;
                    roundsInput.setError(null);
                });
        bindSpinner(
                R.id.SwissCreateVariant,
                new String[] {
                    getString(R.string.lichess_create_challenge_variant_standard),
                    getString(R.string.swiss_create_chess960)
                },
                "chess960".equals(draft.variant) ? 1 : 0,
                position -> draft.variant = position == 0 ? "standard" : "chess960");
        NumberFormat numbers = NumberFormat.getNumberInstance();
        List<String> limits = new ArrayList<>();
        int selected = 0;
        for (int i = 0; i < SwissCreationDraft.CLOCK_LIMITS.length; i++) {
            int limit = SwissCreationDraft.CLOCK_LIMITS[i];
            limits.add(numbers.format(limit / 60.0));
            if (limit == draft.limit) {
                selected = i;
            }
        }
        bindSpinner(
                R.id.SwissCreateLimit,
                limits.toArray(new String[0]),
                selected,
                position -> {
                    draft.limit = SwissCreationDraft.CLOCK_LIMITS[position];
                    updateClock();
                });
        String[] increments = new String[121];
        for (int i = 0; i < increments.length; i++) {
            increments[i] = numbers.format(i);
        }
        bindSpinner(
                R.id.SwissCreateIncrement,
                increments,
                draft.increment,
                position -> {
                    draft.increment = position;
                    updateClock();
                });
        MaterialCheckBox rated = findViewById(R.id.SwissCreateRated);
        rated.setChecked(draft.rated);
        rated.setOnCheckedChangeListener((button, checked) -> draft.rated = checked);
        findViewById(R.id.SwissCreateDate).setOnClickListener(v -> pickDate());
        findViewById(R.id.SwissCreateTime).setOnClickListener(v -> pickTime());
        updateClock();
        updateStart();
    }

    private void bindText(int id, String initial, Consumer<String> change) {
        EditText edit = findViewById(id);
        edit.setText(initial);
        edit.addTextChangedListener(
                new TextWatcher() {
                    @Override
                    public void beforeTextChanged(
                            CharSequence s, int start, int count, int after) {}

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) {
                        change.accept(s.toString());
                    }

                    @Override
                    public void afterTextChanged(Editable s) {}
                });
    }

    private void bindSpinner(int id, String[] choices, int selected, IntConsumer change) {
        Spinner spinner = findViewById(id);
        ArrayAdapter<String> adapter =
                new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, choices);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected);
        spinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(
                            AdapterView<?> parent, View view, int position, long rowId) {
                        change.accept(position);
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {}
                });
    }

    private Calendar startCalendar() {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(model.draft.startsAt);
        return calendar;
    }

    private void pickDate() {
        Calendar start = startCalendar();
        dateDialog =
                new DatePickerDialog(
                        this,
                        (picker, year, month, day) -> {
                            Calendar selected = startCalendar();
                            selected.set(Calendar.YEAR, year);
                            selected.set(Calendar.MONTH, month);
                            selected.set(Calendar.DAY_OF_MONTH, day);
                            selectStart(selected);
                        },
                        start.get(Calendar.YEAR),
                        start.get(Calendar.MONTH),
                        start.get(Calendar.DAY_OF_MONTH));
        dateDialog.show();
    }

    private void pickTime() {
        Calendar start = startCalendar();
        timeDialog =
                new TimePickerDialog(
                        this,
                        (picker, hour, minute) -> {
                            Calendar selected = startCalendar();
                            selected.set(Calendar.HOUR_OF_DAY, hour);
                            selected.set(Calendar.MINUTE, minute);
                            selectStart(selected);
                        },
                        start.get(Calendar.HOUR_OF_DAY),
                        start.get(Calendar.MINUTE),
                        android.text.format.DateFormat.is24HourFormat(this));
        timeDialog.show();
    }

    private void selectStart(Calendar selected) {
        selected.setLenient(false);
        try {
            model.draft.startsAt = selected.getTimeInMillis();
            startInfo.setError(null);
            updateStart();
        } catch (IllegalArgumentException e) {
            startInfo.setError(getString(R.string.swiss_create_invalid_local_time));
            startInfo.requestFocus();
            startInfo.announceForAccessibility(getString(R.string.swiss_create_invalid_local_time));
        }
    }

    private void updateStart() {
        Date date = new Date(model.draft.startsAt);
        String formatted =
                android.text.format.DateFormat.getMediumDateFormat(this).format(date)
                        + " "
                        + android.text.format.DateFormat.getTimeFormat(this).format(date);
        startInfo.setText(
                getString(
                        R.string.swiss_create_start_summary,
                        formatted,
                        TimeZone.getDefault().getID()));
    }

    private void updateClock() {
        SwissCreationDraft draft = model.draft;
        String control =
                NumberFormat.getNumberInstance().format(draft.limit / 60.0)
                        + "+"
                        + NumberFormat.getIntegerInstance().format(draft.increment);
        String summary = getString(R.string.swiss_create_clock_summary, control);
        clockInfo.setText(
                draft.validClock()
                        ? summary
                        : summary + "\n" + getString(R.string.swiss_create_clock_invalid));
        clockInfo.setError(
                draft.validClock() ? null : getString(R.string.swiss_create_clock_invalid));
    }

    private void submit() {
        if (lichessApi == null || model.isCreating()) {
            return;
        }
        SwissCreationDraft draft = model.draft;
        nameInput.setError(
                draft.validName() ? null : getString(R.string.swiss_create_name_invalid));
        roundsInput.setError(
                draft.validRounds() ? null : getString(R.string.swiss_create_rounds_invalid));
        updateClock();
        startInfo.setError(
                draft.startsAt > System.currentTimeMillis()
                        ? null
                        : getString(R.string.swiss_create_start_future));
        if (!draft.validName()) {
            findViewById(R.id.SwissCreateName).requestFocus();
        } else if (!draft.validClock()) {
            findViewById(R.id.SwissCreateLimit).requestFocus();
            clockInfo.announceForAccessibility(getString(R.string.swiss_create_clock_invalid));
        } else if (!draft.validRounds()) {
            findViewById(R.id.SwissCreateRounds).requestFocus();
        } else if (draft.startsAt <= System.currentTimeMillis()) {
            findViewById(R.id.SwissCreateDate).requestFocus();
            startInfo.announceForAccessibility(getString(R.string.swiss_create_start_future));
        } else {
            model.create(lichessApi, team.id);
        }
    }

    private void updateControls() {
        boolean creating = model.isCreating();
        enableFields(form, !creating);
        createButton.setEnabled(!creating && lichessApi != null);
        cancelButton.setEnabled(!creating);
        progress.setVisibility(creating ? View.VISIBLE : View.GONE);
    }

    private void enableFields(View view, boolean enabled) {
        view.setEnabled(enabled);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                enableFields(group.getChildAt(i), enabled);
            }
        }
    }

    private void showCreationError() {
        if (errorDialog != null || isFinishing()) {
            return;
        }
        String message =
                model.uncertain
                        ? getString(R.string.swiss_create_uncertain)
                        : model.error == null || model.error.isEmpty()
                                ? getString(R.string.swiss_create_failed)
                                : model.error;
        errorDialog =
                new ChessAlertDialogBuilder(this)
                        .setTitle(R.string.swiss_create_failed)
                        .setMessage(message)
                        .setPositiveButton(R.string.button_ok, null)
                        .create();
        errorDialog.setOnDismissListener(
                dialog -> {
                    errorDialog = null;
                    if (!isChangingConfigurations()) {
                        model.dismissError();
                    }
                });
        errorDialog.show();
    }

    private void leave() {
        if (model.isCreating()) {
            Toast.makeText(this, R.string.swiss_create_creating, Toast.LENGTH_SHORT).show();
        } else if (!model.draft.isEdited()) {
            finish();
        } else if (discardDialog == null) {
            discardDialog =
                    new ChessAlertDialogBuilder(this)
                            .setMessage(R.string.swiss_create_discard_prompt)
                            .setPositiveButton(
                                    R.string.swiss_create_discard, (dialog, which) -> finish())
                            .setNegativeButton(R.string.button_cancel, null)
                            .create();
            discardDialog.setOnDismissListener(dialog -> discardDialog = null);
            discardDialog.show();
        }
    }

    @Override
    protected void onLichessApiConnected(LichessApi api) {
        updateControls();
        updateStart();
    }

    @Override
    public void onLichessApiLost() {
        super.onLichessApiLost();
        updateControls();
    }

    @Override
    public void showExitConfirmationDialog() {
        leave();
    }

    @Override
    protected void onDestroy() {
        if (errorDialog != null) {
            errorDialog.dismiss();
        }
        if (discardDialog != null) {
            discardDialog.dismiss();
        }
        if (dateDialog != null) {
            dateDialog.dismiss();
        }
        if (timeDialog != null) {
            timeDialog.dismiss();
        }
        super.onDestroy();
    }
}
