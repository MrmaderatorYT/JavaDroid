package com.ccs.javadroid.ui;

import android.app.Activity;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.ccs.javadroid.R;
import com.ccs.javadroid.project.ProjectManager;
import com.ccs.javadroid.tools.refactor.JavaExtract;
import com.ccs.javadroid.tools.refactor.JavaIndex;
import com.ccs.javadroid.tools.refactor.JavaRename;
import com.ccs.javadroid.tools.refactor.NameSearch;
import com.ccs.javadroid.tools.refactor.ProjectSources;
import com.ccs.javadroid.tools.refactor.Refactoring;
import com.ccs.javadroid.util.AppTheme;

import java.io.File;

import io.github.rosemoe.sora.widget.CodeEditor;

public final class RefactorController {

    /**
     * What this needs from the screen around it, minus anything about the
     * editors — that arrives as an {@link EditorWorkspace}. Six of these used to
     * be getters for the panes and their tabs, which is the whole reason a
     * refactoring dialog had a twelve-member view of the activity.
     */
    public interface Callback {
        ProjectManager getProjectManager();
        AppTheme getTheme();
        void runOnUiThread(@NonNull Runnable r);
        void refreshProblemsAsync();
        int dp(int v);

        /**
         * Writes a worked-out refactoring to the editors and the disk.
         *
         * @param before the text each file had when it was worked out; the call
         *               does nothing and returns false if any has changed since
         */
        boolean apply(java.util.Map<File, String> before, Refactoring plan, String label);

        /** Opens a file with this range selected. */
        void openAt(File file, int start, int end);
    }

    private final Activity activity;
    private final Callback callback;
    /** The panes and what they hold; a live view, not a snapshot. */
    private final EditorWorkspace ws;

    public RefactorController(Activity activity, EditorWorkspace ws, Callback callback) {
        this.activity = activity;
        this.ws = ws;
        this.callback = callback;
    }

    public void showDialog() {
        CodeEditor ed = ws.activeEditor;
        if (ed == null) return;

        io.github.rosemoe.sora.text.Cursor cursor = ed.getCursor();
        AppTheme theme = callback.getTheme();

        final String word = JavaRename.wordAt(ed.getText().toString(), cursor.getLeft());
        String[] items = {
                activity.getString(R.string.refactor_menu_generate),
                activity.getString(R.string.refactor_menu_implement_methods),
                activity.getString(R.string.refactor_menu_organize_imports),
                activity.getString(R.string.refactor_menu_rename_symbol, word),
                activity.getString(R.string.refactor_menu_rename_package),
                activity.getString(R.string.refactor_extract_method),
                activity.getString(R.string.refactor_extract_variable),
                activity.getString(R.string.refactor_inline_title),
                activity.getString(R.string.refactor_menu_find_usages, word)
        };

        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(activity)
                .setTitle(activity.getString(R.string.refactor_dialog_title))
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: showGenerateDialog(); break;
                        case 1: showImplementMethodsDialog(); break;
                        case 2: organizeImports(); break;
                        case 3: showRenameDialog(word); break;
                        case 4: showRenamePackageDialog(); break;
                        case 5: showExtractDialog(true); break;
                        case 6: showExtractDialog(false); break;
                        case 7: inlineMethod(); break;
                        case 8: findUsages(word); break;
                    }
                })
                .show();
        Dialogs.style(dialog, theme);
    }

    public void showRenamePackageDialog() {
        ProjectManager pm = callback.getProjectManager();
        if (pm == null || pm.getProjectDir() == null) return;

        // Resolved into a local that is never reassigned, so the dialog lambda
        // below can capture it: a variable written inside a try block is not
        // effectively final and cannot cross into a lambda.
        String resolved = "";
        try {
            resolved = com.ccs.javadroid.project.ProjectLayoutHelper.mainPackageName(pm.getProjectDir());
        } catch (Exception ignored) {}
        final String currentPkg = resolved;
        AppTheme theme = callback.getTheme();

        EditText input = new EditText(activity);
        input.setText(currentPkg);
        if (theme != null) {
            input.setTextColor(theme.text);
            input.setHintTextColor(theme.textDim);
            android.graphics.drawable.GradientDrawable sBg = new android.graphics.drawable.GradientDrawable();
            sBg.setColor(com.ccs.javadroid.util.Colors.blend(theme.consoleBg, theme.bg, 0.4f));
            sBg.setCornerRadius(callback.dp(8));
            sBg.setStroke(callback.dp(1), theme.separator);
            input.setBackground(sBg);
            int pad = callback.dp(14);
            input.setPadding(pad, pad, pad, pad);
        } else {
            input.setPadding(48, 24, 48, 24);
        }

        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(activity)
                .setTitle(activity.getString(R.string.refactor_safe_rename_package))
                .setMessage(activity.getString(R.string.refactor_enter_package_name))
                .setView(input)
                .setPositiveButton(activity.getString(R.string.refactor_rename), (d, w) -> {
                    String finalPkg = currentPkg;
                    String newPkg = input.getText().toString().trim();
                    if (!newPkg.isEmpty()) {
                        snapshotBeforeRefactor("Before rename package");
                        boolean ok = com.ccs.javadroid.util.PackageRenameHelper.renamePackage(pm.getProjectDir(), finalPkg, newPkg);
                        if (ok) {
                            Toast.makeText(activity,
                                    activity.getString(R.string.refactor_package_renamed, newPkg), Toast.LENGTH_SHORT).show();
                            callback.refreshProblemsAsync();
                        }
                    }
                })
                .setNegativeButton(activity.getString(R.string.refactor_cancel), null)
                .show();
        Dialogs.style(dialog, theme);
    }

    // ── Refactorings that go through the compiler ───────────────────────────

    /** What the editors and the disk held when a refactoring was started. */
    private static final class Request {
        final File root;
        final File file;
        final int from;
        final int to;
        final java.util.Map<File, String> open;

        Request(File root, File file, int from, int to, java.util.Map<File, String> open) {
            this.root = root;
            this.file = file;
            this.from = from;
            this.to = to;
            this.open = open;
        }

        boolean isKotlin() {
            return !file.getName().endsWith(".java");
        }
    }

    private interface Work<T> { T run(ProjectSources sources) throws Exception; }
    private interface Done<T> { void accept(ProjectSources sources, T result); }

    /** The caret and the unsaved text, taken now: a dialog moves the focus away. */
    private Request request() {
        CodeEditor ed = ws.activeEditor;
        File file = ws.activeFile();
        if (ed == null || file == null) return null;
        String name = file.getName();
        if (!name.endsWith(".java") && !name.endsWith(".kt") && !name.endsWith(".kts")) {
            toast(R.string.refactor_java_kotlin_only);
            return null;
        }
        java.util.Map<File, String> open = new java.util.LinkedHashMap<>();
        if (ws.leftTab != null && ws.leftTab.file != null && ws.editor != null) {
            open.put(ws.leftTab.file, ws.editor.getText().toString());
        }
        if (ws.rightTab != null && ws.rightTab.file != null && ws.isSplitActive) {
            open.put(ws.rightTab.file, ws.editor2.getText().toString());
        }
        ProjectManager pm = callback.getProjectManager();
        return new Request(pm != null ? pm.getProjectDir() : null, file,
                ed.getCursor().getLeft(), ed.getCursor().getRight(), open);
    }

    /** Runs the compiler off the main thread, behind a dialog that says so. */
    private <T> void inBackground(Request request, Work<T> work, Done<T> done) {
        AppTheme theme = callback.getTheme();
        androidx.appcompat.app.AlertDialog wait = Dialogs.rounded(activity)
                .setMessage(R.string.refactor_working)
                .setCancelable(false)
                .show();
        Dialogs.style(wait, theme);
        new Thread(() -> {
            ProjectSources sources = null;
            T result = null;
            Throwable failure = null;
            try {
                sources = ProjectSources.read(activity, request.root, request.open);
                result = work.run(sources);
            } catch (Throwable t) {
                failure = t;
            }
            final ProjectSources read = sources;
            final T value = result;
            final Throwable error = failure;
            callback.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                wait.dismiss();
                if (error != null) {
                    message(activity.getString(R.string.refactor_failed, String.valueOf(error.getMessage())));
                } else {
                    done.accept(read, value);
                }
            });
        }, "refactoring").start();
    }

    private void toast(int text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    private void message(String text) {
        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(activity)
                .setTitle(R.string.refactor_not_possible)
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .show();
        Dialogs.style(dialog, callback.getTheme());
    }

    private String explain(Refactoring r) {
        switch (r.refusal) {
            case LIBRARY: return activity.getString(R.string.refactor_refused_library, r.detail);
            case CONFLICT: return activity.getString(R.string.refactor_refused_conflict, r.detail);
            case CHANGES_MEANING: return activity.getString(R.string.refactor_refused_meaning, r.detail);
            case EVALUATED_ELSEWHERE: return activity.getString(R.string.refactor_refused_elsewhere);
            case SEVERAL_RESULTS: return activity.getString(R.string.refactor_refused_results, r.detail);
            case EARLY_EXIT: return activity.getString(R.string.refactor_refused_exit);
            case CANNOT_INLINE: return activity.getString(R.string.refactor_refused_inline, r.detail);
            default: return activity.getString(R.string.refactor_refused_nothing);
        }
    }

    /** Asks for a name, and does not close on one the language has no use for. */
    private void askName(int title, int hint, String initial, java.util.function.Consumer<String> then) {
        AppTheme theme = callback.getTheme();
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setText(initial);
        input.setHint(hint);
        input.setTextColor(theme.text);
        input.setHintTextColor(theme.textDim);
        input.setSelection(0, initial.length());
        int pad = callback.dp(16);
        input.setPadding(pad, pad, pad, pad);
        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(activity)
                .setTitle(title)
                .setView(input)
                .setPositiveButton(R.string.refactor_continue, null)
                .setNegativeButton(R.string.dialog_cancel, null)
                .show();
        Dialogs.style(dialog, theme);
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = input.getText().toString().trim();
            if (!NameSearch.isIdentifier(name)) {
                input.setError(activity.getString(R.string.toast_invalid_identifier));
                return;
            }
            dialog.dismiss();
            then.accept(name);
        });
    }

    private void showRenameDialog(String currentName) {
        Request request = request();
        if (request == null) return;
        if (currentName.isEmpty()) { toast(R.string.refactor_refused_nothing); return; }
        askName(R.string.refactor_rename_title, R.string.refactor_rename_hint, currentName, newName -> {
            if (newName.equals(currentName)) return;
            inBackground(request, sources -> request.isKotlin()
                            ? Refactoring.byName(java.util.Collections.emptyList())
                            : JavaRename.plan(sources.platform, sources.java, request.file, request.from, newName),
                    (sources, plan) -> {
                        if (!plan.possible()) { message(explain(plan)); return; }
                        previewRename(request, sources, plan, currentName, newName);
                    });
        });
    }

    /** One line of a preview or of a list of usages. */
    private static final class Hit {
        final File file;
        final int start;
        final int end;
        final String line;
        final int number;
        /** Found by its spelling alone, so the user decides. */
        final boolean guess;
        boolean chosen;

        Hit(File file, String text, int start, int end, boolean guess, boolean chosen) {
            this.file = file;
            this.start = start;
            this.end = end;
            this.guess = guess;
            this.chosen = chosen;
            number = Refactoring.lineOf(text, start);
            int from = text.lastIndexOf('\n', start - 1) + 1;
            int to = text.indexOf('\n', start);
            line = text.substring(from, to < 0 ? text.length() : to).trim();
        }
    }

    private void previewRename(Request request, ProjectSources sources, Refactoring plan,
                               String oldName, String newName) {
        java.util.List<Hit> hits = new java.util.ArrayList<>();
        java.util.Set<File> files = new java.util.LinkedHashSet<>();
        for (Refactoring.Edit e : plan.edits) {
            hits.add(new Hit(e.file, sources.java.get(e.file), e.start, e.end, false, true));
            files.add(e.file);
        }
        // Kotlin is matched by spelling. From a Kotlin file the open file is
        // almost certainly meant; everything else waits for the user's tick.
        addGuesses(hits, sources.kotlin, oldName, true, request);
        if (request.isKotlin()) addGuesses(hits, sources.java, oldName, false, request);
        if (hits.isEmpty()) { message(activity.getString(R.string.refactor_refused_nothing)); return; }

        String title = request.isKotlin()
                ? activity.getString(R.string.refactor_preview_by_name, oldName, newName)
                : activity.getString(R.string.refactor_preview, plan.edits.size(), files.size());
        if (plan.renameTo != null) {
            title += "\n" + plan.renameFrom.getName() + " → " + plan.renameTo.getName();
        }
        if (!plan.unresolved.isEmpty()) {
            title += "\n" + activity.getString(R.string.refactor_preview_unresolved, plan.unresolved.size());
        }
        android.widget.ListView list = new android.widget.ListView(activity);
        HitAdapter adapter = new HitAdapter(hits, true);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, position, id) -> {
            Hit hit = hits.get(position);
            if (!hit.guess) return;
            hit.chosen = !hit.chosen;
            adapter.notifyDataSetChanged();
        });
        AppTheme theme = callback.getTheme();
        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(activity)
                .setCustomTitle(heading(title))
                .setView(list)
                .setPositiveButton(R.string.refactor_rename, (d, w) -> {
                    java.util.List<Refactoring.Edit> edits = new java.util.ArrayList<>(plan.edits);
                    for (Hit h : hits) {
                        if (h.guess && h.chosen) edits.add(new Refactoring.Edit(h.file, h.start, h.end, newName));
                    }
                    if (edits.isEmpty()) return;
                    apply(sources, plan.with(edits), oldName + " → " + newName);
                })
                .setNegativeButton(R.string.dialog_cancel, null)
                .show();
        Dialogs.style(dialog, theme);
    }

    private void addGuesses(java.util.List<Hit> hits, java.util.Map<File, String> sources, String name,
                            boolean kotlin, Request request) {
        for (java.util.Map.Entry<File, String> e : sources.entrySet()) {
            for (int at : NameSearch.find(e.getValue(), name, kotlin)) {
                hits.add(new Hit(e.getKey(), e.getValue(), at, at + name.length(), true,
                        e.getKey().equals(request.file)));
            }
        }
    }

    private void apply(ProjectSources sources, Refactoring plan, String label) {
        java.util.Map<File, String> before = new java.util.LinkedHashMap<>();
        for (Refactoring.Edit e : plan.edits) before.put(e.file, sources.textOf(e.file));
        if (callback.apply(before, plan, label)) {
            Toast.makeText(activity, activity.getString(R.string.refactor_applied,
                    plan.edits.size(), before.size()), Toast.LENGTH_SHORT).show();
            callback.refreshProblemsAsync();
        } else {
            message(activity.getString(R.string.refactor_changed_meanwhile));
        }
    }

    private void showExtractDialog(boolean method) {
        Request request = request();
        if (request == null) return;
        if (request.isKotlin()) { toast(R.string.refactor_java_only); return; }
        if (request.from == request.to) {
            toast(method ? R.string.toast_select_code_block : R.string.toast_select_expression);
            return;
        }
        askName(method ? R.string.refactor_extract_method_title : R.string.refactor_extract_variable_title,
                method ? R.string.refactor_extract_method_hint : R.string.refactor_extract_variable_hint, "",
                name -> inBackground(request, sources -> method
                                ? JavaExtract.method(sources.platform, sources.java, request.file,
                                        request.from, request.to, name)
                                : JavaExtract.variable(sources.platform, sources.java, request.file,
                                        request.from, request.to, name),
                        (sources, plan) -> finish(sources, plan, activity.getString(method
                                ? R.string.refactor_extract_method : R.string.refactor_extract_variable))));
    }

    private void inlineMethod() {
        Request request = request();
        if (request == null) return;
        if (request.isKotlin()) { toast(R.string.refactor_java_only); return; }
        inBackground(request, sources -> JavaExtract.inline(sources.platform, sources.java,
                        request.file, request.from),
                (sources, plan) -> finish(sources, plan, activity.getString(R.string.refactor_inline_title)));
    }

    private void finish(ProjectSources sources, Refactoring plan, String label) {
        if (plan.possible()) apply(sources, plan, label);
        else message(explain(plan));
    }

    private void findUsages(String name) {
        Request request = request();
        if (request == null) return;
        if (name.isEmpty()) { toast(R.string.refactor_refused_nothing); return; }
        inBackground(request, sources -> {
            java.util.List<Hit> hits = new java.util.ArrayList<>();
            java.util.List<JavaIndex.Occurrence> bound = request.isKotlin() ? null
                    : JavaRename.usages(sources.platform, sources.java, request.file, request.from);
            if (bound != null) {
                for (JavaIndex.Occurrence o : bound) {
                    hits.add(new Hit(o.file, sources.java.get(o.file), o.start, o.end, false, false));
                }
            } else {
                addGuesses(hits, sources.java, name, false, request);
            }
            addGuesses(hits, sources.kotlin, name, true, request);
            return hits;
        }, (sources, hits) -> {
            if (hits.isEmpty()) {
                Toast.makeText(activity, activity.getString(R.string.toast_no_usages, name), Toast.LENGTH_SHORT).show();
                return;
            }
            android.widget.ListView list = new android.widget.ListView(activity);
            list.setAdapter(new HitAdapter(hits, false));
            androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(activity)
                    .setCustomTitle(heading(activity.getString(R.string.refactor_usages_title, name, hits.size())))
                    .setView(list)
                    .setNegativeButton(android.R.string.ok, null)
                    .show();
            Dialogs.style(dialog, callback.getTheme());
            list.setOnItemClickListener((p, v, position, id) -> {
                dialog.dismiss();
                Hit hit = hits.get(position);
                callback.openAt(hit.file, hit.start, hit.end);
            });
        });
    }

    /** A title that may run to several lines, which the stock one cuts off. */
    private android.view.View heading(String text) {
        android.widget.TextView view = new android.widget.TextView(activity);
        view.setText(text);
        view.setTextSize(16);
        view.setTextColor(callback.getTheme().text);
        view.setPadding(callback.dp(20), callback.dp(18), callback.dp(20), callback.dp(10));
        return view;
    }

    private final class HitAdapter extends android.widget.BaseAdapter {
        private final java.util.List<Hit> hits;
        private final boolean checks;

        HitAdapter(java.util.List<Hit> hits, boolean checks) {
            this.hits = hits;
            this.checks = checks;
        }

        @Override public int getCount() { return hits.size(); }
        @Override public Object getItem(int position) { return hits.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public android.view.View getView(int position, android.view.View recycled, android.view.ViewGroup parent) {
            AppTheme theme = callback.getTheme();
            android.widget.CheckedTextView row = (android.widget.CheckedTextView) recycled;
            if (row == null) {
                row = new android.widget.CheckedTextView(activity);
                row.setPadding(callback.dp(20), callback.dp(8), callback.dp(16), callback.dp(8));
                row.setTextSize(13);
                row.setMaxLines(3);
                row.setTextColor(theme.text);
                row.setMinHeight(callback.dp(48));
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setCheckMarkTintList(android.content.res.ColorStateList.valueOf(theme.accent));
            }
            Hit hit = hits.get(position);
            String place = hit.file.getName() + ":" + hit.number
                    + (hit.guess ? "  " + activity.getString(R.string.refactor_by_name) : "");
            android.text.SpannableString text = new android.text.SpannableString(place + "\n" + hit.line);
            text.setSpan(new android.text.style.ForegroundColorSpan(theme.textDim), 0, place.length(), 0);
            text.setSpan(new android.text.style.TypefaceSpan("monospace"), place.length(), text.length(), 0);
            row.setText(text);
            if (checks) {
                android.util.TypedValue mark = new android.util.TypedValue();
                activity.getTheme().resolveAttribute(android.R.attr.listChoiceIndicatorMultiple, mark, true);
                row.setCheckMarkDrawable(mark.resourceId);
                row.setChecked(hit.chosen);
                row.setAlpha(hit.guess ? 1f : 0.8f);
            }
            return row;
        }
    }

    public void organizeImports() {
        CodeEditor ed = ws.activeEditor;
        if (ed == null) return;
        String source = ed.getText().toString();
        String organized = com.ccs.javadroid.util.AutoImportHelper.organizeImports(source);
        if (!organized.equals(source)) {
            snapshotBeforeRefactor("Before organize imports");
            ed.setText(organized);
            Toast.makeText(activity, R.string.refactor_imports_organized, Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(activity, R.string.refactor_imports_already_organized, Toast.LENGTH_SHORT).show();
        }
    }

    public static class FieldInfo {
        public final String type;
        public final String name;
        public FieldInfo(String type, String name) { this.type = type; this.name = name; }
    }

    /**
     * The instance fields of the primary type.
     *
     * <p>Scoped to that type's own body at brace depth zero, so a nested class's
     * fields and any local variable stay out of it. Static members are skipped:
     * a constant has no business in a constructor, a getter or an equals.</p>
     */
    private java.util.List<FieldInfo> parseFields(String source) {
        java.util.List<FieldInfo> fields = new java.util.ArrayList<>();
        String clean = com.ccs.javadroid.tools.refactor.ImplementMethodsHelper.blankOut(source);
        com.ccs.javadroid.tools.refactor.ImplementMethodsHelper.TypeDecl decl =
                com.ccs.javadroid.tools.refactor.ImplementMethodsHelper.primaryType(source);

        int from = (decl != null && decl.bodyStart >= 0) ? decl.bodyStart : 0;
        int to = (decl != null && decl.bodyEnd > from) ? decl.bodyEnd : clean.length();

        java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                "^\\s*((?:(?:public|protected|private|static|final|transient|volatile)\\s+)*)"
                        + "([\\w$.<>\\[\\],\\s?]+?)\\s+([\\w$]+)\\s*(?:=.*)?$",
                java.util.regex.Pattern.DOTALL);

        int depth = 0, start = from;
        for (int i = from; i < to && i < clean.length(); i++) {
            char c = clean.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                if (--depth == 0) start = i + 1;
            } else if (c == ';' && depth == 0) {
                String member = source.substring(start, i);
                start = i + 1;
                if (member.indexOf('(') >= 0) continue;            // a method or constructor
                java.util.regex.Matcher m = p.matcher(member.trim());
                if (!m.matches()) continue;
                if (m.group(1).contains("static")) continue;
                String type = m.group(2).trim().replaceAll("\\s+", " ");
                if (type.isEmpty() || type.equals("return")) continue;
                fields.add(new FieldInfo(type, m.group(3)));
            }
        }
        return fields;
    }

    private String capitalize(String str) {
        if (str == null || str.isEmpty()) return "";
        return Character.toUpperCase(str.charAt(0)) + str.substring(1);
    }

    /**
     * Places generated members at the end of the primary type's body.
     *
     * <p>Not before the last {@code }} in the file: with a nested class, an enum
     * after the main type, or a trailing comment holding a brace, that lands the
     * code in the wrong place — or outside every type.</p>
     */
    private void insertCodeIntoClass(CodeEditor ed, String codeToInsert) {
        String source = ed.getText().toString();
        snapshotBeforeRefactor("Before generate code");
        int at = -1;
        try {
            com.ccs.javadroid.tools.refactor.ImplementMethodsHelper.TypeDecl decl =
                    com.ccs.javadroid.tools.refactor.ImplementMethodsHelper.primaryType(source);
            if (decl != null && decl.bodyEnd > 0 && decl.bodyEnd <= source.length()) at = decl.bodyEnd;
        } catch (Throwable ignored) {
        }
        if (at < 0) at = source.lastIndexOf('}');
        if (at >= 0) {
            ed.setText(source.substring(0, at) + "\n" + codeToInsert + source.substring(at));
        } else {
            ed.setText(source + "\n" + codeToInsert);
        }
    }

    private void snapshotBeforeRefactor(String label) {
        FileTab tab = ws.tabs().getActiveTab();
        if (tab == null || tab.file == null || ws.activeEditor == null) return;
        com.ccs.javadroid.util.LocalHistoryManager.saveSnapshot(
                activity, tab.file, ws.activeEditor.getText().toString(), label);
    }

    public void showGenerateDialog() {
        CodeEditor ed = ws.activeEditor;
        if (ed == null) return;
        AppTheme theme = callback.getTheme();

        String[] options = {
                "Constructor…",
                activity.getString(R.string.generate_constructor_no_arg),
                "Getters",
                "Setters",
                "Getters and Setters",
                "toString()",
                "equals() and hashCode()"
        };

        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(activity)
                .setTitle("Generate Boilerplate")
                .setItems(options, (d, which) -> {
                    String source = ed.getText().toString();
                    java.util.List<FieldInfo> fields = parseFields(source);

                    if (which == 1) {
                        // No-arg constructor directly
                        generateBoilerplate(ed, which, source, java.util.Collections.emptyList());
                        return;
                    }

                    if ((which >= 2 && which <= 4) && fields.isEmpty()) {
                        Toast.makeText(activity, R.string.generate_no_fields, Toast.LENGTH_SHORT).show();
                        return;
                    }

                    if (fields.isEmpty()) {
                        generateBoilerplate(ed, which, source, java.util.Collections.emptyList());
                        return;
                    }

                    boolean allowEmpty = (which == 0 || which == 5 || which == 6);
                    pickFields(fields, allowEmpty, chosen -> generateBoilerplate(ed, which, source, chosen));
                })
                .show();
        Dialogs.style(dialog, theme);
    }

    private interface FieldsChosen {
        void onChosen(java.util.List<FieldInfo> fields);
    }

    /**
     * Asks which fields the generated members should cover.
     *
     * <p>All ticked to begin with: covering every field is the common case, and
     * unticking two is less work than ticking eight.</p>
     */
    private void pickFields(java.util.List<FieldInfo> fields, boolean allowEmpty, FieldsChosen then) {
        AppTheme theme = callback.getTheme();
        CharSequence[] labels = new CharSequence[fields.size()];
        boolean[] checked = new boolean[fields.size()];
        for (int i = 0; i < fields.size(); i++) {
            labels[i] = fields.get(i).name + " : " + fields.get(i).type;
            checked[i] = true;
        }
        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(activity)
                .setTitle(R.string.generate_pick_fields_title)
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(R.string.implement_generate, (d, w) -> {
                    java.util.List<FieldInfo> chosen = new java.util.ArrayList<>();
                    for (int i = 0; i < fields.size(); i++) {
                        if (checked[i]) chosen.add(fields.get(i));
                    }
                    if (chosen.isEmpty() && !allowEmpty) {
                        Toast.makeText(activity, R.string.generate_none_selected, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    then.onChosen(chosen);
                })
                .setNeutralButton(R.string.generate_select_none, (d, w) -> {
                    if (allowEmpty) {
                        then.onChosen(new java.util.ArrayList<>());
                    } else {
                        Toast.makeText(activity, R.string.generate_none_selected, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        Dialogs.style(dialog, theme);
    }

    private void generateBoilerplate(CodeEditor ed, int which, String source,
                                     java.util.List<FieldInfo> fields) {
        com.ccs.javadroid.tools.refactor.ImplementMethodsHelper.TypeDecl decl =
                com.ccs.javadroid.tools.refactor.ImplementMethodsHelper.primaryType(source);
        String className = (decl != null && !decl.name.isEmpty()) ? decl.name : "MyClass";

        StringBuilder code = new StringBuilder();
        switch (which) {
            case 0:
                code.append(buildConstructor(className, fields));
                break;

            case 1:
                code.append(buildConstructor(className, java.util.Collections.emptyList()));
                break;

            case 2:
                for (FieldInfo f : fields) code.append(getter(f));
                break;

            case 3:
                for (FieldInfo f : fields) code.append(setter(f));
                break;

            case 4:
                for (FieldInfo f : fields) code.append(getter(f)).append(setter(f));
                break;

            case 5:
                code.append(buildToString(className, fields));
                break;

            case 6:
                code.append(buildEqualsAndHashCode(className, fields));
                break;
        }

        insertCodeIntoClass(ed, code.toString());
        callback.refreshProblemsAsync();
        Toast.makeText(activity, R.string.generate_done, Toast.LENGTH_SHORT).show();
    }

    public static String buildConstructor(String className, java.util.List<FieldInfo> fields) {
        StringBuilder code = new StringBuilder();
        code.append("    public ").append(className).append("(");
        if (fields != null) {
            for (int i = 0; i < fields.size(); i++) {
                if (i > 0) code.append(", ");
                code.append(fields.get(i).type).append(" ").append(fields.get(i).name);
            }
        }
        code.append(") {\n");
        if (fields != null) {
            for (FieldInfo f : fields) {
                code.append("        this.").append(f.name).append(" = ").append(f.name).append(";\n");
            }
        }
        code.append("    }\n\n");
        return code.toString();
    }

    public static String buildToString(String className, java.util.List<FieldInfo> fields) {
        StringBuilder code = new StringBuilder();
        code.append("    @Override\n    public String toString() {\n");
        if (fields == null || fields.isEmpty()) {
            code.append("        return \"").append(className).append("{}\";\n    }\n\n");
            return code.toString();
        }
        code.append("        return \"").append(className).append("{\" +\n");
        for (int i = 0; i < fields.size(); i++) {
            FieldInfo f = fields.get(i);
            code.append("                \"").append(i > 0 ? ", " : "").append(f.name);
            if (f.type.equals("String") || f.type.equals("char") || f.type.equals("Character")) {
                code.append("='\" + ").append(f.name).append(" + '\\'' +\n");
            } else if (f.type.endsWith("[][]")) {
                code.append("=\" + java.util.Arrays.deepToString(").append(f.name).append(") +\n");
            } else if (f.type.endsWith("[]")) {
                code.append("=\" + java.util.Arrays.toString(").append(f.name).append(") +\n");
            } else {
                code.append("=\" + ").append(f.name).append(" +\n");
            }
        }
        code.append("                '}';\n    }\n\n");
        return code.toString();
    }

    public static String buildEqualsAndHashCode(String className, java.util.List<FieldInfo> fields) {
        StringBuilder code = new StringBuilder();
        code.append("    @Override\n    public boolean equals(Object o) {\n")
            .append("        if (this == o) return true;\n")
            .append("        if (o == null || getClass() != o.getClass()) return false;\n");

        if (fields == null || fields.isEmpty()) {
            code.append("        return true;\n    }\n\n")
                .append("    @Override\n    public int hashCode() {\n")
                .append("        return 0;\n    }\n\n");
            return code.toString();
        }

        code.append("        ").append(className).append(" that = (").append(className).append(") o;\n");
        for (FieldInfo f : fields) {
            if (isPrimitive(f.type) && !f.type.equals("float") && !f.type.equals("double")) {
                code.append("        if (").append(f.name).append(" != that.").append(f.name)
                    .append(") return false;\n");
            } else if (f.type.equals("float") || f.type.equals("double")) {
                String box = f.type.equals("float") ? "Float" : "Double";
                code.append("        if (").append(box).append(".compare(").append(f.name)
                    .append(", that.").append(f.name).append(") != 0) return false;\n");
            } else if (f.type.endsWith("[][]")) {
                code.append("        if (!java.util.Arrays.deepEquals(").append(f.name)
                    .append(", that.").append(f.name).append(")) return false;\n");
            } else if (f.type.endsWith("[]")) {
                code.append("        if (!java.util.Arrays.equals(").append(f.name)
                    .append(", that.").append(f.name).append(")) return false;\n");
            } else {
                code.append("        if (!java.util.Objects.equals(").append(f.name)
                    .append(", that.").append(f.name).append(")) return false;\n");
            }
        }
        code.append("        return true;\n    }\n\n")
            .append("    @Override\n    public int hashCode() {\n")
            .append("        return java.util.Objects.hash(");
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) code.append(", ");
            FieldInfo f = fields.get(i);
            if (f.type.endsWith("[][]")) {
                code.append("java.util.Arrays.deepHashCode(").append(f.name).append(")");
            } else if (f.type.endsWith("[]")) {
                code.append("java.util.Arrays.hashCode(").append(f.name).append(")");
            } else {
                code.append(f.name);
            }
        }
        code.append(");\n    }\n\n");
        return code.toString();
    }

    private String getter(FieldInfo f) {
        String name = (f.type.equals("boolean") ? "is" : "get") + capitalize(f.name);
        return "    public " + f.type + " " + name + "() {\n"
                + "        return " + f.name + ";\n    }\n\n";
    }

    private String setter(FieldInfo f) {
        return "    public void set" + capitalize(f.name) + "(" + f.type + " " + f.name + ") {\n"
                + "        this." + f.name + " = " + f.name + ";\n    }\n\n";
    }

    private static boolean isPrimitive(String type) {
        switch (type) {
            case "boolean": case "byte": case "short": case "char":
            case "int": case "long": case "float": case "double":
                return true;
            default:
                return false;
        }
    }

    private void showImplementMethodsDialog() {
        CodeEditor ed = ws.activeEditor;
        if (ed == null) return;

        String source = ed.getText().toString();
        FileTab tab = ws.tabs().getActiveTab();
        File currentFile = tab != null ? tab.file : null;
        ProjectManager pm = callback.getProjectManager();
        File root = pm != null ? pm.getProjectDir() : null;

        final java.util.List<com.ccs.javadroid.tools.refactor.ImplementMethodsHelper.Stub> stubs;
        try {
            stubs = com.ccs.javadroid.tools.refactor.ImplementMethodsHelper
                    .missingMethods(source, currentFile, root);
        } catch (Throwable t) {
            Toast.makeText(activity, activity.getString(R.string.implement_failed, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (stubs.isEmpty()) {
            Toast.makeText(activity, R.string.implement_nothing_missing, Toast.LENGTH_SHORT).show();
            return;
        }

        // Everything is ticked by default: implementing all of them is the usual
        // intent, and unticking is cheaper than hunting for the one that matters.
        AppTheme theme = callback.getTheme();
        CharSequence[] labels = new CharSequence[stubs.size()];
        boolean[] checked = new boolean[stubs.size()];
        for (int i = 0; i < stubs.size(); i++) {
            labels[i] = stubs.get(i).display;
            checked[i] = true;
        }

        androidx.appcompat.app.AlertDialog dialog = Dialogs.rounded(activity)
                .setTitle(R.string.implement_pick_title)
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(R.string.implement_generate, (d, w) -> {
                    StringBuilder code = new StringBuilder();
                    int count = 0;
                    for (int i = 0; i < stubs.size(); i++) {
                        if (!checked[i]) continue;
                        if (count > 0) code.append('\n');
                        code.append(stubs.get(i).code);
                        count++;
                    }
                    if (count == 0) return;
                    insertCodeIntoClass(ed, code.toString());
                    callback.refreshProblemsAsync();
                    Toast.makeText(activity,
                            activity.getResources().getQuantityString(R.plurals.implement_generated, count, count),
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        Dialogs.style(dialog, theme);
    }
}
