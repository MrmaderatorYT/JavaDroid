package com.ccs.javadroid.learn;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.widget.TextView;

import com.ccs.javadroid.util.AppTheme;

/** Дрібниці вигляду, спільні для змісту курсу та уроку. */
final class LearnUi {

    private LearnUi() {
    }

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable card(Context context, int fill, int stroke, float radiusDp) {
        GradientDrawable card = new GradientDrawable();
        card.setColor(fill);
        card.setCornerRadius(dp(context, radiusDp));
        if (stroke != 0) card.setStroke(dp(context, 1), stroke);
        return card;
    }

    static void filledButton(TextView button, AppTheme theme) {
        button.setBackground(card(button.getContext(), theme.accent, 0, 20));
        button.setTextColor(onColor(theme.accent));
    }

    /** Чорний або білий, залежно від того, що краще видно на цьому тлі. */
    static int onColor(int color) {
        return android.graphics.Color.luminance(color) > 0.36f ? 0xFF101010 : 0xFFFFFFFF;
    }
}
