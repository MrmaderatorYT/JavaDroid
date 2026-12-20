package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import com.ccs.javadroid.util.languages.CppLanguage;
import com.ccs.javadroid.util.languages.GradleLanguage;
import com.ccs.javadroid.util.languages.KotlinLanguage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import io.github.rosemoe.sora.lang.Language;
import io.github.rosemoe.sora.lang.completion.CompletionItem;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;

/**
 * The same popup in the files that are not Java: a C++ source, a Kotlin file
 * and a build script, each opened the way the app opens it — with the file and
 * the project it belongs to — in a real editor on a real device.
 *
 * <p>Nothing of the user's is touched: the project is an empty folder in the
 * cache, and the record of picked suggestions lives in memory.</p>
 */
public class OtherLanguagesInstrumentedTest {

    private static final long TIMEOUT_MS = 10_000;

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
            editor.getComponent(EditorAutoCompletion.class).setEnabled(true);
            editor.requestFocus();
        });
        CompletionServices.start(context);
        await("picking history", () -> UsageStats.current() != null);
        usersStats = UsageStats.current();
        UsageStats.install(new UsageStats(null));
        CompletionSettings.parameterHints = false;
        CompletionSettings.tidyImports = false;
    }

    @After
    public void tearDown() {
        if (usersStats != null) UsageStats.install(usersStats);
        if (activity != null) {
            onUi(() -> activity.finish());
        }
        if (root != null) deleteTree(root);
    }

    // ── Gradle ──────────────────────────────────────────────────────────────

    @Test
    public void aBuildScriptOffersWhatItsBlockTakes() throws Exception {
        File script = new File(root, "build.gradle");
        open(new GradleLanguage(activity, script, root), "dependencies {\n    |\n}\n");
        type("testImpl");
        awaitFirst("testImplementation");
        key(KeyEvent.KEYCODE_ENTER);
        assertEquals("    testImplementation ''", line(1));
        assertEquals("the caret waits inside the quotes", "    testImplementation '".length(), column());
        assertFalse("the list closes once a suggestion is taken", window().isShowing());
    }

    @Test
    public void aKotlinScriptIsWrittenInItsOwnDialect() throws Exception {
        File script = new File(root, "build.gradle.kts");
        open(new GradleLanguage(activity, script, root), "dependencies {\n    |\n}\n");
        type("testImpl");
        awaitFirst("testImplementation");
        key(KeyEvent.KEYCODE_ENTER);
        assertEquals("    testImplementation(\"\")", line(1));
        assertEquals("    testImplementation(\"".length(), column());
    }

    // ── C and C++ ───────────────────────────────────────────────────────────

    @Test
    public void aCppMemberCallGetsItsParentheses() throws Exception {
        File source = new File(root, "main.cpp");
        open(new CppLanguage(activity, source, root),
                "#include <vector>\n\nint main() {\n    std::vector<int> values;\n    |\n}\n");
        type("values.push_b");
        awaitFirst("push_back");
        key(KeyEvent.KEYCODE_ENTER);
        assertEquals("    values.push_back()", line(4));
        assertEquals("the caret waits between the parentheses", "    values.push_back(".length(), column());
    }

    @Test
    public void aCFunctionBringsItsInclude() throws Exception {
        File source = new File(root, "main.c");
        open(new CppLanguage(activity, source, root), "int main(void) {\n    |\n    return 0;\n}\n");
        type("strle");
        awaitFirst("strlen");
        key(KeyEvent.KEYCODE_ENTER);
        assertTrue(text(), text().startsWith("#include <string.h>\n"));
        assertTrue(text(), text().contains("    strlen()"));
    }

    // ── Kotlin ──────────────────────────────────────────────────────────────

    @Test
    public void aKotlinCallGetsItsParentheses() throws Exception {
        File source = new File(root, "Main.kt");
        open(new KotlinLanguage(activity, source, root),
                "fun main() {\n    val greeting = \"hello\"\n    |\n}\n");
        type("greeting.uppe");
        awaitFirst("uppercase");
        key(KeyEvent.KEYCODE_ENTER);
        assertEquals("    greeting.uppercase()", line(2));
        assertFalse("the list closes once a suggestion is taken", window().isShowing());
    }

    @Test
    public void aKotlinClassThatIsNotImportedBringsItsImport() throws Exception {
        File source = new File(root, "Main.kt");
        open(new KotlinLanguage(activity, source, root),
                "package demo\n\nfun main() {\n    |\n}\n");
        type("ConcurrentHashM");
        awaitFirst("ConcurrentHashMap");
        key(KeyEvent.KEYCODE_ENTER);
        assertTrue(text(), text().startsWith(
                "package demo\n\nimport java.util.concurrent.ConcurrentHashMap\n"));
        assertFalse("a Kotlin import has no semicolon", text().contains("ConcurrentHashMap;"));
    }

    @Test
    public void aKotlinClassInAnExpressionBecomesAConstructorCall() throws Exception {
        File source = new File(root, "Main.kt");
        open(new KotlinLanguage(activity, source, root), "fun main() {\n    val text = |\n}\n");
        type("StringBuil");
        awaitFirst("StringBuilder");
        key(KeyEvent.KEYCODE_ENTER);
        assertEquals("    val text = StringBuilder()", line(1));
        assertEquals("the caret waits between the parentheses", "    val text = StringBuilder(".length(), column());
    }

    @Test
    public void aNewKotlinClassIsNamedAfterItsFile() throws Exception {
        File source = new File(root, "UserRepository.kt");
        open(new KotlinLanguage(activity, source, root), "package demo\n\nclass |\n");
        type("U");
        await("the file's name among the suggestions", () -> {
            for (CompletionItem item : window().items()) {
                if (name(item).equals("UserRepository")) return true;
            }
            return false;
        });
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    /** Puts the text in the editor with the caret at the {@code |}. */
    private void open(Language language, String marked) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        onUi(() -> {
            editor.setEditorLanguage(language);
            editor.setText(text);
            CharPosition at = editor.getText().getIndexer().getCharPosition(caret);
            editor.setSelection(at.line, at.column);
        });
        instrumentation.waitForIdleSync();
    }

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

    private static String name(CompletionItem item) {
        return item instanceof CandidateItem ? ((CandidateItem) item).candidate().name : String.valueOf(item.label);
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
                    + "; text: " + text(), timedOut);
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
