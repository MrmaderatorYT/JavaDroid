package com.ccs.javadroid.learn;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;

/**
 * Wide lesson content that can be scrolled without turning the page.
 *
 * <p>The lesson pager and a code block both want horizontal drags. Without this
 * the pager wins every time and code wider than the screen can never be read.
 * The block claims the gesture while it still has somewhere to go, and hands it
 * back at either end, so one more drag past the end turns the page, which is
 * what a reader expects.</p>
 *
 * <p>This is a class and not a touch listener because a listener never hears
 * of a finger that lands on selectable text: the text takes that event.</p>
 */
public final class LessonScrollView extends HorizontalScrollView {

    private float downX;
    private float downY;

    public LessonScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                // A vertical drag belongs to the lesson, wherever it started.
                getParent().requestDisallowInterceptTouchEvent(
                        Math.abs(dx) >= Math.abs(dy) && canFollow(dx));
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(event);
    }

    /** Whether the content can still move the way the finger does. */
    private boolean canFollow(float dragged) {
        View content = getChildAt(0);
        int overflow = content == null ? 0
                : content.getWidth() - getWidth() + getPaddingLeft() + getPaddingRight();
        if (overflow <= 0) return false;
        return dragged <= 0 ? getScrollX() < overflow : getScrollX() > 0;
    }
}
