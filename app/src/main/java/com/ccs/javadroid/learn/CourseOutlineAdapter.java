package com.ccs.javadroid.learn;

import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.ccs.javadroid.R;
import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.Colors;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Зміст курсу: скільки пройдено, кнопка «Продовжити», частини, розділи, уроки.
 * Під час пошуку замість змісту — уроки, у назві або тексті яких є всі введені
 * слова.
 */
public class CourseOutlineAdapter extends RecyclerView.Adapter<CourseOutlineAdapter.VH> {

    public interface OnLessonClickListener {
        /** @param block блок, з якого відкрити урок, або -1 — де читач спинився. */
        void onLessonClick(Lesson lesson, int block);
    }

    private static final class Row {
        final int layout;
        final Chapter chapter;
        final Lesson lesson;
        /** Номер розділу або уроку в розділі, з одиниці. */
        final int number;
        /** Заголовок розділу результатів або «нічого не знайдено». */
        String label;
        LessonSearch.Hit hit;

        Row(int layout, Chapter chapter, Lesson lesson, int number) {
            this.layout = layout;
            this.chapter = chapter;
            this.lesson = lesson;
            this.number = number;
        }
    }

    private final Context context;
    private final Course course;
    private final List<Lesson> lessons;
    private final AppTheme theme;
    private final int language;
    private final LearnProgress progress;
    private final OnLessonClickListener listener;

    private final List<Row> rows = new ArrayList<>();
    private final Set<Chapter> expanded = new HashSet<>();
    private Set<String> completed;
    private Lesson resume;
    private Set<String> saved;
    private boolean savedOpen = true;
    private volatile String[] query = new String[0];
    /** Знайдене в тексті за словами {@link #query}; null, поки пошук триває. */
    private List<LessonSearch.Hit> hits;
    /** Тексти всіх уроків; читаються з першим пошуком. */
    private volatile LessonSearch index;
    private final Executor background;
    private final Handler main = new Handler(Looper.getMainLooper());

    public CourseOutlineAdapter(Context context, Course course, AppTheme theme, int language,
                                LearnProgress progress, Executor background,
                                OnLessonClickListener listener) {
        this.context = context;
        this.course = course;
        this.lessons = course.allMaterials();
        this.theme = theme;
        this.language = language;
        this.progress = progress;
        this.background = background;
        this.listener = listener;
        refreshProgress();
    }

    /** Перечитує прогрес і розгортає розділ, на якому читач зупинився. */
    public void refreshProgress() {
        completed = progress.completedLessons();
        saved = progress.savedLessons();
        resume = progress.resumeLesson(lessons);
        for (Chapter chapter : course.chapters) {
            if (chapter.materials.contains(resume)) expanded.add(chapter);
        }
        rebuild();
    }

    /** Збіги в назвах видно одразу, збіги в тексті — щойно їх знайдено. */
    public void search(String text) {
        String[] words = LessonSearch.words(text);
        query = words;
        // Once the lessons are read a search takes a moment, and the previous
        // results may stay for it instead of blinking.
        if (words.length == 0 || index == null) {
            hits = null;
            rebuild();
        }
        if (words.length == 0) return;
        background.execute(() -> {
            if (query != words) return;
            if (index == null) index = new LessonSearch(lessons, language);
            List<LessonSearch.Hit> found = index.find(words);
            main.post(() -> {
                if (query != words) return;
                hits = found;
                rebuild();
            });
        });
    }

    private boolean titleMatches(Lesson lesson) {
        String title = title(lesson).toLowerCase(Locale.ROOT);
        for (String word : query) {
            if (!title.contains(word.toLowerCase(Locale.ROOT))) return false;
        }
        return true;
    }

    private void rebuild() {
        rows.clear();
        if (query.length > 0) addResults(); else addContents();
        notifyDataSetChanged();
    }

    private void addContents() {
        rows.add(new Row(R.layout.item_learn_header, null, null, 0));
        if (!saved.isEmpty()) {
            rows.add(new Row(R.layout.item_chapter, null, null, 0));
            if (savedOpen) {
                eachLesson((chapter, lesson, number) -> {
                    if (saved.contains(lesson.id)) addLesson(chapter, lesson, number);
                });
            }
        }
        for (int i = 0; i < course.chapters.size(); i++) {
            Chapter chapter = course.chapters.get(i);
            if (chapter.part(language) != null) {
                rows.add(new Row(R.layout.item_learn_part, chapter, null, 0));
            }
            rows.add(new Row(R.layout.item_chapter, chapter, null, i + 1));
            if (!expanded.contains(chapter)) continue;
            for (int j = 0; j < chapter.materials.size(); j++) {
                addLesson(chapter, chapter.materials.get(j), j + 1);
            }
        }
    }

    private void addResults() {
        Set<Lesson> named = new HashSet<>();
        eachLesson((chapter, lesson, number) -> {
            if (!titleMatches(lesson)) return;
            if (named.isEmpty()) addLabel(context.getString(R.string.learn_found_in_titles));
            named.add(lesson);
            addLesson(chapter, lesson, number);
        });
        if (hits == null) {
            addLabel(context.getString(R.string.learn_searching));
            return;
        }
        Map<Lesson, Row> byLesson = new IdentityHashMap<>();
        eachLesson((chapter, lesson, number) -> byLesson.put(lesson,
                new Row(R.layout.item_material, chapter, lesson, number)));
        if (!hits.isEmpty()) {
            addLabel(context.getString(R.string.learn_found_in_text, hits.size()));
        }
        for (LessonSearch.Hit hit : hits) {
            Row row = byLesson.get(hit.lesson);
            row.hit = hit;
            rows.add(row);
        }
        if (rows.isEmpty()) addLabel(context.getString(R.string.learn_nothing_found));
    }

    private interface LessonVisitor {
        void visit(Chapter chapter, Lesson lesson, int number);
    }

    private void eachLesson(LessonVisitor visitor) {
        for (Chapter chapter : course.chapters) {
            for (int i = 0; i < chapter.materials.size(); i++) {
                visitor.visit(chapter, chapter.materials.get(i), i + 1);
            }
        }
    }

    private void addLesson(Chapter chapter, Lesson lesson, int number) {
        rows.add(new Row(R.layout.item_material, chapter, lesson, number));
    }

    private void addLabel(String text) {
        Row row = new Row(R.layout.item_learn_part, null, null, 0);
        row.label = text;
        rows.add(row);
    }

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).layout;
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int layout) {
        return new VH(LayoutInflater.from(parent.getContext()).inflate(layout, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Row row = rows.get(position);
        if (row.layout == R.layout.item_learn_header) {
            bindHeader(h);
        } else if (row.layout == R.layout.item_learn_part) {
            TextView title = h.text(R.id.learnPartTitle);
            title.setTextColor(row.label != null ? theme.textDim : theme.accent);
            title.setText(row.label != null ? row.label : row.chapter.part(language));
        } else if (row.layout == R.layout.item_chapter) {
            if (row.chapter == null) bindSaved(h); else bindChapter(h, row);
        } else {
            bindLesson(h, row);
        }
    }

    private int completedIn(List<Lesson> some) {
        int count = 0;
        for (Lesson lesson : some) if (completed.contains(lesson.id)) count++;
        return count;
    }

    private void bindHeader(VH h) {
        int done = completedIn(lessons);
        TextView title = h.text(R.id.learnCourseTitle);
        title.setText(course.title(language));
        title.setTextColor(theme.text);
        TextView description = h.text(R.id.learnCourseDescription);
        description.setText(course.description(language));
        description.setTextColor(theme.textDim);
        ProgressBar bar = h.itemView.findViewById(R.id.learnCourseProgress);
        bar.setMax(lessons.size());
        bar.setProgress(done);
        bar.setProgressTintList(ColorStateList.valueOf(theme.accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(theme.textDim));
        TextView progressText = h.text(R.id.learnCourseProgressText);
        progressText.setText(context.getString(R.string.learn_progress, done, lessons.size()));
        progressText.setTextColor(theme.textDim);

        TextView resumeButton = h.text(R.id.learnContinue);
        resumeButton.setVisibility(resume == null ? View.GONE : View.VISIBLE);
        if (resume == null) return;
        int label = done == lessons.size() ? R.string.learn_review
                : done == 0 && progress.lastLesson() == null ? R.string.learn_start
                : R.string.learn_continue;
        resumeButton.setText(context.getString(label, title(resume)));
        LearnUi.filledButton(resumeButton, theme);
        resumeButton.setOnClickListener(v -> listener.onLessonClick(resume, -1));
    }

    private void bindSaved(VH h) {
        h.itemView.setBackground(LearnUi.card(context, theme.toolbar, theme.separator, 10));
        TextView star = h.text(R.id.tvChapterNumber);
        star.setText("★");
        star.setBackground(LearnUi.card(context,
                Colors.blend(theme.toolbar, theme.accent, 0.22f), 0, 17));
        star.setTextColor(theme.text);
        TextView title = h.text(R.id.tvChapterTitle);
        title.setText(R.string.learn_saved);
        title.setTextColor(theme.text);
        h.text(R.id.tvChapterSummary).setVisibility(View.GONE);
        TextView count = h.text(R.id.tvChapterProgress);
        count.setText(String.valueOf(saved.size()));
        count.setTextColor(theme.textDim);
        TextView arrow = h.text(R.id.tvChapterArrow);
        arrow.setText(savedOpen ? "▲" : "▼");
        arrow.setTextColor(theme.textDim);
        h.itemView.setOnClickListener(v -> {
            savedOpen = !savedOpen;
            rebuild();
        });
    }

    private void bindChapter(VH h, Row row) {
        Chapter chapter = row.chapter;
        int done = completedIn(chapter.materials);
        boolean finished = done == chapter.materials.size();

        h.itemView.setBackground(LearnUi.card(context, theme.toolbar, theme.separator, 10));
        TextView number = h.text(R.id.tvChapterNumber);
        number.setText(finished ? "✓" : String.valueOf(row.number));
        number.setBackground(LearnUi.card(context, finished ? theme.accent
                : Colors.blend(theme.toolbar, theme.accent, 0.22f), 0, 17));
        number.setTextColor(finished ? LearnUi.onColor(theme.accent) : theme.text);
        TextView title = h.text(R.id.tvChapterTitle);
        title.setText(InlineMarkup.parse(chapter.title(language)).text);
        title.setTextColor(theme.text);
        TextView summary = h.text(R.id.tvChapterSummary);
        String about = chapter.summary(language);
        summary.setVisibility(about == null ? View.GONE : View.VISIBLE);
        summary.setText(about == null ? "" : InlineMarkup.parse(about).text);
        summary.setTextColor(theme.textDim);
        TextView count = h.text(R.id.tvChapterProgress);
        count.setText(done + "/" + chapter.materials.size());
        count.setTextColor(theme.textDim);
        TextView arrow = h.text(R.id.tvChapterArrow);
        arrow.setText(expanded.contains(chapter) ? "▲" : "▼");
        arrow.setTextColor(theme.textDim);
        h.itemView.setOnClickListener(v -> {
            if (!expanded.remove(chapter)) expanded.add(chapter);
            rebuild();
        });
    }

    private void bindLesson(VH h, Row row) {
        boolean done = completed.contains(row.lesson.id);
        TextView mark = h.text(R.id.tvMaterialMark);
        mark.setText(done ? "✓" : String.valueOf(row.number));
        mark.setContentDescription(done
                ? context.getString(R.string.learn_lesson_done) : null);
        mark.setTextColor(done ? theme.successText : theme.textDim);
        TextView title = h.text(R.id.tvMaterialTitle);
        boolean starred = saved.contains(row.lesson.id);
        title.setText(starred ? title(row.lesson) + "  ★" : title(row.lesson));
        title.setTextColor(row.lesson == resume ? theme.accent : theme.text);
        TextView found = h.text(R.id.tvMaterialSnippet);
        found.setVisibility(row.hit == null ? View.GONE : View.VISIBLE);
        if (row.hit != null) {
            found.setText(LessonSpans.highlight(row.hit.snippet, query, theme));
            found.setTextColor(theme.textDim);
        }
        h.itemView.setOnClickListener(v -> listener.onLessonClick(row.lesson,
                row.hit == null ? -1 : row.hit.block));
    }

    private String title(Lesson lesson) {
        return InlineMarkup.parse(lesson.title(language)).text;
    }

    static final class VH extends RecyclerView.ViewHolder {
        VH(View view) {
            super(view);
        }

        TextView text(int id) {
            return itemView.findViewById(id);
        }
    }
}
