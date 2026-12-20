package com.ccs.javadroid.completion;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.rosemoe.sora.lang.completion.CompletionItem;
import io.github.rosemoe.sora.lang.completion.CompletionItemKind;
import io.github.rosemoe.sora.widget.component.EditorCompletionAdapter;
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme;

/**
 * Draws one suggestion per compact row, the way IntelliJ IDEA lays them out:
 * a small badge for the kind, the name with the typed letters picked out, the
 * parameters or package dimmed after it, and the type at the right edge.
 *
 * <p>Rows are built in code, not inflated, so the list costs nothing in
 * resources and follows the editor's colour scheme directly. Suggestions from
 * languages other than Java come as plain editor items; they get the same row
 * with whatever they have to show.</p>
 */
final class IdeaCompletionAdapter extends EditorCompletionAdapter {

    private static final int ROW_DP = 34;

    @Override
    public int getItemHeight() {
        return dp(getContext(), ROW_DP);
    }

    @Override
    protected View getView(int position, View convertView, ViewGroup parent, boolean current) {
        Row row;
        if (convertView != null && convertView.getTag() instanceof Row) {
            row = (Row) convertView.getTag();
        } else {
            row = new Row(getContext(), getItemHeight());
        }

        int primary = getThemeColor(EditorColorScheme.COMPLETION_WND_TEXT_PRIMARY);
        int secondary = getThemeColor(EditorColorScheme.COMPLETION_WND_TEXT_SECONDARY);
        int accent = getThemeColor(EditorColorScheme.SELECTION_INSERT);

        CompletionItem item = getItem(position);
        if (item instanceof CandidateItem) {
            Candidate c = ((CandidateItem) item).candidate;
            row.name.setText(label(c, primary, secondary, accent));
            row.type.setText(c.typeText);
            badge(row.badge, letter(c.kind), color(c.kind));
        } else {
            row.name.setText(item.label);
            row.type.setText(item.desc);
            CompletionItemKind kind = item.kind;
            long tint = kind == null ? 0 : kind.getDefaultDisplayBackgroundColor();
            badge(row.badge, kind == null ? "" : kind.getDisplayChar().toLowerCase(),
                    tint == 0 ? 0xFF7A8794 : darken((int) tint));
        }
        row.name.setTextColor(primary);
        row.type.setTextColor(secondary);
        row.type.setVisibility(TextUtils.isEmpty(row.type.getText()) ? View.GONE : View.VISIBLE);
        row.view.setBackgroundColor(current
                ? getThemeColor(EditorColorScheme.COMPLETION_WND_ITEM_CURRENT) : 0);
        return row.view;
    }

    /** Name, then the dimmed tail, with the letters that matched the typing in the accent colour. */
    private static CharSequence label(Candidate c, int primary, int secondary, int accent) {
        SpannableStringBuilder text = new SpannableStringBuilder(c.qualifier).append(c.name);
        int nameStart = c.qualifier.length();
        int nameEnd = nameStart + c.name.length();
        if (nameStart > 0) {
            text.setSpan(new ForegroundColorSpan(secondary), 0, nameStart,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (c.match != null) {
            for (int at : c.match.positions) {
                if (at >= 0 && nameStart + at < nameEnd) {
                    text.setSpan(new ForegroundColorSpan(accent), nameStart + at, nameStart + at + 1,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
        // IDEA sets apart what the type declares itself from what it only inherits.
        boolean own = c.depth == 0 && (c.kind == Candidate.Kind.METHOD
                || c.kind == Candidate.Kind.FIELD || c.kind == Candidate.Kind.ENUM_CONSTANT);
        if (own || c.kind == Candidate.Kind.KEYWORD) {
            text.setSpan(new StyleSpan(Typeface.BOLD), nameStart, nameEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (c.deprecated) {
            text.setSpan(new StrikethroughSpan(), nameStart, nameEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (!c.tail.isEmpty()) {
            text.append(c.tail);
            text.setSpan(new ForegroundColorSpan(secondary), nameEnd, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }

    private static void badge(TextView view, String letter, int color) {
        view.setText(letter);
        GradientDrawable circle = (GradientDrawable) view.getBackground();
        circle.setColor(letter.isEmpty() ? 0 : color);
    }

    private static String letter(Candidate.Kind kind) {
        switch (kind) {
            case LOCAL: case NAME: return "v";
            case PARAMETER: return "p";
            case FIELD: case ENUM_CONSTANT: return "f";
            case METHOD: case CONSTRUCTOR: case OVERRIDE: return "m";
            case FUNCTION: return "ƒ";
            case MACRO: return "#";
            case STRUCT: return "S";
            case NAMESPACE: return "N";
            case TYPEDEF: return "T";
            case HEADER: return "h";
            case PROPERTY: return "p";
            case BLOCK: return "{}";
            case CLASS: return "C";
            case INTERFACE: return "I";
            case ENUM: return "E";
            case RECORD: return "R";
            case ANNOTATION: return "@";
            case PACKAGE: return "P";
            case TEMPLATE: case POSTFIX: return "t";
            case KEYWORD: return "";
            default: return "a";
        }
    }

    /** Badge colours dark enough for a white letter, on a light or a dark panel alike. */
    private static int color(Candidate.Kind kind) {
        switch (kind) {
            case LOCAL: case NAME: case PARAMETER: return 0xFF8A63C9;
            case FIELD: case ENUM_CONSTANT: return 0xFFC9822B;
            case METHOD: case CONSTRUCTOR: case OVERRIDE: case FUNCTION: return 0xFFC2516B;
            case PROPERTY: return 0xFFC9822B;
            case MACRO: return 0xFF8C8A32;
            case BLOCK: return 0xFF2E9C8F;
            case CLASS: case RECORD: case STRUCT: case TYPEDEF: return 0xFF3D7EC1;
            case INTERFACE: return 0xFF4C9A52;
            case ENUM: return 0xFFA9743A;
            case ANNOTATION: return 0xFF8C8A32;
            case TEMPLATE: case POSTFIX: return 0xFF2E9C8F;
            default: return 0xFF7A8794;
        }
    }

    /** The editor's pastel kind colours are meant for dark letters; ours are white. */
    private static int darken(int color) {
        int r = (int) (((color >> 16) & 0xFF) * 0.68f);
        int g = (int) (((color >> 8) & 0xFF) * 0.68f);
        int b = (int) ((color & 0xFF) * 0.68f);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int dp(Context context, float value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics());
    }

    /** The views of one row, kept on the row itself for reuse. */
    private static final class Row {
        final LinearLayout view;
        final TextView badge;
        final TextView name;
        final TextView type;

        Row(Context context, int height) {
            view = new LinearLayout(context);
            view.setOrientation(LinearLayout.HORIZONTAL);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setLayoutParams(new AbsListView.LayoutParams(-1, height));
            view.setPadding(dp(context, 8), 0, dp(context, 10), 0);

            badge = new TextView(context);
            badge.setGravity(Gravity.CENTER);
            badge.setIncludeFontPadding(false);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setTextColor(0xFFFFFFFF);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            badge.setBackground(circle);
            int size = dp(context, 18);
            view.addView(badge, new LinearLayout.LayoutParams(size, size));

            name = new TextView(context);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            name.setTypeface(Typeface.MONOSPACE);
            LinearLayout.LayoutParams nameAt = new LinearLayout.LayoutParams(0, -2, 1f);
            nameAt.leftMargin = dp(context, 8);
            view.addView(name, nameAt);

            type = new TextView(context);
            type.setSingleLine(true);
            type.setEllipsize(TextUtils.TruncateAt.END);
            type.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            type.setTypeface(Typeface.MONOSPACE);
            type.setMaxWidth(dp(context, 130));
            LinearLayout.LayoutParams typeAt = new LinearLayout.LayoutParams(-2, -2);
            typeAt.leftMargin = dp(context, 8);
            view.addView(type, typeAt);

            view.setTag(this);
        }
    }
}
