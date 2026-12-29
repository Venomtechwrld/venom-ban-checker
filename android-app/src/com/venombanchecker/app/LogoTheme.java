package com.venombanchecker.app;

import java.util.Locale;

/**
 * Light/dark variants of the real logo, exact V only.
 *
 * The artwork is never redrawn or replaced. Two faithful
 * presentations of the existing logo (res/drawable-nodpi/logo.jpg,
 * the bot's real profile picture, 512x512) are defined here:
 *
 * 1. Duotone recolour ({@link #matrix(boolean)}): the original
 *    bitmap's own pixels are mapped by their green channel --
 *    the dark teal backdrop becomes white (Light) or black
 *    (Dark), the turquoise glass V becomes royal blue (Light)
 *    or blue-white (Dark). Every edge, bevel and glow pixel of
 *    the real logo stays exactly where it was; only its colour
 *    adapts to the theme. Used by Ui.LogoView in the app, the
 *    notification large icon, and (same anchors, in
 *    tools/make_icons.py) the launcher foreground tiles.
 *
 * 2. Exact silhouette ({@link #pathData(float, float)}): the
 *    three-piece V traced from the logo's own pixels -- the
 *    top trapezoid bar, the long left stroke and the shorter
 *    right stroke meeting at the bottom tip, with the inner
 *    notch where the strokes cross. Measured corner points in
 *    the 512x512 source are kept below; the traced outline
 *    covers 93% of the logo's bright-pixel mask (the old
 *    generic V notification icon covered 43%). Used where
 *    Android needs a single-colour shape: the notification
 *    small icon (res/drawable/ic_stat_venom.xml) and the
 *    themed/monochrome launcher icon
 *    (res/drawable/ic_launcher_monochrome.xml). The XML files
 *    carry the pathData generated here; LogoThemeTest and the
 *    resource check in tools/run_tests.sh keep them in sync.
 *
 * Pure Java (no Android imports) so it is unit-testable on the
 * JVM like the other core classes.
 */
final class LogoTheme {
    private LogoTheme() {}

    /** Royal blue: the V in Light, the ring and the
     *  notification tint in both themes. Matches Ui.ACCENT. */
    static final int ROYAL = 0xFF2563EB;
    /** Light backdrop: white page, royal V. */
    static final int LIGHT_BACKGROUND = 0xFFFFFFFF;
    static final int LIGHT_V = ROYAL;
    /** Dark backdrop: black page, blue-white V. */
    static final int DARK_BACKGROUND = 0xFF000000;
    static final int DARK_V = 0xFFEFF6FF;
    /** Notification small-icon tint (Android tints the white
     *  silhouette with this colour in the shade). */
    static final int NOTIFICATION_TINT = ROYAL;

    /** Source green-channel anchors in the real logo: the dark
     *  backdrop sits near 38, the turquoise glass face near
     *  205. The duotone maps 38 to the theme background and
     *  205 to the theme V colour; bevels/glow in between keep
     *  their shading, highlights beyond 205 clamp. */
    static final int SOURCE_BACKDROP_GREEN = 38;
    static final int SOURCE_FACE_GREEN = 205;

    static int background(boolean light) {
        return light ? LIGHT_BACKGROUND : DARK_BACKGROUND;
    }

    static int vColor(boolean light) {
        return light ? LIGHT_V : DARK_V;
    }

    /** Ring around the in-app logo: royal in both themes. */
    static int ringColor(boolean light) {
        return ROYAL;
    }

    private static int channel(int color, int shift) {
        return (color >> shift) & 0xFF;
    }

    private static int clamp255(float v) {
        if (v < 0f) return 0;
        if (v > 255f) return 255;
        return Math.round(v);
    }

    /**
     * The duotone colour for one source pixel, by its green
     * channel value (0-255). Mirrors {@link #matrix(boolean)}
     * with Android's output clamping applied, for tests and
     * for tools/make_icons.py to stay in agreement with.
     */
    static int mapGreen(boolean light, int green) {
        float t = (green - SOURCE_BACKDROP_GREEN)
                / (float) (SOURCE_FACE_GREEN - SOURCE_BACKDROP_GREEN);
        int bg = background(light);
        int v = vColor(light);
        int r = clamp255(channel(bg, 16)
                + (channel(v, 16) - channel(bg, 16)) * t);
        int g = clamp255(channel(bg, 8)
                + (channel(v, 8) - channel(bg, 8)) * t);
        int b = clamp255(channel(bg, 0)
                + (channel(v, 0) - channel(bg, 0)) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /**
     * 4x5 colour matrix (android.graphics.ColorMatrix layout)
     * implementing the duotone: each output channel is an
     * affine function of the source green channel only, alpha
     * unchanged. Applying it to the real logo bitmap recolours
     * the exact artwork; nothing is redrawn.
     */
    static float[] matrix(boolean light) {
        int bg = background(light);
        int v = vColor(light);
        float span = SOURCE_FACE_GREEN - SOURCE_BACKDROP_GREEN;
        float[] m = new float[20];
        for (int row = 0; row < 3; row++) {
            int shift = 16 - row * 8;
            float slope = (channel(v, shift) - channel(bg, shift)) / span;
            m[row * 5 + 1] = slope; // green input column
            m[row * 5 + 4] = channel(bg, shift)
                    - slope * SOURCE_BACKDROP_GREEN;
        }
        m[18] = 1f; // alpha unchanged
        return m;
    }

    // ---- Exact V silhouette, traced from the real logo -------
    // Corner points in the 512x512 source, measured from the
    // bright turquoise mask: top bar first, then the joined
    // left/right strokes as one concave polygon (inner notch
    // at 265,354; bottom tip at 264,501).
    private static final float[][] TOP_BAR = {
            {174f, 92f}, {510f, 92f}, {457f, 172f}, {219f, 172f}};
    private static final float[][] STROKES = {
            {21f, 92f}, {108f, 92f}, {265f, 354f},
            {355f, 205f}, {443f, 205f}, {264f, 501f}};
    /** Silhouette bounding box in source pixels. */
    private static final float SRC_LEFT = 21f, SRC_TOP = 92f;
    private static final float SRC_WIDTH = 489f;  // 510 - 21
    private static final float SRC_HEIGHT = 409f; // 501 - 92

    /**
     * SVG-style pathData for the exact V fitted (aspect kept,
     * centred) into a square viewport with the given inset on
     * every side. Notification icon: pathData(24, 2).
     * Monochrome launcher icon: pathData(108, 22), which keeps
     * the whole V inside the adaptive-icon safe zone.
     */
    static String pathData(float viewport, float inset) {
        float scale = Math.min((viewport - 2f * inset) / SRC_WIDTH,
                (viewport - 2f * inset) / SRC_HEIGHT);
        float xOff = (viewport - SRC_WIDTH * scale) / 2f
                - SRC_LEFT * scale;
        float yOff = (viewport - SRC_HEIGHT * scale) / 2f
                - SRC_TOP * scale;
        StringBuilder out = new StringBuilder();
        appendPolygon(out, TOP_BAR, scale, xOff, yOff);
        out.append(' ');
        appendPolygon(out, STROKES, scale, xOff, yOff);
        return out.toString();
    }

    private static void appendPolygon(StringBuilder out, float[][] pts,
                                      float scale, float xOff, float yOff) {
        for (int i = 0; i < pts.length; i++) {
            out.append(i == 0 ? 'M' : 'L');
            out.append(String.format(Locale.US, "%.2f,%.2f",
                    pts[i][0] * scale + xOff,
                    pts[i][1] * scale + yOff));
            if (i < pts.length - 1) out.append(' ');
        }
        out.append(" Z");
    }
}
