package com.ccs.javadroid.completion;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.AdapterView;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.ProgressBar;

import androidx.annotation.NonNull;

import io.github.rosemoe.sora.widget.component.CompletionLayout;
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion;
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme;

/**
 * The frame of the suggestion popup: a rounded panel holding the list, with a
 * hairline of progress along the top edge while suggestions are still coming.
 *
 * <p>The progress line lies over the list instead of above it, so the rows do
 * not jump when it appears and goes.</p>
 */
final class IdeaCompletionLayout implements CompletionLayout {

    private static final float CORNER_DP = 6f;

    private EditorAutoCompletion window;
    private FrameLayout root;
    private ListView list;
    private ProgressBar progress;

    @Override
    public void setEditorCompletion(@NonNull EditorAutoCompletion completion) {
        window = completion;
    }

    @NonNull
    @Override
    public View inflate(@NonNull Context context) {
        root = new FrameLayout(context);
        list = new ListView(context);
        list.setDividerHeight(0);
        list.setVerticalScrollBarEnabled(true);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        root.addView(list, new FrameLayout.LayoutParams(-1, -1));

        progress = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        FrameLayout.LayoutParams bar = new FrameLayout.LayoutParams(-1, dp(context, 12), Gravity.TOP);
        bar.topMargin = -dp(context, 5);       // only the bar's own thin track is left showing
        root.addView(progress, bar);
        progress.setVisibility(View.GONE);

        root.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                        dp(view.getContext(), CORNER_DP));
            }
        });
        root.setClipToOutline(true);

        list.setOnItemClickListener((parent, view, position, id) -> {
            try {
                window.select(position);
            } catch (RuntimeException failed) {
                // A suggestion that cannot be inserted must not take the editor down with it.
                window.hide();
            }
        });
        return root;
    }

    @Override
    public void onApplyColorScheme(@NonNull EditorColorScheme scheme) {
        Context context = window.getContext();
        GradientDrawable panel = new GradientDrawable();
        panel.setCornerRadius(dp(context, CORNER_DP));
        panel.setStroke(Math.max(1, dp(context, 1)), scheme.getColor(EditorColorScheme.COMPLETION_WND_CORNER));
        panel.setColor(scheme.getColor(EditorColorScheme.COMPLETION_WND_BACKGROUND));
        root.setBackground(panel);
        progress.setIndeterminateTintList(
                ColorStateList.valueOf(scheme.getColor(EditorColorScheme.SELECTION_INSERT)));
        if (list.getAdapter() instanceof android.widget.BaseAdapter) {
            ((android.widget.BaseAdapter) list.getAdapter()).notifyDataSetChanged();
        }
    }

    @Override
    public void setLoading(boolean loading) {
        progress.setVisibility(loading ? View.VISIBLE : View.GONE);
    }

    @NonNull
    @Override
    public AdapterView<?> getCompletionList() {
        return list;
    }

    @Override
    public void ensureListPositionVisible(int position, int rowHeight) {
        list.post(() -> {
            if (position <= list.getFirstVisiblePosition()) {
                list.setSelection(position);
            } else if (position >= list.getLastVisiblePosition()) {
                list.setSelectionFromTop(position, Math.max(0, list.getHeight() - rowHeight));
            }
        });
    }

    private static int dp(Context context, float value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics());
    }
}
