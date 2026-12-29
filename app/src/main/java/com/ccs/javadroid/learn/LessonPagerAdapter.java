package com.ccs.javadroid.learn;

import android.annotation.SuppressLint;
import android.util.SparseArray;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ccs.javadroid.util.AppTheme;

import java.util.List;

/**
 * One lesson per page.
 *
 * <p>Each page is its own vertically scrolling list. Where the reader stopped is
 * kept in {@link LearnProgress}, so a lesson reopens at the same paragraph even
 * after the app was closed. A fragment-based pager would give the same effect at
 * the cost of a fragment lifecycle this screen has no other use for.</p>
 */
final class LessonPagerAdapter extends RecyclerView.Adapter<LessonPagerAdapter.PageHolder> {

    private final List<Lesson> lessons;
    private final AppTheme theme;
    private final LessonHost host;
    private final int language;
    /** Kept, because an adapter remembers printed output and half-answered quizzes. */
    private final SparseArray<LessonBlockAdapter> pages = new SparseArray<>();

    /** Урок, відкритий із пошуку, і слова, які в ньому підсвітити. */
    private String foundLesson;
    private String[] foundWords;

    LessonPagerAdapter(List<Lesson> lessons, AppTheme theme, int language, LessonHost host) {
        this.lessons = lessons;
        this.theme = theme;
        this.language = language;
        this.host = host;
    }

    @NonNull
    @Override
    public PageHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        RecyclerView list = new RecyclerView(parent.getContext());
        list.setLayoutParams(new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        list.setLayoutManager(new LinearLayoutManager(parent.getContext()));
        // The default animator cross-fades a row on every change, which makes a
        // console that is still printing flicker.
        list.setItemAnimator(null);
        list.setPadding(0, LearnUi.dp(parent.getContext(), 6),
                0, LearnUi.dp(parent.getContext(), 16));
        list.setClipToPadding(false);
        list.setBackgroundColor(theme.bg);
        PageHolder holder = new PageHolder(list);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView view, int newState) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE || holder.lesson == null) return;
                int first = holder.layout().findFirstVisibleItemPosition();
                if (first >= 0) host.progress().setPosition(holder.lesson.id, first);
            }
        });
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull PageHolder holder, int position) {
        Lesson lesson = lessons.get(position);
        holder.lesson = lesson;
        LessonBlockAdapter page = pages.get(position);
        if (page == null) {
            page = new LessonBlockAdapter(lesson, language, theme, host);
            if (lesson.id.equals(foundLesson)) page.highlight(foundWords);
            pages.put(position, page);
        }
        holder.list.setAdapter(page);
        int start = host.progress().position(lesson.id);
        if (start > 0 && start < page.getItemCount()) {
            holder.layout().scrollToPositionWithOffset(start, 0);
        }
    }

    @Override
    public void onViewRecycled(@NonNull PageHolder holder) {
        holder.lesson = null;
        holder.list.setAdapter(null);
    }

    /** Перемальовує завдання, стан якого щойно змінився, якщо його сторінку вже відкрито. */
    void refreshTask(String taskKey) {
        for (int i = 0; i < pages.size(); i++) pages.valueAt(i).refreshTask(taskKey);
    }

    void highlight(String lessonId, String[] words) {
        foundLesson = lessonId;
        foundWords = words;
    }

    /** Перемальовує текст із новим розміром; місце в уроці лишається тим самим. */
    @SuppressLint("NotifyDataSetChanged")
    void refreshText() {
        for (int i = 0; i < pages.size(); i++) pages.valueAt(i).notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return lessons.size();
    }

    static final class PageHolder extends RecyclerView.ViewHolder {
        final RecyclerView list;
        Lesson lesson;

        PageHolder(RecyclerView list) {
            super(list);
            this.list = list;
        }

        LinearLayoutManager layout() {
            return (LinearLayoutManager) list.getLayoutManager();
        }
    }
}
