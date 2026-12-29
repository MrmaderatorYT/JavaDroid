package com.ccs.javadroid.learn;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import androidx.test.platform.app.InstrumentationRegistry;

import com.ccs.javadroid.tools.compilers.ProjectCompiler;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Runs the course's examples the way a reader does: through the app's own
 * compiler, on ART or the embedded JVM. {@code tools/course/check.sh} covers the
 * same examples in a minute on a desktop; this is for what only a device shows.
 *
 * <pre>
 * adb shell am instrument -w -e class com.ccs.javadroid.learn.CourseOnDeviceTest \
 *     -e lessons enum-,exceptions- -e engine art -e part 1/4 \
 *     com.ccs.javadroid.test/androidx.test.runner.AndroidJUnitRunner
 * </pre>
 * {@code lessons} (id prefixes), {@code engine} (art or jvm), {@code part} and
 * {@code language} are optional. Results go to logcat under the tag CourseCheck.
 */
public class CourseOnDeviceTest {

    private static final String TAG = "CourseCheck";
    private static final long TIMEOUT_SECONDS = 60;

    private final Context context =
            InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final List<String> problems = new ArrayList<>();
    private int checked;

    @Test
    public void examplesDoWhatTheLessonSays() throws Exception {
        Bundle arguments = InstrumentationRegistry.getArguments();
        String[] prefixes = arguments.getString("lessons", "").split(",");
        String engine = arguments.getString("engine", "");
        String[] part = arguments.getString("part", "1/1").split("/");
        int language = "en".equals(arguments.getString("language"))
                ? CourseRegistry.LANG_EN : CourseRegistry.LANG_UK;
        int index = 0;
        long started = SystemClock.elapsedRealtime();
        for (Lesson lesson : CourseRegistry.getInstance(context).getCourse("java").allMaterials()) {
            boolean wanted = false;
            for (String prefix : prefixes) wanted |= lesson.id.startsWith(prefix);
            if (!wanted) continue;
            int number = 0;
            for (LessonBlock block : lesson.content(language)) {
                number++;
                boolean task = block.type == LessonBlock.EXERCISE;
                if (!task && !block.isRunnable()) continue;
                if (!engine.isEmpty()
                        && engine.equals("art") != (block.engine == LessonBlock.ENGINE_ART)) {
                    continue;
                }
                if (index++ % Integer.parseInt(part[1]) != Integer.parseInt(part[0]) - 1) continue;
                check(lesson.id + " block " + number, block, task);
            }
        }
        Log.i(TAG, "FINISHED " + checked + " examples, " + problems.size() + " problems, "
                + (SystemClock.elapsedRealtime() - started) / 1000 + " s");
        assertEquals(String.join("\n", problems), 0, problems.size());
    }

    private void check(String where, LessonBlock block, boolean task) throws Exception {
        checked++;
        String code = task ? block.exercise.solution : block.executionText;
        String output = run(code, block.engine);
        String expected = task ? block.exercise.expectedOutput : block.output;
        boolean exact = task || block.outputExact;
        if (output == null) {
            if (expected == null || exact) problem(where, "did not finish");
        } else if (output.startsWith("System Error") || output.startsWith("Compilation Error")) {
            problem(where, output);
        } else if (block.expectation == LessonBlock.EXPECT_THROWS) {
            if (!output.contains("Exception") && !output.contains("Error")) {
                problem(where, "did not throw\n" + output);
            }
        } else if (LessonConsole.isError(output)
                && (expected == null || !LessonConsole.isError(expected))) {
            problem(where, output);
        } else if (expected != null && exact && !LessonExercise.normalize(expected).trim()
                .equals(LessonExercise.normalize(output).trim())) {
            problem(where, "--- lesson says\n" + expected + "\n--- device prints\n" + output);
        }
    }

    private String run(String code, int engine) throws Exception {
        CountDownLatch finished = new CountDownLatch(1);
        String[] result = new String[1];
        LessonSnippetRunner.run(context, code, engine, new LessonHost.RunCallback() {
            @Override
            public void onProgress(String message) {
            }

            @Override
            public void onOutput(String chunk) {
            }

            @Override
            public void onResult(String output) {
                result[0] = output;
                finished.countDown();
            }
        });
        if (!finished.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            ProjectCompiler.stopCurrent();
            return null;
        }
        return result[0];
    }

    private void problem(String where, String what) {
        String text = what.length() > 1800 ? what.substring(0, 1800) + "\n…" : what;
        problems.add(where + ": " + text);
        Log.e(TAG, "PROBLEM " + where + ": " + text);
    }
}
