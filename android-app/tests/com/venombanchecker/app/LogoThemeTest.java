package com.venombanchecker.app;

/** JVM tests: exact-V logo light/dark variants (LogoTheme). */
public class LogoThemeTest {
    private static int passed = 0;

    private static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
    }

    private static int applyMatrix(float[] m, int green) {
        int[] out = new int[3];
        for (int row = 0; row < 3; row++) {
            float v = m[row * 5 + 1] * green + m[row * 5 + 4];
            out[row] = Math.max(0, Math.min(255, Math.round(v)));
        }
        return 0xFF000000 | (out[0] << 16) | (out[1] << 8) | out[2];
    }

    public static void main(String[] args) {
        // Variants: royal V on white (Light), blue-white V on
        // black (Dark), royal ring + notification tint in both.
        check(LogoTheme.background(true) == 0xFFFFFFFF, "light bg white");
        check(LogoTheme.vColor(true) == 0xFF2563EB, "light V royal");
        check(LogoTheme.background(false) == 0xFF000000, "dark bg black");
        check(LogoTheme.vColor(false) == 0xFFEFF6FF, "dark V blue-white");
        check(LogoTheme.ringColor(true) == LogoTheme.ROYAL, "light ring royal");
        check(LogoTheme.ringColor(false) == LogoTheme.ROYAL, "dark ring royal");
        check(LogoTheme.NOTIFICATION_TINT == LogoTheme.ROYAL,
                "notification tint royal");

        // Duotone anchors: the real logo's backdrop green maps
        // to the theme background, its glass-face green to the
        // theme V colour, in both variants.
        for (boolean light : new boolean[]{true, false}) {
            String name = light ? "light" : "dark";
            check(LogoTheme.mapGreen(light,
                    LogoTheme.SOURCE_BACKDROP_GREEN)
                    == LogoTheme.background(light),
                    name + " backdrop anchor");
            check(LogoTheme.mapGreen(light,
                    LogoTheme.SOURCE_FACE_GREEN)
                    == LogoTheme.vColor(light),
                    name + " face anchor");
            // Matrix form agrees with mapGreen (incl. clamping
            // of highlights beyond the face anchor).
            float[] m = LogoTheme.matrix(light);
            check(m.length == 20 && m[18] == 1f, name + " matrix shape");
            for (int g : new int[]{0, 38, 90, 140, 205, 255}) {
                check(applyMatrix(m, g) == LogoTheme.mapGreen(light, g),
                        name + " matrix==mapGreen g=" + g);
            }
            // Only the green input column is used: the exact
            // artwork's shading drives the recolour, nothing else.
            for (int row = 0; row < 3; row++) {
                check(m[row * 5] == 0f && m[row * 5 + 2] == 0f
                        && m[row * 5 + 3] == 0f,
                        name + " green-only row " + row);
            }
        }
        // Mid-shading (bevel/glow) stays between bg and V.
        int midLight = LogoTheme.mapGreen(true, 140);
        check(midLight != LogoTheme.background(true)
                && midLight != LogoTheme.vColor(true),
                "light bevel shading kept");
        int midDark = LogoTheme.mapGreen(false, 140);
        check(midDark != LogoTheme.background(false)
                && midDark != LogoTheme.vColor(false),
                "dark bevel shading kept");

        // Exact V silhouette: two subpaths (top bar + joined
        // strokes), 4 + 6 corners, fitted inside the viewport.
        String notif = LogoTheme.pathData(24f, 2f);
        check(notif.equals("M8.26,3.64 L22.00,3.64 L19.83,6.91 "
                + "L10.10,6.91 Z M2.00,3.64 L5.56,3.64 L11.98,14.35 "
                + "L15.66,8.26 L19.26,8.26 L11.94,20.36 Z"),
                "notification exact-V path");
        String mono = LogoTheme.pathData(108f, 22f);
        check(mono.equals("M42.02,27.24 L86.00,27.24 L79.06,37.71 "
                + "L47.91,37.71 Z M22.00,27.24 L33.39,27.24 "
                + "L53.93,61.53 L65.71,42.02 L77.23,42.02 "
                + "L53.80,80.76 Z"),
                "monochrome exact-V path");
        // Whole V inside the adaptive safe zone (21..87 of 108).
        for (String pt : mono.replace("M", " ").replace("L", " ")
                .replace("Z", " ").trim().split("\\s+")) {
            String[] xy = pt.split(",");
            float x = Float.parseFloat(xy[0]);
            float y = Float.parseFloat(xy[1]);
            check(x >= 21f && x <= 87f && y >= 21f && y <= 87f,
                    "monochrome point in safe zone " + pt);
        }
        // Not the old generic V: the top bar is a separate
        // subpath and the strokes keep their inner notch.
        check(notif.indexOf('M') != notif.lastIndexOf('M'),
                "two-piece exact V, not generic");

        System.out.println("LogoThemeTest: " + passed + " passed");
    }
}
