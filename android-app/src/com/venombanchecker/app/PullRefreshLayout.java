package com.venombanchecker.app;

import android.content.Context;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.AbsListView;
import android.widget.FrameLayout;
import android.widget.ScrollView;

/**
 * Custom pull-to-refresh wrapper (no AndroidX): wraps one
 * ScrollView or a page holding a ListView. Pulling down from the
 * very top reveals a shiny gold ring; releasing past the trigger
 * fires the refresh with a haptic tick. The spinner always ends:
 * the refresh action calls finishRefresh(), and a watchdog ends
 * it regardless so it can never stick.
 */
final class PullRefreshLayout extends FrameLayout {
    interface OnRefresh {
        void onRefresh(PullRefreshLayout layout);
    }

    private final View child;
    private final View scrollable; // ScrollView or AbsListView
    private final Ui.PullRingView ring;
    private final OnRefresh listener;
    private final int touchSlop;
    private final float density;
    private float downX, downY;
    private float pullDp;
    private boolean pulling;
    private boolean refreshing;
    private boolean hapticArmed;
    private boolean hapticsEnabled = true;

    void setHapticsEnabled(boolean on) { hapticsEnabled = on; }

    private void tick() {
        if (hapticsEnabled) {
            performHapticFeedback(
                    HapticFeedbackConstants.VIRTUAL_KEY);
        }
    }
    private final Runnable watchdog = new Runnable() {
        @Override public void run() { finishRefresh(); }
    };

    PullRefreshLayout(Context ctx, View child, View scrollable,
                      String contentDescription, OnRefresh listener) {
        super(ctx);
        this.child = child;
        this.scrollable = scrollable;
        this.listener = listener;
        density = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        addView(child, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        ring = new Ui.PullRingView(ctx);
        int size = Math.round(52 * density);
        LayoutParams lp = new LayoutParams(size, size,
                android.view.Gravity.TOP
                        | android.view.Gravity.CENTER_HORIZONTAL);
        lp.topMargin = Math.round(10 * density);
        ring.setLayoutParams(lp);
        ring.setAlpha(0f);
        ring.setContentDescription(contentDescription);
        addView(ring);
        setContentDescription(contentDescription);
    }

    private boolean childAtTop() {
        if (scrollable instanceof ScrollView) {
            return ((ScrollView) scrollable).getScrollY() <= 0;
        }
        if (scrollable instanceof AbsListView) {
            AbsListView list = (AbsListView) scrollable;
            if (list.getChildCount() == 0) return true;
            return list.getFirstVisiblePosition() == 0
                    && list.getChildAt(0).getTop() >= list.getPaddingTop();
        }
        return true;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (refreshing) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                pulling = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                float dy = ev.getY() - downY;
                float dx = ev.getX() - downX;
                if (dy > touchSlop && dy > Math.abs(dx) * 1.4f
                        && childAtTop()) {
                    pulling = true;
                    hapticArmed = false;
                    // Claim the gesture from the scrollable child.
                    MotionEvent cancel = MotionEvent.obtain(ev);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    child.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (!pulling) return false;
                float dragDp = (ev.getY() - downY) / density;
                pullDp = OnlineGate.dampedPull(dragDp);
                applyPull(pullDp);
                if (!hapticArmed && OnlineGate.pullTriggers(pullDp)) {
                    hapticArmed = true;
                    tick();
                } else if (hapticArmed
                        && !OnlineGate.pullTriggers(pullDp)) {
                    hapticArmed = false;
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!pulling) return false;
                pulling = false;
                if (ev.getActionMasked() == MotionEvent.ACTION_UP
                        && OnlineGate.pullTriggers(pullDp)) {
                    startRefresh();
                } else {
                    settleTo(0f);
                }
                pullDp = 0f;
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }

    private void applyPull(float dp) {
        child.setTranslationY(dp * density);
        ring.setTranslationY(Math.max(0f, dp - 58f) * density);
        ring.setAlpha(Math.min(1f, dp / 34f));
        float scale = 0.72f + 0.28f * OnlineGate.pullProgress(dp);
        ring.setScaleX(scale);
        ring.setScaleY(scale);
        ring.setProgress(OnlineGate.pullProgress(dp));
    }

    private void settleTo(float dp) {
        child.animate().translationY(dp * density).setDuration(260)
                .setInterpolator(
                        new android.view.animation.DecelerateInterpolator())
                .start();
        ring.animate()
                .translationY(Math.max(0f, dp - 58f) * density)
                .alpha(dp > 0f ? 1f : 0f)
                .scaleX(1f).scaleY(1f)
                .setDuration(260)
                .setInterpolator(
                        new android.view.animation.DecelerateInterpolator())
                .start();
    }

    private void startRefresh() {
        refreshing = true;
        ring.setSpinning(true);
        settleTo(OnlineGate.PULL_REST_DP);
        tick();
        // Never a stuck spinner, whatever the refresh does.
        removeCallbacks(watchdog);
        postDelayed(watchdog, 9000L);
        if (listener != null) listener.onRefresh(this);
        else finishRefresh();
    }

    /** End the refresh: ring stops, content settles back. */
    void finishRefresh() {
        if (!refreshing) return;
        refreshing = false;
        removeCallbacks(watchdog);
        ring.setSpinning(false);
        ring.setProgress(0f);
        settleTo(0f);
    }

    boolean isRefreshing() { return refreshing; }
}
