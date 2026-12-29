package com.ccs.javadroid.ui;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.ccs.javadroid.R;
import com.ccs.javadroid.project.BuildSystem;
import com.ccs.javadroid.project.ProjectRuntime;
import com.ccs.javadroid.run.BuildPlan;
import com.ccs.javadroid.run.BuildRunner;
import com.ccs.javadroid.run.BuildScript;
import com.ccs.javadroid.run.RunConfiguration;
import com.ccs.javadroid.run.RunConfigurations;
import com.ccs.javadroid.util.AppTheme;

import java.io.File;
import java.io.IOException;

/** Chooses what the Run and Debug buttons start, and sets it up. */
final class RunConfigurationsDialog {

    private final Activity activity;
    private final AppTheme theme;
    private final File project;
    private final RunConfigurations configurations;
    /** Null when the project has nothing to build it with. */
    private final BuildScript script;
    private final boolean javaSe;
    private final Runnable onChanged;
    private AlertDialog list;

    RunConfigurationsDialog(Activity activity, AppTheme theme, File project, Runnable onChanged) {
        this.activity = activity;
        this.theme = theme;
        this.project = project;
        this.onChanged = onChanged;
        configurations = RunConfigurations.of(activity, project);
        javaSe = ProjectRuntime.isJavaSe(project);
        BuildScript read = null;
        try {
            if (BuildSystem.isBuildable(project)) read = BuildScript.of(project, BuildSystem.model(project).pom);
        } catch (IOException unreadable) {
            // A program can still be chosen, and running it will say what is wrong.
            read = new BuildScript(BuildSystem.detect(project));
        }
        script = read;
    }

    static String title(Activity activity, RunConfiguration c) {
        if (!c.name.trim().isEmpty()) return c.name.trim();
        switch (c.kind) {
            case PROGRAM: return c.mainClass;
            case COMMAND: return c.command;
            default: return activity.getString(R.string.run_current);
        }
    }

    // ── List ────────────────────────────────────────────────────────────────

    void show() {
        LinearLayout rows = column();
        for (RunConfiguration c : configurations.all) rows.addView(row(c));
        if (script != null) {
            rows.addView(label(activity.getString(R.string.run_from_script,
                    BuildSystem.buildScript(project).getName())));
            for (String name : BuildRunner.names(script)) {
                TextView task = text(name, theme.text);
                task.setPadding(dp(36), dp(8), dp(8), dp(8));
                task.setOnClickListener(v -> choose(command(name)));
                rows.addView(task);
            }
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(rows);
        AlertDialog.Builder builder = Dialogs.rounded(activity)
                .setTitle(R.string.run_configurations)
                .setView(scroll)
                .setNegativeButton(android.R.string.cancel, null);
        if (script != null) {
            builder.setPositiveButton(R.string.run_add, (d, w) ->
                    edit(new RunConfiguration(RunConfiguration.Kind.COMMAND, "")));
        }
        list = builder.show();
        Dialogs.style(list, theme);
    }

    private View row(RunConfiguration c) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text((c == configurations.selected() ? "✓  " : "     ") + title(activity, c),
                c == configurations.selected() ? theme.accent : theme.text);
        name.setOnClickListener(v -> choose(c));
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView edit = text("✎", theme.textDim);
        edit.setContentDescription(activity.getString(R.string.run_edit, title(activity, c)));
        edit.setPadding(dp(16), dp(10), dp(16), dp(10));
        edit.setOnClickListener(v -> {
            list.dismiss();
            edit(c);
        });
        row.addView(edit);
        return row;
    }

    /** The configuration for a task of the script: the one there is, or else a new one. */
    private RunConfiguration command(String task) {
        String tool = script.kind == BuildSystem.Kind.MAVEN ? "mvn "
                : script.kind == BuildSystem.Kind.GRADLE ? "gradle " : "ant ";
        for (RunConfiguration c : configurations.all) {
            if (c.kind == RunConfiguration.Kind.COMMAND && c.command.trim().equals(tool + task)) return c;
        }
        RunConfiguration added = new RunConfiguration(RunConfiguration.Kind.COMMAND, "");
        added.command = tool + task;
        configurations.all.add(added);
        return added;
    }

    private void choose(RunConfiguration c) {
        configurations.select(c);
        if (list != null) list.dismiss();
        save();
    }

    private void save() {
        try {
            configurations.save();
        } catch (IOException e) {
            Toast.makeText(activity, e.getMessage(), Toast.LENGTH_LONG).show();
        }
        onChanged.run();
    }

    // ── One of them ─────────────────────────────────────────────────────────

    private void edit(RunConfiguration original) {
        RunConfiguration c = original.copy();
        LinearLayout form = column();
        EditText name = field(form, R.string.run_name, c.name, title(activity, c));
        boolean current = c.kind == RunConfiguration.Kind.CURRENT;
        Spinner kind = new Spinner(activity);
        kind.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item, new String[]{
                activity.getString(R.string.run_kind_command, script == null ? "" : BuildSystem.displayName(script.kind)),
                activity.getString(R.string.run_kind_program)}));
        kind.setSelection(c.kind == RunConfiguration.Kind.PROGRAM ? 1 : 0);

        LinearLayout forCommand = part();
        LinearLayout forProgram = part();
        LinearLayout forArguments = part();
        EditText command = field(forCommand, R.string.run_command, c.command,
                script != null && script.kind == BuildSystem.Kind.GRADLE ? "./gradlew clean build" : "mvn clean package");
        preview(forCommand, command);
        EditText mainClass = field(forProgram, R.string.run_main_class, c.mainClass, "com.example.Main");
        EditText before = field(forProgram, R.string.run_before, c.before, "clean test");
        preview(forProgram, before);
        EditText arguments = field(forArguments, R.string.run_arguments, c.arguments, "one \"two words\"");

        if (!current) form.addView(kind);
        form.addView(forCommand);
        form.addView(forProgram);
        form.addView(forArguments);
        // Android's own runtime takes no such options.
        EditText vmOptions = javaSe ? field(form, R.string.run_vm_options, c.vmOptions, "-Xmx256m -Dkey=value") : null;
        EditText environment = field(form, R.string.run_environment, c.environment, "KEY=value, OTHER=value");
        form.addView(label(activity.getString(R.string.run_debugger)));
        CheckBox atStart = check(form, R.string.run_pause_at_start, c.pauseAtStart);
        // On Android a program is stopped at its lines, and an exception is not one.
        CheckBox onExceptions = javaSe ? check(form, R.string.run_pause_on_exceptions, c.pauseOnExceptions) : null;

        Runnable arrange = () -> {
            boolean program = kind.getSelectedItemPosition() == 1;
            forCommand.setVisibility(current || program ? View.GONE : View.VISIBLE);
            forProgram.setVisibility(current || !program ? View.GONE : View.VISIBLE);
            forArguments.setVisibility(current || program ? View.VISIBLE : View.GONE);
        };
        arrange.run();
        kind.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int at, long id) {
                arrange.run();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        AlertDialog.Builder builder = Dialogs.rounded(activity)
                .setTitle(R.string.run_configurations)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    if (!current) {
                        c.kind = kind.getSelectedItemPosition() == 1
                                ? RunConfiguration.Kind.PROGRAM : RunConfiguration.Kind.COMMAND;
                    }
                    c.name = name.getText().toString().trim();
                    c.command = command.getText().toString().trim();
                    c.mainClass = mainClass.getText().toString().trim();
                    c.before = before.getText().toString().trim();
                    c.arguments = arguments.getText().toString().trim();
                    if (vmOptions != null) c.vmOptions = vmOptions.getText().toString().trim();
                    c.environment = environment.getText().toString().trim();
                    c.pauseAtStart = atStart.isChecked();
                    if (onExceptions != null) c.pauseOnExceptions = onExceptions.isChecked();
                    int at = configurations.all.indexOf(original);
                    if (at < 0) configurations.all.add(c);
                    else configurations.all.set(at, c);
                    choose(c);
                })
                .setNegativeButton(android.R.string.cancel, null);
        if (!current && configurations.all.contains(original)) {
            builder.setNeutralButton(R.string.run_delete, (d, w) -> {
                configurations.remove(original);
                save();
            });
        }
        Dialogs.style(builder.show(), theme);
    }

    /** Says under a command what will come of it, as it is typed. */
    private void preview(LinearLayout form, EditText command) {
        TextView result = text("", theme.textDim);
        result.setTextSize(12);
        result.setPadding(dp(4), dp(4), dp(4), dp(4));
        form.addView(result);
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable typed) {
                if (script == null || typed.toString().trim().isEmpty()) {
                    result.setText("");
                    return;
                }
                BuildPlan plan = BuildPlan.of(script, typed.toString(), javaSe);
                StringBuilder text = new StringBuilder();
                if (plan.error != null) {
                    text.append(activity.getString(plan.error.text, plan.error.about));
                } else {
                    for (com.ccs.javadroid.run.BuildStep step : plan.steps) {
                        text.append(text.length() == 0 ? "" : " → ").append(step);
                    }
                    for (BuildPlan.Note note : plan.notes) {
                        text.append("\n⚠ ").append(activity.getString(note.text, note.about));
                    }
                }
                result.setText(text);
                result.setTextColor(plan.error == null ? theme.textDim : theme.errorText);
            }
        };
        command.addTextChangedListener(watcher);
        watcher.afterTextChanged(command.getText());
    }

    // ── Pieces ──────────────────────────────────────────────────────────────

    private LinearLayout column() {
        LinearLayout column = part();
        column.setPadding(dp(20), dp(4), dp(20), 0);
        return column;
    }

    private LinearLayout part() {
        LinearLayout part = new LinearLayout(activity);
        part.setOrientation(LinearLayout.VERTICAL);
        return part;
    }

    private TextView text(String text, int color) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(14);
        view.setPadding(dp(8), dp(10), dp(8), dp(10));
        return view;
    }

    private TextView label(String text) {
        TextView label = text(text, theme.textDim);
        label.setTextSize(12);
        label.setPadding(dp(4), dp(12), dp(4), 0);
        return label;
    }

    private EditText field(LinearLayout form, int label, String value, String example) {
        form.addView(label(activity.getString(label)));
        EditText field = new EditText(activity);
        field.setText(value);
        field.setHint(example);
        field.setTextSize(14);
        field.setTypeface(Typeface.MONOSPACE);
        field.setTextColor(theme.text);
        field.setHintTextColor((theme.textDim & 0x00FFFFFF) | 0x80000000);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setContentDescription(activity.getString(label));
        form.addView(field);
        return field;
    }

    private CheckBox check(LinearLayout form, int label, boolean checked) {
        CheckBox box = new CheckBox(activity);
        box.setText(label);
        box.setTextColor(theme.text);
        box.setChecked(checked);
        form.addView(box);
        return box;
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
}
