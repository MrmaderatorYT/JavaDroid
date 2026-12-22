package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.ViewGroup;

import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.javadroid.ui.CreditsActivity;
import com.ccs.javadroid.util.AppPreferences;
import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.EditorSettingsApplier;
import com.ccs.javadroid.util.languages.AstJavaLanguage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import io.github.rosemoe.sora.event.SelectionChangeEvent;
import io.github.rosemoe.sora.lang.completion.CompletionItem;
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticDetail;
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion;
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;
import io.github.rosemoe.sora.widget.component.EditorDiagnosticTooltipWindow;

/**
 * The completion list and the parameter hint as they behave in a real editor
 * on a real device: what Enter, Tab, the arrows and Escape do, that templates
 * expand, that imports arrive, and that neither popup ever takes the focus —
 * and with it the keyboard — away from the editor.
 *
 * <p>The editor is set up the way the app sets its own up, in an activity of
 * the app that is borrowed for its window. Nothing of the user's is touched:
 * the project is an empty folder in the cache, and the record of picked
 * suggestions is swapped for one that lives in memory.</p>
 */
public class CompletionWindowInstrumentedTest {

    private static final long TIMEOUT_MS = 10_000;
    private static final String BEFORE = "package demo;\n\nclass Demo {\n    void run() {\n"
            + "        String name = \"x\";\n        int count = 1;\n";
    private static final String AFTER = "\n    }\n}\n";
    /** The empty line inside run(), where the tests type. */
    private static final int LINE = 6;
    private static final String INDENT = "        ";

    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Context context = instrumentation.getTargetContext();
    private Activity activity;
    private CodeEditor editor;
    private File root;
    private UsageStats usersStats;

    @Before
    public void setUp() throws Exception {
        root = Files.createTempDirectory(context.getCacheDir().toPath(), "completion-test-").toFile();
        Intent intent = new Intent(context, CreditsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity = instrumentation.startActivitySync(intent);
        onUi(() -> {
            activity.setShowWhenLocked(true);
            activity.setTurnScreenOn(true);
            editor = new CodeEditor(activity);
            activity.setContentView(editor, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            AppPreferences prefs = new AppPreferences(activity);
            EditorSettingsApplier.apply(editor, prefs, AppTheme.byId(prefs.getThemeId(), prefs));
            editor.setEditorLanguage(new AstJavaLanguage(activity, root));
            editor.getComponent(EditorAutoCompletion.class).setEnabled(true);
            editor.requestFocus();
        });
        // The app loads the user's picking history when completion starts.
        // Wait for it, so that it cannot replace the stand-in afterwards.
        await("picking history", () -> UsageStats.current() != null);
        usersStats = UsageStats.current();
        UsageStats.install(new UsageStats(null));
        CompletionSettings.parameterHints = true;
        CompletionSettings.tidyImports = false;
        setSource(INDENT);
    }

    @After
    public void tearDown() {
        if (usersStats != null) UsageStats.install(usersStats);
        if (activity != null) {
            onUi(() -> activity.finish());
        }
        if (root != null) deleteTree(root);
    }

    // ── Enter, Tab, arrows, Escape ──────────────────────────────────────────

    @Test
    public void enterAcceptsThePreselectedSuggestion() throws Exception {
        type("name.sub");
        awaitFirst("substring");
        key(KeyEvent.KEYCODE_ENTER);
        assertEquals(INDENT + "name.substring()", line(LINE));
        assertEquals("the caret waits between the parentheses",
                (INDENT + "name.substring(").length(), column());
        assertFalse("the list closes once a suggestion is taken", window().isShowing());
        assertEquals("no line was added", lineCount(BEFORE + INDENT + AFTER), lineCount(text()));
    }

    @Test
    public void tabReplacesTheWordUnderTheCaret() throws Exception {
        setSource(INDENT + "name.length();");
        onUi(() -> editor.setSelection(LINE, (INDENT + "name.").length()));
        type("isE");
        awaitFirst("isEmpty");
        key(KeyEvent.KEYCODE_TAB);
        assertEquals(INDENT + "name.isEmpty();", line(LINE));
    }

    @Test
    public void enterInsertsWhereTabWouldReplace() throws Exception {
        setSource(INDENT + "name.length();");
        onUi(() -> editor.setSelection(LINE, (INDENT + "name.").length()));
        type("isE");
        awaitFirst("isEmpty");
        key(KeyEvent.KEYCODE_ENTER);
        assertTrue("what stood after the caret is kept: " + line(LINE),
                line(LINE).startsWith(INDENT + "name.isEmpty()") && line(LINE).contains("length"));
    }

    @Test
    public void enterOnAWordTypedInFullIsJustEnter() throws Exception {
        type("count");
        awaitFirst("count");
        int lines = lineCount(text());
        key(KeyEvent.KEYCODE_ENTER);
        assertEquals(INDENT + "count", line(LINE));
        assertEquals("Enter went to the editor as a new line", lines + 1, lineCount(text()));
    }

    @Test
    public void arrowDownThenEnterTakesTheSecondSuggestion() throws Exception {
        type("name.sub");
        awaitFirst("substring");
        List<CompletionItem> items = items();
        assertTrue("more than one suggestion for name.sub", items.size() >= 2);
        String second = ((CandidateItem) items.get(1)).candidate().name;
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_ENTER);
        assertTrue(line(LINE), line(LINE).startsWith(INDENT + "name." + second + "("));
    }

    @Test
    public void escapeClosesTheListAndChangesNothing() throws Exception {
        type("name.sub");
        awaitFirst("substring");
        String before = text();
        key(KeyEvent.KEYCODE_ESCAPE);
        await("the list to close", () -> !window().isShowing());
        assertEquals(before, text());
    }

    // ── Templates ───────────────────────────────────────────────────────────

    @Test
    public void aLiveTemplateExpandsWithTheCaretInPlace() throws Exception {
        type("sout");
        awaitFirst("sout");
        key(KeyEvent.KEYCODE_ENTER);
        assertEquals(INDENT + "System.out.println();", line(LINE));
        assertEquals((INDENT + "System.out.println(").length(), column());
    }

    @Test
    public void aTemplatesPlaceholdersAreLinkedAndSteppedThrough() throws Exception {
        type("fori");
        awaitFirst("fori");
        key(KeyEvent.KEYCODE_ENTER);
        assertEquals(INDENT + "for (int i = 0; i < ; i++) {", line(LINE));
        assertTrue("the template is live", onUi(() -> editor.getSnippetController().isInSnippet()));

        // The first placeholder is selected: typing renames it everywhere.
        onUi(() -> editor.commitText("k"));
        assertEquals(INDENT + "for (int k = 0; k < ; k++) {", line(LINE));
        onUi(() -> {
            window().hide();
            editor.getSnippetController().shiftToNextTabStop();
            editor.commitText("10");
        });
        assertEquals(INDENT + "for (int k = 0; k < 10; k++) {", line(LINE));
    }

    // ── Imports ─────────────────────────────────────────────────────────────

    @Test
    public void aClassThatIsNotImportedBringsItsImport() throws Exception {
        type("ArrayL");
        awaitFirst("ArrayList");
        key(KeyEvent.KEYCODE_ENTER);
        assertTrue(text(), text().startsWith("package demo;\n\nimport java.util.ArrayList;\n"));
        int shifted = LINE + lineCount(text()) - lineCount(BEFORE + INDENT + AFTER);
        assertEquals(INDENT + "ArrayList", line(shifted));
        assertEquals("the caret stays after the name it completed",
                (INDENT + "ArrayList").length(), column());
    }

    @Test
    public void anIntentionIsAppliedAsOneStepThatUndoes() throws Exception {
        setSource(INDENT + "HashMap<String, String> map = null;");
        String before = text();
        int caret = before.indexOf("HashMap") + 3;
        List<Intentions.Intention> found = JavaCompletion.intentions(context, root, before, caret, caret);
        Intentions.Intention chosen = null;
        for (Intentions.Intention i : found) {
            if (i.kind == Intentions.Kind.IMPORT_CLASS && i.subject.equals("java.util.HashMap")) chosen = i;
        }
        assertNotNull("import java.util.HashMap is offered: " + found.size(), chosen);
        final Intentions.Intention intention = chosen;
        assertTrue(onUi(() -> IntentionApplier.apply(editor, intention, before)));
        assertTrue(text(), text().contains("\nimport java.util.HashMap;\n"));
        assertFalse("a stale snapshot is refused",
                onUi(() -> IntentionApplier.apply(editor, intention, before)));
        onUi(() -> editor.undo());
        assertEquals(before, text());
    }

    // ── Focus ───────────────────────────────────────────────────────────────

    @Test
    public void neitherPopupTakesTheFocusFromTheEditor() throws Exception {
        type("name.sub");
        awaitFirst("substring");
        assertTrue("the editor keeps the focus under the list", onUi(() -> editor.isFocused()));
        assertFalse("the list's window cannot take focus", onUi(() -> window().getPopup().isFocusable()));
        key(KeyEvent.KEYCODE_ENTER);
        await("the parameter hint", () -> ParameterHintWindow.isShowing(editor));
        assertTrue("the editor keeps the focus under the hint", onUi(() -> editor.isFocused()));
        assertSame(editor, onUi(() -> activity.getCurrentFocus()));
    }

    // ── Parameter hints ─────────────────────────────────────────────────────

    @Test
    public void theParameterHintFollowsTheArguments() throws Exception {
        type("name.substring(");
        await("the hint", () -> ParameterHintWindow.shownIn(editor) != null);
        ParameterInfo first = onUi(() -> ParameterHintWindow.shownIn(editor));
        assertEquals("both overloads of substring", 2, first.signatures.size());
        assertEquals(0, first.argumentIndex);

        type("1, ");
        await("the second argument", () -> {
            ParameterInfo info = ParameterHintWindow.shownIn(editor);
            return info != null && info.argumentIndex == 1 && info.best == 1;
        });

        type("2");
        onUi(() -> editor.setSelection(LINE, editor.getText().getColumnCount(LINE)));
        type(";");
        await("the hint to close outside the call", () -> !ParameterHintWindow.isShowing(editor));
    }

    @Test
    public void theHintCanBeAskedForAndDismissed() throws Exception {
        setSource(INDENT + "name.indexOf(\"x\", 0);");
        onUi(() -> editor.setSelection(LINE, (INDENT + "name.indexOf(\"x\", ").length()));
        assertNull("nothing shows merely because the caret is in a call",
                onUi(() -> ParameterHintWindow.shownIn(editor)));
        assertTrue(onUi(() -> ParameterHintWindow.show(editor)));
        await("the hint", () -> ParameterHintWindow.shownIn(editor) != null);
        assertEquals(1, onUi(() -> ParameterHintWindow.shownIn(editor)).argumentIndex);
        key(KeyEvent.KEYCODE_ESCAPE);
        await("Escape to close the hint", () -> !ParameterHintWindow.isShowing(editor));
    }

    // ── The message of a problem ────────────────────────────────────────────

    @Test
    public void typingOnALineWithAProblemDoesNotOpenItsMessage() throws Exception {
        markProblem();
        type("name.sub");
        awaitFirst("substring");
        assertFalse("no message over the suggestions", problem().isShowing());
        key(KeyEvent.KEYCODE_ESCAPE);
        type(" ");
        SystemClock.sleep(300);
        assertFalse("nor once they are closed", problem().isShowing());
    }

    @Test
    public void aTapOpensTheMessageAndTypingClosesIt() throws Exception {
        markProblem();
        onUi(() -> editor.setSelection(LINE, 2, SelectionChangeEvent.CAUSE_TAP));
        await("the message after a tap", () -> problem().isShowing());
        type("n");
        assertFalse("typing puts the message away", problem().isShowing());
    }

    @Test
    public void theSuggestionsTakeThePlaceOfAnOpenMessage() throws Exception {
        setSource(INDENT + "name.sub");
        markProblem();
        onUi(() -> editor.setSelection(LINE, (INDENT + "name.sub").length(), SelectionChangeEvent.CAUSE_TAP));
        await("the message after a tap", () -> problem().isShowing());
        onUi(() -> window().requireCompletion());
        awaitFirst("substring");
        assertFalse(problem().isShowing());
    }

    /** Reports a problem that covers the whole of the file, so the line typed on has one. */
    private void markProblem() {
        onUi(() -> {
            DiagnosticsContainer problems = new DiagnosticsContainer();
            problems.addDiagnostic(new DiagnosticRegion(0, 100_000, DiagnosticRegion.SEVERITY_WARNING, 1,
                    new DiagnosticDetail("a problem", null, null, null)));
            editor.setDiagnostics(problems);
        });
    }

    private EditorDiagnosticTooltipWindow problem() {
        return editor.getComponent(EditorDiagnosticTooltipWindow.class);
    }

    // ── Driving the editor ──────────────────────────────────────────────────

    private void setSource(String typedLine) {
        onUi(() -> {
            editor.setText(BEFORE + typedLine + AFTER);
            editor.setSelection(LINE, typedLine.length());
        });
        instrumentation.waitForIdleSync();
    }

    /** Types the way a keyboard does: one character at a time, through the input connection's path. */
    private void type(String text) {
        for (int i = 0; i < text.length(); i++) {
            final String c = String.valueOf(text.charAt(i));
            onUi(() -> editor.commitText(c));
            SystemClock.sleep(25);
        }
        instrumentation.waitForIdleSync();
    }

    private void key(int keyCode) {
        onUi(() -> {
            long now = SystemClock.uptimeMillis();
            editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
            editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
        });
        instrumentation.waitForIdleSync();
    }

    private IdeaCompletionWindow window() {
        return (IdeaCompletionWindow) editor.getComponent(EditorAutoCompletion.class);
    }

    private List<CompletionItem> items() {
        return onUi(() -> window().items());
    }

    /** Waits until the list is open with this suggestion on top. */
    private void awaitFirst(String name) throws Exception {
        try {
            await("\"" + name + "\" on top of the list", () -> {
                List<CompletionItem> items = window().items();
                return !items.isEmpty() && items.get(0) instanceof CandidateItem
                        && ((CandidateItem) items.get(0)).candidate().name.equals(name);
            });
        } catch (AssertionError timedOut) {
            StringBuilder shown = new StringBuilder();
            for (CompletionItem item : items()) shown.append(item.label).append(" | ");
            throw new AssertionError(timedOut.getMessage() + "; the list shows: " + shown
                    + "; line: " + line(LINE), timedOut);
        }
    }

    private String text() {
        return onUi(() -> editor.getText().toString());
    }

    private String line(int index) {
        return onUi(() -> editor.getText().getLineString(index));
    }

    private int column() {
        return onUi(() -> editor.getCursor().getLeftColumn());
    }

    private static int lineCount(String text) {
        return text.split("\n", -1).length;
    }

    private static void assertSame(Object expected, Object actual) {
        org.junit.Assert.assertSame(expected, actual);
    }

    private void onUi(Runnable action) {
        instrumentation.runOnMainSync(action);
    }

    private <T> T onUi(Callable<T> question) {
        AtomicReference<T> answer = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try {
                answer.set(question.call());
            } catch (Throwable t) {
                failure.set(t);
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
        return answer.get();
    }

    private void await(String what, Callable<Boolean> condition) throws Exception {
        long end = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        while (SystemClock.elapsedRealtime() < end) {
            if (Boolean.TRUE.equals(onUi(condition))) return;
            SystemClock.sleep(40);
        }
        fail("Timed out waiting for " + what);
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        file.delete();
    }
}
