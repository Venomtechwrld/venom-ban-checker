package com.venombanchecker.app;

import android.content.Context;
import android.widget.FrameLayout;

/**
 * Flat page background: one solid colour, white in Light and
 * black in Dark, matching {@link Ui#background}.
 *
 * This replaces the old looping brand-motion video, poster
 * frame, tint and scrim. There is no video decode, no texture,
 * no parallax and no watermark any more; the class name and
 * its full API are kept so MainActivity compiles unchanged,
 * and the lifecycle/animation calls are harmless no-ops.
 */
final class MotionBackground extends FrameLayout {

    private Ui.Palette pal;

    MotionBackground(Context ctx, Ui.Palette pal, int themeIdx) {
        super(ctx);
        this.pal = pal;
        setClickable(false);
        setFocusable(false);
        applyTheme();
    }

    void setPalette(Ui.Palette p, int idx) {
        pal = p;
        applyTheme();
    }

    /** No video to pause; kept for API compatibility. */
    void setLowBattery(boolean low) {}

    /** No parallax or scroll tint; kept for API compatibility. */
    void onPageScroll(int scrollY) {}

    /** Nothing animates; kept for API compatibility. */
    void setAnimated(boolean on) {}

    void onResume() {}

    void onPause() {}

    void release() {}

    private void applyTheme() {
        setBackgroundColor(pal.bgMid);
    }
}
