package com.ccs.javadroid.ui;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.widget.TextView;
import android.widget.Toast;

import com.ccs.javadroid.R;
import com.ccs.javadroid.util.AppTheme;
import com.ccs.javadroid.util.Colors;

/** The block with a heart that leads to the page where the project can be supported. */
final class SupportButton {

    static final String URL = "https://www.patreon.com/c/cybercraft_studio";

    private static final int HEART = 0xFFE5486B;

    private SupportButton() {}

    /** Gives a text view the look of the block, on whatever {@code surface} it lies, and its action. */
    static void setUp(Activity activity, TextView button, AppTheme theme, int surface) {
        float density = activity.getResources().getDisplayMetrics().density;

        GradientDrawable block = new GradientDrawable();
        block.setColor(Colors.blend(surface, HEART, theme.dark ? 0.22f : 0.12f));
        block.setStroke(Math.max(1, Math.round(density)), Colors.blend(surface, HEART, 0.7f));
        block.setCornerRadius(8 * density);
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf((HEART & 0x00FFFFFF) | 0x40000000), block, null));

        Drawable heart = activity.getDrawable(R.drawable.ic_heart);
        if (heart != null) {
            heart = heart.mutate();
            heart.setTint(HEART);
            int size = Math.round(18 * density);
            heart.setBounds(0, 0, size, size);
            button.setCompoundDrawablesRelative(heart, null, null, null);
            button.setCompoundDrawablePadding(Math.round(8 * density));
        }

        button.setText(R.string.support_project);
        button.setTextColor(theme.text);
        button.setTypeface(button.getTypeface(), Typeface.BOLD);
        button.setGravity(Gravity.CENTER_VERTICAL);
        int side = Math.round(12 * density);
        int top = Math.round(8 * density);
        button.setPaddingRelative(side, top, side, top);
        button.setMinHeight(Math.round(40 * density));
        button.setFocusable(true);
        button.setOnClickListener(v -> open(activity));
    }

    private static void open(Activity activity) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(URL)));
        } catch (ActivityNotFoundException noBrowser) {
            // An address on the clipboard can still be opened somewhere else.
            ClipboardManager clipboard =
                    (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) return;
            clipboard.setPrimaryClip(ClipData.newPlainText("JavaDroid", URL));
            Toast.makeText(activity, R.string.support_link_copied, Toast.LENGTH_LONG).show();
        }
    }
}
