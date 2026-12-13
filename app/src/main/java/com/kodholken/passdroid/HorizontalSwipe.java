package com.kodholken.passdroid;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * Recognizes a swipe to the left or to the right on a view, e.g. the vault
 * button of the login screen, and leaves a tap to the view itself.
 *
 * It goes by the platform's thresholds (GestureDetector, ViewConfiguration).
 * A touch that moves further than the touch slop is no tap: the view gets a
 * cancel in place of the rest of it, so that it doesn't click when the
 * finger lifts on it. It is a swipe if it ends in a fling, faster than the
 * minimum fling velocity, that went further sideways than the paging touch
 * slop and at least twice as far sideways as up or down. A shorter, slower
 * or mostly vertical drag does nothing.
 */
final class HorizontalSwipe implements View.OnTouchListener {
    interface Listener {
        /**
         * @param left true for a swipe to the left, false for one to the
         *             right.
         */
        void onSwipe(boolean left);
    }

    private final GestureDetector detector;
    // The touch has moved further than the touch slop, so it isn't a tap
    private boolean dragging;

    /**
     * Call the listener on a swipe on a view. A tap, a key and a click by an
     * accessibility service still go to the view's own click listener.
     */
    static void attach(View view, Listener listener) {
        view.setOnTouchListener(new HorizontalSwipe(view.getContext(), listener));
    }

    private HorizontalSwipe(Context context, final Listener listener) {
        final int minDistance = ViewConfiguration.get(context).getScaledPagingTouchSlop();
        detector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onScroll(MotionEvent down, MotionEvent move,
                                    float distanceX, float distanceY) {
                // Once the touch has moved further than the touch slop
                dragging = true;
                return true;
            }

            @Override
            public boolean onFling(MotionEvent down, MotionEvent up,
                                   float velocityX, float velocityY) {
                if (down == null) {
                    return false;
                }

                float dx = up.getX() - down.getX();
                float dy = up.getY() - down.getY();
                // Far enough, clearly sideways, and still moving that way
                // when the finger lifts
                if (Math.abs(dx) > minDistance && Math.abs(dx) > 2 * Math.abs(dy) &&
                    dx * velocityX > 0) {
                    listener.onSwipe(dx < 0);
                }
                return true;
            }
        });
        // Otherwise a touch held still for a moment before it moves, or one
        // right after a tap, is neither a drag nor a fling, and clicks
        detector.setIsLongpressEnabled(false);
        detector.setOnDoubleTapListener(null);
    }

    // No performClick() here: a tap still reaches the view's onTouchEvent(),
    // which calls it, so a click by an accessibility service does what a tap
    // does, as before
    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouch(View view, MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            dragging = false;
        }
        boolean wasDragging = dragging;
        detector.onTouchEvent(event);
        if (!dragging) {
            // A tap so far, which the view handles
            return false;
        }

        if (!wasDragging) {
            // The view lets go of the touch, as when a scrolling parent takes
            // it over
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            view.onTouchEvent(cancel);
            cancel.recycle();
        }
        return true;
    }
}
