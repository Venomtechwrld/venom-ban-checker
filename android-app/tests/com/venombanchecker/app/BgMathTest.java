package com.venombanchecker.app;

/** JVM tests: illuminated motion background cover/theme math. */
public class BgMathTest {
    private static int passed = 0;

    private static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
    }

    private static boolean near(float a, float b) {
        return Math.abs(a - b) < 0.001f;
    }

    public static void main(String[] args) {
        // Portrait phone: square video covers height, width overflows.
        float[] p = BgMath.coverScale(1080, 2400);
        check(near(p[0], 2400f / 1080f) && near(p[1], 1f), "portrait cover");
        // Landscape: covers width.
        float[] l = BgMath.coverScale(2400, 1080);
        check(near(l[0], 1f) && near(l[1], 2400f / 1080f), "landscape cover");
        // Square: no scaling.
        float[] s = BgMath.coverScale(800, 800);
        check(near(s[0], 1f) && near(s[1], 1f), "square cover");
        // Degenerate sizes never divide by zero.
        float[] z = BgMath.coverScale(0, 0);
        check(near(z[0], 1f) && near(z[1], 1f), "zero cover safe");
        // Displayed size always covers both dimensions.
        int[][] sizes = {{720, 1600}, {1080, 2400}, {1440, 900}, {600, 1024}};
        for (int[] wh : sizes) {
            float[] sc = BgMath.coverScale(wh[0], wh[1]);
            check(wh[0] * sc[0] >= Math.max(wh[0], wh[1]) - 0.01f
                    && wh[1] * sc[1] >= Math.max(wh[0], wh[1]) - 0.01f,
                    "covers " + wh[0] + "x" + wh[1]);
        }
        // Theme illumination: Dark strong, Light faint. Legacy
        // fancy-theme indices (2-5) and unknown values read as Dark.
        check(BgMath.alphaForTheme(0) > 0.6f, "dark illuminates");
        check(BgMath.alphaForTheme(1) < 0.35f, "light faint");
        for (int legacy = 2; legacy <= 5; legacy++) {
            check(BgMath.alphaForTheme(legacy) == BgMath.alphaForTheme(0),
                    "legacy theme " + legacy + " migrates to dark");
            check(BgMath.tintAlphaForTheme(legacy)
                    == BgMath.tintAlphaForTheme(0),
                    "legacy theme " + legacy + " tint is dark");
        }
        check(BgMath.alphaForTheme(99) == BgMath.alphaForTheme(0), "unknown theme dark");
        check(BgMath.tintAlphaForTheme(1) == 0, "light no tint");
        check(BgMath.tintAlphaForTheme(0) > 0, "dark gentle tint");
        System.out.println("BgMathTest: " + passed + " checks passed");
    }
}
