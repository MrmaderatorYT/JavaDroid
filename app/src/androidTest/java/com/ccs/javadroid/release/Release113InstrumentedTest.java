package com.ccs.javadroid.release;

import static org.junit.Assert.*;

import android.content.Context;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.ccs.javadroid.analysis.JavaSeLiveAnalysis;
import com.ccs.javadroid.analysis.ProblemItem;
import com.ccs.javadroid.javase.JavaSeProjectRunner;
import com.ccs.javadroid.project.SampleRegistry;
import com.ccs.javadroid.swing.SwingBridge;
import com.ccs.javadroid.swing.SwingViewerActivity;
import com.ccs.javadroid.tools.compilers.ProjectCompiler;
import com.ccs.javadroid.tools.compilers.RunCancellation;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Real Java SE guest and Android bridge, with a disposable cache-only project. */
public class Release113InstrumentedTest {
    private static final long TIMEOUT_MS = 60_000;
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final StringBuffer output = new StringBuffer();
    private final AtomicInteger inputRequests = new AtomicInteger();
    private final AtomicReference<String> inputText = new AtomicReference<>();
    private volatile boolean finished;
    private File root;
    private final SwingBridge.WindowListener listener = new SwingBridge.WindowListener() {
        @Override public void onWindowUpdated(String title, Bitmap frame, int width, int height) { }
        @Override public void onWindowClosed() { }
        @Override public void onTextInputRequested(String text, boolean multiline) {
            inputText.set(text);
            inputRequests.incrementAndGet();
        }
    };
    private final ProjectCompiler.Callback callback = new ProjectCompiler.Callback() {
        @Override public void onProgress(String value) { output.append(value).append('\n'); }
        @Override public void onOutput(String value) { output.append(value); }
        @Override public void onResult(String value) { output.append(value).append('\n'); finished = true; }
        @Override public void onProblems(List<ProblemItem> problems) {
            for (ProblemItem p : problems) output.append(p.message).append('\n');
        }
    };

    @Before public void setUp() throws Exception {
        finishViewers();
        root = Files.createTempDirectory(context.getCacheDir().toPath(), "release113-").toFile();
        SwingBridge.reset();
        RunCancellation.beginRun();
    }

    @After public void tearDown() throws Exception {
        ProjectCompiler.stopCurrent();
        SwingBridge.reset();
        finishViewers();
        if (root != null) deleteTree(root);
    }

    private void start(String id) throws Exception {
        start(id, false);
    }

    private void start(String id, boolean art) throws Exception {
        SampleRegistry.SampleItem sample = SampleRegistry.get(id);
        assertNotNull(sample);
        File file = new File(root, "Main.java");
        Files.write(file.toPath(), sample.sourceCode.getBytes(StandardCharsets.UTF_8));
        if (art) ProjectCompiler.runSingleSource(context, sample.sourceCode, file, root, callback);
        else JavaSeProjectRunner.runSingleSource(context, sample.sourceCode, file, root, callback);
        await("Swing frame", () -> SwingBridge.isActive());
        // The viewer sets its own listener in onCreate. Wait for it to resume before
        // attaching the test listener, otherwise a late Activity launch replaces it.
        await("resumed Swing viewer", this::viewerResumed);
        SwingBridge.setListener(listener);
    }

    private interface Condition { boolean check() throws Exception; }
    private void await(String what, Condition condition) throws Exception {
        long end = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        while (SystemClock.elapsedRealtime() < end) {
            if (condition.check()) return;
            if (finished) fail("Run ended while waiting for " + what + ": " + output);
            SystemClock.sleep(50);
        }
        fail("Timed out waiting for " + what + ": " + output);
    }

    private void focus(int x, int y) throws Exception {
        int previous = inputRequests.get();
        SwingBridge.dispatchTouch(x, y);
        await("text input at " + x + "," + y, () -> inputRequests.get() > previous);
    }

    private void expectOutput(String text) throws Exception {
        await("output " + text, () -> output.toString().contains(text));
    }

    private void closeWindow() throws Exception {
        SwingBridge.dispatchClose();
        await("window close", () -> !SwingBridge.isActive());
        await("guest completion", () -> finished);
    }

    @Test public void calculatorAcceptsInputAndHandlesDivisionByZero() throws Exception {
        start("swing_calculator");
        focus(200, 30); SwingBridge.dispatchText("12");
        focus(200, 75); SwingBridge.dispatchText("3");
        SwingBridge.dispatchTouch(45, 130);
        expectOutput("Result: 15.0");
        focus(200, 75); SwingBridge.dispatchText("0");
        SwingBridge.dispatchTouch(320, 130);
        expectOutput("Cannot divide by zero");
        closeWindow();
    }

    @Test public void artCalculatorAcceptsInputAndExecutesListener() throws Exception {
        start("swing_calculator", true);
        focus(200, 30); SwingBridge.dispatchText("12");
        focus(200, 75); SwingBridge.dispatchText("3");
        SwingBridge.dispatchTouch(45, 130);
        expectOutput("Result: 15.0");
        closeWindow();
    }

    @Test public void viewerInputAndDoneRemainVisibleAboveKeyboard() throws Exception {
        start("swing_calculator", true);
        SwingViewerActivity viewer = resumedViewer();
        assertNotNull(viewer);
        // Restore the real Activity listener so it opens its actual input panel and IME.
        SwingBridge.setListener(viewer);
        SwingBridge.dispatchTouch(200, 30);
        await("keyboard and input panel", () -> {
            AtomicReference<Boolean> visible = new AtomicReference<>(false);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(viewer.getWindow().getDecorView());
                EditText input = viewer.findViewById(com.ccs.javadroid.R.id.swingTextInput);
                visible.set(insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())
                        && input != null && input.isShown());
            });
            return visible.get();
        });
        // IME visibility can precede the end of its insets animation.
        SystemClock.sleep(500);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();

        AtomicReference<String> layoutFailure = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            EditText input = viewer.findViewById(com.ccs.javadroid.R.id.swingTextInput);
            ViewGroup panel = (ViewGroup) input.getParent();
            Button done = null;
            for (int i = 0; i < panel.getChildCount(); i++) {
                View child = panel.getChildAt(i);
                if (child instanceof Button) done = (Button) child;
            }
            if (done == null) { layoutFailure.set("Done button missing"); return; }
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(viewer.getWindow().getDecorView());
            Point screen = new Point();
            viewer.getWindowManager().getDefaultDisplay().getRealSize(screen);
            int keyboardTop = screen.y - insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            int tolerance = (int) (2 * viewer.getResources().getDisplayMetrics().density + 0.5f);
            for (View view : new View[]{input, done}) {
                int[] position = new int[2];
                view.getLocationOnScreen(position);
                Rect visible = new Rect();
                if (!view.isShown() || !view.getGlobalVisibleRect(visible)
                        || visible.height() + tolerance < view.getHeight()
                        || visible.width() + tolerance < view.getWidth()
                        || position[1] + view.getHeight() > keyboardTop + tolerance) {
                    layoutFailure.set("Control hidden by keyboard: " + view.getClass().getSimpleName()
                            + " bottom=" + (position[1] + view.getHeight()) + " keyboardTop=" + keyboardTop);
                    return;
                }
            }
            if (!done.isClickable() || !done.performClick()) layoutFailure.set("Done button is not clickable");
        });
        assertNull(layoutFailure.get(), layoutFailure.get());
        await("input panel hidden by Done", () -> {
            AtomicReference<Boolean> hidden = new AtomicReference<>(false);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                EditText input = viewer.findViewById(com.ccs.javadroid.R.id.swingTextInput);
                hidden.set(input != null && !input.isShown());
            });
            return hidden.get();
        });
        closeWindow();
    }

    @Test public void formReportsValidationAndAcceptsValidInput() throws Exception {
        start("swing_form");
        SwingBridge.dispatchTouch(75, 130);
        expectOutput("Please enter your name.");
        focus(160, 30); SwingBridge.dispatchText("Ada");
        focus(160, 75); SwingBridge.dispatchText("ada@example.com");
        SwingBridge.dispatchTouch(75, 130);
        expectOutput("Hello, Ada!");
        closeWindow();
    }

    @Test public void notepadSavesClearsAndReloadsUtf8Text() throws Exception {
        start("swing_notepad");
        String text = "Перша нотатка\nSecond line";
        focus(30, 85); SwingBridge.dispatchText(text);
        SwingBridge.dispatchTouch(50, 286);
        expectOutput("Saved:");
        File note = new File(root, "JavaDroid-note.txt");
        assertTrue("Note was not saved in project root; output: " + output, note.isFile());
        assertEquals(text, new String(Files.readAllBytes(note.toPath()), StandardCharsets.UTF_8));
        SwingBridge.dispatchTouch(300, 286);
        expectOutput("Cleared. Save to keep changes.");
        focus(30, 85); assertEquals("", inputText.get());
        SwingBridge.dispatchTouch(180, 286);
        expectOutput("Opened:");
        focus(30, 85); assertEquals(text, inputText.get());
        closeWindow();
    }

    @Test public void javaSeLiveAnalysisUsesJdkSymbolsAndReportsRealErrors() throws Exception {
        File file = new File(root, "Main.java");
        String valid = "import java.net.http.HttpClient; import java.util.SequencedCollection; "
                + "import java.sql.Connection; public class Main { public HttpClient http; "
                + "public SequencedCollection<String> items; public Connection db; }";
        List<ProblemItem> positive = JavaSeLiveAnalysis.analyze(context, root, file, valid);
        assertTrue("Valid Java SE source should have no diagnostics: " + describe(positive), positive.isEmpty());
        String invalid = "import android.app.Activity; public class Main { Activity screen; int x = \"wrong\"; }";
        List<ProblemItem> negative = JavaSeLiveAnalysis.analyze(context, root, file, invalid);
        String problems = describe(negative).toLowerCase(java.util.Locale.ROOT);
        assertTrue("Android import must be rejected: " + problems, problems.contains("android"));
        assertTrue("Type mismatch must be reported: " + problems,
                problems.contains("cannot convert") || problems.contains("type mismatch"));
        assertTrue("Expected actual errors: " + problems,
                negative.stream().anyMatch(p -> p.severity == ProblemItem.Severity.ERROR));
    }

    private static String describe(List<ProblemItem> problems) {
        StringBuilder text = new StringBuilder();
        for (ProblemItem problem : problems) text.append(problem.severity).append(':').append(problem.message).append('\n');
        return text.toString();
    }
    private boolean viewerResumed() {
        return resumedViewer() != null;
    }
    private SwingViewerActivity resumedViewer() {
        AtomicReference<SwingViewerActivity> resumed = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                if (activity instanceof SwingViewerActivity && !activity.isFinishing()) resumed.set((SwingViewerActivity) activity);
            }
        });
        return resumed.get();
    }
    private void finishViewers() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (Stage stage : new Stage[]{Stage.RESUMED, Stage.PAUSED, Stage.STOPPED, Stage.STARTED}) {
                for (Activity activity : new java.util.ArrayList<>(
                        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage))) {
                    if (activity instanceof SwingViewerActivity && !activity.isFinishing()) activity.finish();
                }
            }
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private static void deleteTree(File file) throws Exception {
        File[] files = file.listFiles();
        if (files != null) for (File child : files) deleteTree(child);
        Files.deleteIfExists(file.toPath());
    }
}
