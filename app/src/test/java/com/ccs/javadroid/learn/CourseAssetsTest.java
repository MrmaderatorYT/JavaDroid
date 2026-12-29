package com.ccs.javadroid.learn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Every lesson in the catalog must open in both languages. Whether the examples
 * print what the text says is checked by {@code tools/course/check.sh}.
 */
public class CourseAssetsTest {

    private static final File ROOT = courses();

    private static File courses() {
        File inModule = new File("src/main/assets/courses");
        return inModule.isDirectory() ? inModule : new File("app/src/main/assets/courses");
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void everyLessonOpensAndNoFileIsForgotten() throws Exception {
        JSONArray courses = new JSONObject(read(new File(ROOT, "index.json")))
                .getJSONArray("courses");
        for (int c = 0; c < courses.length(); c++) {
            JSONObject course = courses.getJSONObject(c);
            boolean markdown = "markdown".equals(course.optString("format"));
            File folder = new File(ROOT, "lessons/" + course.getString("id"));
            Set<String> expected = new HashSet<>();
            JSONArray chapters = course.getJSONArray("chapters");
            for (int i = 0; i < chapters.length(); i++) {
                JSONArray lessons = chapters.getJSONObject(i).getJSONArray("lessons");
                assertTrue(lessons.length() > 0);
                for (int j = 0; j < lessons.length(); j++) {
                    JSONObject lesson = lessons.getJSONObject(j);
                    String id = lesson.getString("id");
                    if (!markdown) {
                        assertTrue(id, expected.add(id + ".json"));
                        continue;
                    }
                    assertTrue(id, expected.add(id + ".uk.md") && expected.add(id + ".en.md"));
                    List<LessonBlock> uk = open(folder, id, "uk", lesson);
                    List<LessonBlock> en = open(folder, id, "en", lesson);
                    // Progress is keyed by position, so the languages must agree.
                    assertEquals(id, tasks(uk), tasks(en));
                }
            }
            assertEquals(expected, new HashSet<>(List.of(folder.list())));
        }
    }

    private static List<LessonBlock> open(File folder, String id, String language,
                                          JSONObject lesson) throws Exception {
        LessonMarkdown.Document document =
                LessonMarkdown.parse(read(new File(folder, id + "." + language + ".md")));
        assertEquals(id, lesson.getJSONObject("title").getString(language), document.title);
        return document.blocks;
    }

    private static String tasks(List<LessonBlock> blocks) {
        StringBuilder result = new StringBuilder();
        for (LessonBlock block : blocks) {
            if (block.type == LessonBlock.QUIZ) {
                result.append('q');
                for (LessonQuiz.Option option : block.quiz.options) {
                    result.append(option.correct ? '1' : '0');
                }
            } else if (block.type == LessonBlock.EXERCISE) {
                result.append('e').append(block.exercise.engine);
            }
        }
        return result.toString();
    }
}
