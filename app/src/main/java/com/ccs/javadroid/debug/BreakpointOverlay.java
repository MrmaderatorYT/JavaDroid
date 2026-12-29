package com.ccs.javadroid.debug;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import java.util.HashSet;
import java.util.Set;

import io.github.rosemoe.sora.widget.CodeEditor;

/** Tints the lines with breakpoints and the one the program stands on. */
public class BreakpointOverlay extends View {

    private static final int BREAKPOINT = 0x30E04B4B, CONDITIONAL = 0x40FFC107, CURRENT = 0x504A88C7;

    private final Paint paint = new Paint();
    private CodeEditor editor;
    private Set<Integer> breakpoints = new HashSet<>();
    private Set<Integer> conditional = new HashSet<>();
    private int current = -1;

    public BreakpointOverlay(Context context) { this(context, null); }

    public BreakpointOverlay(Context context, AttributeSet attrs) { this(context, attrs, 0); }

    public BreakpointOverlay(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setTranslationZ(10f);
    }

    /** @param current the line the program stands on, or -1; lines count from one */
    public void show(CodeEditor editor, Set<Integer> breakpoints, Set<Integer> conditional, int current) {
        this.editor = editor;
        this.breakpoints = breakpoints;
        this.conditional = conditional;
        this.current = current;
        postInvalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (editor == null || editor.getRowHeight() <= 0) return;
        for (int line : breakpoints) {
            if (line != current) fill(canvas, line, conditional.contains(line) ? CONDITIONAL : BREAKPOINT);
        }
        if (current > 0) fill(canvas, current, CURRENT);
    }

    private void fill(Canvas canvas, int line, int color) {
        int row = line - 1;
        if (row < editor.getFirstVisibleRow() || row > editor.getLastVisibleRow()) return;
        float top = editor.getRowTop(row) - editor.getOffsetY();
        paint.setColor(color);
        canvas.drawRect(0, top, getWidth(), top + editor.getRowHeight(), paint);
    }
}
