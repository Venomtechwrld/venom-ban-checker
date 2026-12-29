package com.venombanchecker.app;

/** Pure math for the illuminated motion background (JVM-testable). */
final class BgMath {
    private BgMath() {}

    /** Scale factors so a square video covers a w x h view (object-fit cover). */
    static float[] coverScale(int w, int h) {
        if (w <= 0 || h <= 0) return new float[]{1f, 1f};
        float d = Math.max(w, h);
        return new float[]{d / w, d / h};
    }

    /** Video opacity per theme (Dark strong, Light faint).
     *  Legacy fancy-theme indices read as Dark. */
    static float alphaForTheme(int themeIdx) {
        return themeIdx == 1 ? 0.30f : 0.64f;
    }

    /** Tint overlay alpha per theme: Light none, Dark gentle. */
    static int tintAlphaForTheme(int themeIdx) {
        return themeIdx == 1 ? 0 : 16;
    }

    /** Low battery (<=15%, not charging): pause the motion video. */
    static boolean pauseForBattery(int levelPercent, boolean charging) {
        return levelPercent >= 0 && levelPercent <= 15 && !charging;
    }

    /**
     * Parallax-ish scroll tint: as the page scrolls, the scrim
     * deepens slightly (0 at top, up to +36 alpha) so cards stay
     * readable and the background feels layered — no black flash,
     * the poster always sits under the video.
     */
    static int scrollTintAlpha(int scrollY) {
        if (scrollY <= 0) return 0;
        return Math.min(36, scrollY / 24);
    }
}
