package com.ccs.javadroid.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.ccs.javadroid.R;
import com.ccs.javadroid.uml.PlantUmlHighlighter;
import com.ccs.javadroid.uml.UmlGraph;
import com.ccs.javadroid.uml.UmlOptions;
import com.ccs.javadroid.util.AppPreferences;
import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.FullScreenHelper;
import com.google.android.material.button.MaterialButton;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

public class UmlDiagramActivity extends AppCompatActivity {

    private static final String EXTRA_PROJECT_PATH = "project_path";
    /** Read, not drawn: how many of them are drawn is the user's choice. */
    private static final int MAX_SCANNED = 2000;

    public static void launch(Context context, File projectDir) {
        Intent intent = new Intent(context, UmlDiagramActivity.class);
        intent.putExtra(EXTRA_PROJECT_PATH, projectDir != null ? projectDir.getAbsolutePath() : null);
        context.startActivity(intent);
    }

    private File projectDir;
    private AppTheme theme;
    private AppPreferences prefs;
    private UmlOptions options;

    /** Everything the project declares, or what was typed as PlantUML. */
    private UmlGraph all;
    /** The part of it the options let through; this is what is drawn. */
    private UmlGraph graph;
    /** The source as it was generated, to tell an edited one from an untouched one. */
    private String generated = "";

    private UmlDiagramView canvasView;
    private ProgressBar progress;
    private Toolbar umlToolbar;
    private EditText plantUmlEditText;
    private LinearLayout codeContainer;
    private FrameLayout canvasOverlay;

    private View btnToggleView;
    private View btnApply;
    private View btnCopy;
    private View btnFit;
    private View btnOptions;
    private View btnPicture;
    private View btnZoomIn;
    private View btnZoomOut;

    private boolean isCodeView = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new AppPreferences(this);
        options = prefs.getUmlOptions();
        theme = AppTheme.byId(prefs.getThemeId(), prefs);
        setTheme(theme.dark ? R.style.Theme_JavaDroid : R.style.Theme_JavaDroid_Light);
        super.onCreate(savedInstanceState);

        String path = getIntent().getStringExtra(EXTRA_PROJECT_PATH);
        if (path != null) projectDir = new File(path);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);

        Toolbar toolbar = new Toolbar(this);
        toolbar.setBackgroundColor(theme.toolbar);
        toolbar.setTitle(R.string.uml_title);
        toolbar.setTitleTextColor(theme.text);
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        toolbar.setNavigationOnClickListener(v -> finish());
        setSupportActionBar(toolbar);
        umlToolbar = toolbar;
        root.addView(toolbar);

        // Control bar
        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setPadding(dp(12), dp(8), dp(12), dp(8));
        ctrlRow.setBackgroundColor(theme.statusBar);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);

        btnToggleView = tonalButton(getString(R.string.uml_btn_source), ctrlRow);
        btnToggleView.setOnClickListener(v -> toggleViewMode());

        btnApply = tonalButton(getString(R.string.dialog_apply), ctrlRow);
        btnApply.setVisibility(View.GONE);
        btnApply.setOnClickListener(v -> applyCodeChanges());

        btnOptions = tonalButton(getString(R.string.uml_btn_view), ctrlRow);
        btnOptions.setOnClickListener(v -> showOptions());

        btnFit = tonalButton(getString(R.string.uml_btn_fit), ctrlRow);
        btnFit.setOnClickListener(v -> canvasView.fit());

        btnZoomIn = tonalButton("+", ctrlRow);
        btnZoomIn.setOnClickListener(v -> canvasView.zoomIn());

        btnZoomOut = tonalButton("-", ctrlRow);
        btnZoomOut.setOnClickListener(v -> canvasView.zoomOut());

        btnCopy = tonalButton(getString(R.string.uml_btn_copy), ctrlRow);
        btnCopy.setOnClickListener(v -> copyPlantUml());

        btnPicture = tonalButton(getString(R.string.uml_btn_picture), ctrlRow);
        btnPicture.setOnClickListener(v -> savePicture());

        // More buttons than a phone is wide.
        HorizontalScrollView ctrlScroll = new HorizontalScrollView(this);
        ctrlScroll.setHorizontalScrollBarEnabled(false);
        ctrlScroll.setBackgroundColor(theme.statusBar);
        ctrlScroll.addView(ctrlRow);
        root.addView(ctrlScroll);

        // Canvas overlay container
        canvasOverlay = new FrameLayout(this);
        canvasView = new UmlDiagramView(this);
        canvasView.setTheme(theme);
        canvasView.setOnTypeTapped((file, name) -> {
            if (file != null) open(file);
        });
        canvasView.setStyle(options.themed, options.compact);
        canvasView.setOnTypeHeld(this::showTypeActions);
        canvasOverlay.addView(canvasView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        progress = new ProgressBar(this);
        progress.setIndeterminate(true);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        pl.gravity = Gravity.CENTER;
        canvasOverlay.addView(progress, pl);

        root.addView(canvasOverlay, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Code view container (hidden by default)
        codeContainer = new LinearLayout(this);
        codeContainer.setOrientation(LinearLayout.VERTICAL);
        codeContainer.setVisibility(View.GONE);
        codeContainer.setBackgroundColor(theme.bg);

        plantUmlEditText = new EditText(this);
        plantUmlEditText.setTypeface(prefs.resolveTypeface());
        plantUmlEditText.setTextColor(theme.text);
        plantUmlEditText.setHintTextColor(theme.textDim);
        plantUmlEditText.setTextSize(13f);
        plantUmlEditText.setPadding(dp(16), dp(16), dp(16), dp(16));
        plantUmlEditText.setBackgroundColor(theme.consoleBg);
        plantUmlEditText.setGravity(Gravity.TOP | Gravity.START);
        plantUmlEditText.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        plantUmlEditText.setHorizontallyScrolling(true);
        plantUmlEditText.setLineSpacing(0f, 1.2f);
        PlantUmlHighlighter.attach(plantUmlEditText, theme.dark);

        ScrollView codeScroll = new ScrollView(this);
        codeScroll.setFillViewport(true);
        HorizontalScrollView hScroll = new HorizontalScrollView(this);
        hScroll.setFillViewport(true);
        hScroll.addView(plantUmlEditText, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        codeScroll.addView(hScroll, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        codeContainer.addView(codeScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));

        root.addView(codeContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        FullScreenHelper.enable(this);
        startScan();
    }

    private void startScan() {
        new Thread(() -> {
            UmlGraph scanned = null;
            String failure = null;
            try {
                scanned = UmlGraph.scan(projectDir, MAX_SCANNED);
            } catch (Throwable t) {
                failure = String.valueOf(t.getMessage());
            }
            final UmlGraph ready = scanned;
            final String error = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (progress != null) progress.setVisibility(View.GONE);
                if (ready == null) {
                    if (umlToolbar != null) umlToolbar.setTitle(getString(R.string.uml_failed, error));
                    return;
                }
                all = ready;
                redraw();
            });
        }, "uml-scan").start();
    }

    /** Draws what the options let through. */
    private void redraw() {
        if (all == null) return;
        graph = all.shown(options);
        canvasView.setStyle(options.themed, options.compact);
        canvasView.setGraph(graph);
        if (umlToolbar != null) {
            String title = getResources().getQuantityString(R.plurals.uml_summary, graph.types().size(),
                    graph.types().size(), graph.relations().size());
            int left = all.types().size() - graph.types().size();
            umlToolbar.setTitle(left > 0 ? getString(R.string.uml_summary_hidden, title, left) : title);
        }
        if (isCodeView) showSource();
    }

    private void showSource() {
        generated = graph == null ? "" : graph.toPlantUml();
        plantUmlEditText.setText(generated);
        PlantUmlHighlighter.highlight(plantUmlEditText.getText(), theme.dark);
    }

    // ── What is shown ───────────────────────────────────────────────────────

    private void showOptions() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        heading(box, R.string.uml_section_members);
        toggle(box, R.string.uml_opt_fields, options.fields, v -> options.fields = v);
        toggle(box, R.string.uml_opt_methods, options.methods, v -> options.methods = v);
        toggle(box, R.string.uml_opt_non_public, options.nonPublic, v -> options.nonPublic = v);
        toggle(box, R.string.uml_opt_accessors, options.accessors, v -> options.accessors = v);
        toggle(box, R.string.uml_opt_parameters, options.parameters, v -> options.parameters = v);
        toggle(box, R.string.uml_opt_types, options.memberTypes, v -> options.memberTypes = v);
        heading(box, R.string.uml_section_classes);
        toggle(box, R.string.uml_opt_associations, options.associations, v -> options.associations = v);
        toggle(box, R.string.uml_opt_nested, options.nested, v -> options.nested = v);
        toggle(box, R.string.uml_opt_unrelated, options.unrelated, v -> options.unrelated = v);
        link(box, getString(R.string.uml_opt_limit, options.maxTypes), this::chooseLimit);
        if (all != null && all.packages().size() > 1) {
            link(box, getString(R.string.uml_opt_packages), this::choosePackages);
        }
        heading(box, R.string.uml_section_look);
        toggle(box, R.string.uml_opt_themed, options.themed, v -> options.themed = v);
        toggle(box, R.string.uml_opt_compact, options.compact, v -> options.compact = v);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        optionsDialog = Dialogs.rounded(this)
                .setTitle(R.string.uml_btn_view)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.uml_show_all, (d, w) -> showEverything())
                .create();
        optionsDialog.show();
        Dialogs.style(optionsDialog, theme);
    }

    private androidx.appcompat.app.AlertDialog optionsDialog;

    private interface Flag {
        void set(boolean value);
    }

    private void heading(LinearLayout parent, int title) {
        android.widget.TextView t = new android.widget.TextView(this);
        t.setText(title);
        t.setTextColor(theme.accent);
        t.setTextSize(13f);
        t.setPadding(0, dp(14), 0, dp(2));
        parent.addView(t);
    }

    private void toggle(LinearLayout parent, int label, boolean on, Flag flag) {
        com.google.android.material.materialswitch.MaterialSwitch s =
                new com.google.android.material.materialswitch.MaterialSwitch(this);
        s.setText(label);
        s.setTextColor(theme.text);
        s.setTextSize(14f);
        s.setMinHeight(dp(48));
        s.setChecked(on);
        s.setOnCheckedChangeListener((v, checked) -> {
            flag.set(checked);
            changed();
        });
        parent.addView(s, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void link(LinearLayout parent, CharSequence label, Runnable action) {
        android.widget.TextView t = new android.widget.TextView(this);
        t.setText(label);
        t.setTextColor(theme.accent);
        t.setTextSize(14f);
        t.setMinHeight(dp(48));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setOnClickListener(v -> {
            if (optionsDialog != null) optionsDialog.dismiss();
            action.run();
        });
        parent.addView(t);
    }

    private void changed() {
        prefs.setUmlOptions(options);
        redraw();
    }

    private void showEverything() {
        options.focus = null;
        options.hiddenTypes.clear();
        options.hiddenPackages.clear();
        changed();
    }

    private void chooseLimit() {
        int[] limits = {20, 60, 120, 250, 500};
        String[] labels = new String[limits.length];
        int chosen = -1;
        for (int i = 0; i < limits.length; i++) {
            labels[i] = String.valueOf(limits[i]);
            if (limits[i] == options.maxTypes) chosen = i;
        }
        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(this)
                .setTitle(R.string.uml_limit_title)
                .setSingleChoiceItems(labels, chosen, (d, which) -> {
                    options.maxTypes = limits[which];
                    changed();
                    d.dismiss();
                })
                .create();
        dialog.show();
        Dialogs.style(dialog, theme);
    }

    private void choosePackages() {
        List<String> packages = all.packages();
        String[] labels = new String[packages.size()];
        boolean[] on = new boolean[packages.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = packages.get(i).isEmpty() ? getString(R.string.uml_default_package) : packages.get(i);
            on[i] = !options.hiddenPackages.contains(packages.get(i));
        }
        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(this)
                .setTitle(R.string.uml_opt_packages)
                .setMultiChoiceItems(labels, on, (d, which, checked) -> {
                    if (checked) options.hiddenPackages.remove(packages.get(which));
                    else options.hiddenPackages.add(packages.get(which));
                })
                .setPositiveButton(android.R.string.ok, (d, w) -> changed())
                .create();
        dialog.show();
        Dialogs.style(dialog, theme);
    }

    private void showTypeActions(UmlGraph.Type type) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (type.name.equals(options.focus)) {
            labels.add(getString(R.string.uml_show_all));
            actions.add(this::showEverything);
        } else {
            labels.add(getString(R.string.uml_focus));
            actions.add(() -> {
                options.focus = type.name;
                changed();
            });
            labels.add(getString(R.string.uml_hide));
            actions.add(() -> {
                options.hiddenTypes.add(type.name);
                changed();
            });
        }
        if (type.file != null) {
            labels.add(getString(R.string.uml_open));
            actions.add(() -> open(type.file));
        }
        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(this)
                .setTitle(type.name)
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .create();
        dialog.show();
        Dialogs.style(dialog, theme);
    }

    private void open(File file) {
        Intent open = new Intent(this, MainActivity.class);
        open.putExtra("file_path", file.getAbsolutePath());
        open.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(open);
    }

    /** Writes the diagram as drawn into the project, next to its documents. */
    private void savePicture() {
        android.graphics.Bitmap picture = projectDir == null ? null : canvasView.picture(6000);
        if (picture == null) return;
        File target = new File(projectDir, "docs/class-diagram.png");
        new Thread(() -> {
            String message;
            try {
                File dir = target.getParentFile();
                if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException(dir.getPath());
                try (java.io.OutputStream out = Files.newOutputStream(target.toPath())) {
                    picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                }
                message = getString(R.string.uml_picture_saved, "docs/" + target.getName());
            } catch (IOException e) {
                message = getString(R.string.uml_picture_failed, String.valueOf(e.getMessage()));
            }
            String shown = message;
            runOnUiThread(() -> Toast.makeText(this, shown, Toast.LENGTH_LONG).show());
        }, "uml-picture").start();
    }

    /** A filled-tonal Material button. */
    private View tonalButton(CharSequence text, LinearLayout parent) {
        MaterialButton b = new MaterialButton(this,
                null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setText(text);
        b.setTextSize(12f);
        b.setTextColor(theme.accent);
        b.setStrokeColor(android.content.res.ColorStateList.valueOf(theme.separator));
        b.setRippleColor(android.content.res.ColorStateList.valueOf(
                (theme.accent & 0x00FFFFFF) | 0x33000000));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(6));
        parent.addView(b, lp);
        return b;
    }

    private void toggleViewMode() {
        isCodeView = !isCodeView;
        if (isCodeView) {
            canvasOverlay.setVisibility(View.GONE);
            codeContainer.setVisibility(View.VISIBLE);
            ((MaterialButton) btnToggleView).setText(getString(R.string.uml_btn_canvas));
            btnApply.setVisibility(View.VISIBLE);
            btnFit.setVisibility(View.GONE);
            btnZoomIn.setVisibility(View.GONE);
            btnZoomOut.setVisibility(View.GONE);

            btnPicture.setVisibility(View.GONE);
            showSource();
        } else {
            // An untouched source has nothing to apply, and reading it back would
            // forget what the options left out of it.
            if (!plantUmlEditText.getText().toString().equals(generated)) applyCodeChanges();
            btnPicture.setVisibility(View.VISIBLE);
            codeContainer.setVisibility(View.GONE);
            canvasOverlay.setVisibility(View.VISIBLE);
            ((MaterialButton) btnToggleView).setText(getString(R.string.uml_btn_source));
            btnApply.setVisibility(View.GONE);
            btnFit.setVisibility(View.VISIBLE);
            btnZoomIn.setVisibility(View.VISIBLE);
            btnZoomOut.setVisibility(View.VISIBLE);
        }
    }

    private void applyCodeChanges() {
        if (plantUmlEditText == null) return;
        String code = plantUmlEditText.getText().toString();
        UmlGraph parsed = UmlGraph.fromPlantUml(code);
        if (parsed.types().isEmpty()) {
            Toast.makeText(this, R.string.uml_no_types_found, Toast.LENGTH_SHORT).show();
            return;
        }
        all = all == null ? parsed : parsed.withFilesOf(all);
        options.focus = null;
        options.hiddenTypes.clear();
        redraw();
        generated = code;
        Toast.makeText(this, R.string.uml_applied, Toast.LENGTH_SHORT).show();
    }

    private void copyPlantUml() {
        String textToCopy = isCodeView && plantUmlEditText != null
                ? plantUmlEditText.getText().toString()
                : graph == null ? "" : graph.toPlantUml();
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("PlantUML", textToCopy));
            Toast.makeText(this, R.string.uml_copied, Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
