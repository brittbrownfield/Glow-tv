package com.glowhome.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.view.animation.PathInterpolator;
import android.widget.HorizontalScrollView;

/**
 * Horizontal row that glides smoothly to the selected card.
 * Android's own "scroll the focused child into view" is switched off, because it
 * fought with our animation and caused the stutter; we do one eased glide instead.
 */
class GlideRow extends HorizontalScrollView {

    private ValueAnimator anim;

    GlideRow(Context c) {
        super(c);
        setHorizontalScrollBarEnabled(false);
        setSmoothScrollingEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
    }

    @Override
    protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        return 0; // we handle scrolling ourselves in glideTo()
    }

    /** Eases the row to the given scroll position (Material-style decelerate). */
    void glideTo(int x) {
        int max = Math.max(0, getChildCount() > 0 ? getChildAt(0).getWidth() - getWidth() : 0);
        int target = Math.max(0, Math.min(x, max));
        if (anim != null) anim.cancel();
        int from = getScrollX();
        if (from == target) return;
        anim = ValueAnimator.ofInt(from, target);
        anim.setDuration(260);
        anim.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        anim.addUpdateListener(a -> scrollTo((int) a.getAnimatedValue(), 0));
        anim.start();
    }
}
