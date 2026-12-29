package com.venombanchecker.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.content.res.ColorStateList;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Switch;

/**
 * Flat Telegram-style design system.
 *
 * Light: white page, black text, light-grey surfaces.
 * Dark: black page, white text, dark-grey surfaces.
 * Royal blue {@link #ACCENT} is the primary action / selection
 * colour only -- it is not the whole palette. Meaning carries
 * its own standard colour: green success / not banned, red
 * danger / banned, amber warning and favourite, violet premium,
 * gold/silver/bronze podium ranks, and a varied categorical set
 * for charts ({@link #chartColors(Palette)}). No glass, no glow,
 * no gradients, no watermark, no video background: every surface
 * below is a flat solid fill with, at most, a hairline stroke
 * and a ripple masked to the surface's own rounded corners, so
 * a tap or keyboard focus never draws a square outline.
 *
 * Surfaces are classified by job, not by look: page / card /
 * hero / dialog / sheet, interactive card / list row / selected
 * row, primary / secondary / ghost / destructive / success
 * buttons, chip / segmented item, bottom-nav bar / item, input,
 * badge / icon well, progress track / fill, and switches.
 *
 * Full-screen: {@link #enableEdgeToEdge(Activity, Palette)}
 * lays the window out behind the status bar, navigation bar and
 * display cutout (notch) with transparent bars, and
 * {@link #applySafeInsets(View, SafeInsetsListener)} /
 * {@link #applySafePadding(View, int, int, int, int)} keep
 * content inside the safe area. The page background still fills
 * the whole screen; only content is padded.
 *
 * All pre-existing public (package) APIs are preserved so
 * MainActivity and friends compile unchanged.
 */
final class Ui {
    private Ui() {}

    /** Primary action / selection: royal blue, both themes. */
    static final int ACCENT = 0xFF2563EB;
    /** Pressed state of the accent (flat, one step deeper). */
    static final int ACCENT_PRESSED = 0xFF1D4ED8;
    /** Information is the primary colour, named for its job. */
    static final int INFO = ACCENT;
    /** Status only: not banned / active / success. */
    static final int GREEN = 0xFF16A34A;
    static final int SUCCESS = GREEN;
    /** Status only: banned / destructive / danger. */
    static final int RED = 0xFFDC2626;
    static final int DANGER = RED;
    /** Warning / unknown / needs attention (never blue). */
    static final int WARNING = 0xFFD97706;
    /** Favourite / star / first place. */
    static final int FAVORITE = 0xFFF59E0B;
    /** Premium / special, distinct from primary actions. */
    static final int PREMIUM = 0xFF7C3AED;

    static final class Palette {
        final String name;
        final int bgTop, bgMid, bgBot, card, cardAlt, stroke, text, sub, accent, accent2, onAccent, input;
        /** Semantic colours, tuned per theme for readable text
         *  and fills on that theme's page/card surfaces. */
        final int success, warning, danger, info, favorite, premium;
        final boolean light;

        Palette(String name, boolean light, int bgTop, int bgMid, int bgBot, int card, int cardAlt,
                int stroke, int text, int sub, int accent, int accent2, int onAccent, int input,
                int success, int warning, int danger, int favorite, int premium) {
            this.name = name; this.light = light;
            this.bgTop = bgTop; this.bgMid = bgMid; this.bgBot = bgBot;
            this.card = card; this.cardAlt = cardAlt; this.stroke = stroke;
            this.text = text; this.sub = sub; this.accent = accent; this.accent2 = accent2;
            this.onAccent = onAccent; this.input = input;
            this.success = success; this.warning = warning; this.danger = danger;
            this.info = accent; this.favorite = favorite; this.premium = premium;
        }
    }

    static final Palette[] THEMES = {
        // Dark: black page, white text, grey surfaces.
        // bgTop/bgMid/bgBot are one flat black (kept as three
        // fields for API compatibility); accent2 == accent so
        // any legacy two-stop use renders flat royal blue.
        new Palette("Dark", false, 0xFF000000, 0xFF000000, 0xFF000000,
                0xFF1C1C1E, 0xFF2C2C2E, 0xFF38383A, 0xFFFFFFFF, 0xFFAEAEB2,
                ACCENT, ACCENT, 0xFFFFFFFF, 0xFF2C2C2E,
                0xFF22C55E, 0xFFFBBF24, 0xFFF87171, 0xFFFBBF24, 0xFFA78BFA),
        // Light: white page, black text, grey surfaces.
        // Input is white so a field reads clearly inside a
        // grey card; its hairline stroke defines it on white.
        new Palette("Light", true, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF,
                0xFFF5F5F7, 0xFFECECF0, 0xFFD9D9DE, 0xFF000000, 0xFF636366,
                ACCENT, ACCENT, 0xFFFFFFFF, 0xFFFFFFFF,
                0xFF15803D, 0xFFB45309, 0xFFDC2626, 0xFFD97706, 0xFF7C3AED),
    };

    static final int THEME_DARK = 0;
    static final int THEME_LIGHT = 1;
    /** Theme setting 6 = Auto (follows the phone's light/dark).
     *  The value is kept from older builds so a saved Auto choice
     *  still reads as Auto; every other legacy value (the removed
     *  fancy themes, 2-5, and anything unknown) migrates to Dark. */
    static final int THEME_AUTO = 6;

    /** Normalize any saved theme setting to Dark/Light/Auto. */
    static int normalizeThemeSetting(int setting) {
        if (setting == THEME_LIGHT || setting == THEME_AUTO) return setting;
        return THEME_DARK;
    }

    static Palette theme(int idx) {
        return THEMES[idx == THEME_LIGHT ? THEME_LIGHT : THEME_DARK];
    }

    /** Resolve Auto to Dark (0) or Light (1) from system night mode. */
    static int resolveTheme(int setting, boolean systemNight) {
        int normalized = normalizeThemeSetting(setting);
        if (normalized == THEME_AUTO) {
            return systemNight ? THEME_DARK : THEME_LIGHT;
        }
        return normalized;
    }

    /** Status green, readable as text/fill in either theme. */
    static int statusGreen(Palette p) { return p.success; }

    /** Status red, readable as text/fill in either theme. */
    static int statusRed(Palette p) { return p.danger; }

    /** Warning amber (unknown / blocked / attention). */
    static int statusAmber(Palette p) { return p.warning; }

    /** Favourite gold. */
    static int favorite(Palette p) { return p.favorite; }

    /** Premium violet. */
    static int premium(Palette p) { return p.premium; }

    /**
     * Categorical chart colours: neighbouring series are told
     * apart by hue, not by shades of blue. Royal blue leads (it
     * is the primary), then emerald, amber, violet, rose, sky,
     * orange, teal-green, pink and indigo. Light values are the
     * deeper step of each hue so bars/labels read on white;
     * Dark values are the brighter step for black.
     */
    static int[] chartColors(Palette p) {
        if (p.light) {
            return new int[]{0xFF2563EB, 0xFF059669, 0xFFD97706,
                    0xFF7C3AED, 0xFFE11D48, 0xFF0284C7, 0xFFEA580C,
                    0xFF0D9488, 0xFFDB2777, 0xFF4F46E5};
        }
        return new int[]{0xFF3B82F6, 0xFF34D399, 0xFFFBBF24,
                0xFFA78BFA, 0xFFFB7185, 0xFF38BDF8, 0xFFFB923C,
                0xFF2DD4BF, 0xFFF472B6, 0xFF818CF8};
    }

    /** One categorical colour by index (wraps, negatives safe). */
    static int chartColor(Palette p, int index) {
        int[] colors = chartColors(p);
        return colors[Math.abs(index) % colors.length];
    }

    static int alpha(int color, int a) {
        return (a << 24) | (color & 0x00FFFFFF);
    }

    static int mix(int c1, int c2, float t) {
        int r = (int) (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t);
        int g = (int) (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t);
        int b = (int) (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t);
        return Color.rgb(r, g, b);
    }

    /** Flat page background: solid white (Light) / black (Dark). */
    static Drawable background(Palette p) {
        return new ColorDrawable(p.bgMid);
    }

    /*
     * Rank stop arrays, kept for API compatibility (podium
     * blocks, share card). Flat: every stop is the same solid
     * colour, so any gradient built from them renders as one
     * flat fill -- but each rank keeps its own standard colour:
     * gold, silver and bronze, never three shades of blue.
     */
    static int[] goldStops() {
        return new int[]{0xFFF59E0B, 0xFFF59E0B};
    }

    static int[] silverStops() {
        return new int[]{0xFF9CA3AF, 0xFF9CA3AF};
    }

    static int[] bronzeStops() {
        return new int[]{0xFFB45309, 0xFFB45309};
    }

    /** Rank colour for trophy/count text: gold, silver, bronze. */
    static int medalColor(Palette p, int rank) {
        if (rank == 0) return p.favorite;
        if (rank == 1) return p.light ? 0xFF6B7280 : 0xFFD1D5DB;
        return p.light ? 0xFF92400E : 0xFFD97706;
    }

    /**
     * Podium block surface by rank: pale gold, silver and bronze
     * tints. Light tints on purpose: the rank numeral drawn on
     * the block is dark in both themes, so it stays readable.
     */
    static int[] medalStops(int rank) {
        int c = rank == 0 ? 0xFFFEF3C7
                : rank == 1 ? 0xFFE5E7EB : 0xFFFDE8D7;
        return new int[]{c, c};
    }

    /** Legacy accent stops: flat royal blue in both themes. */
    static int[] gemStops(Palette p) {
        return new int[]{ACCENT, ACCENT};
    }

    // ---- Classified surfaces ---------------------------------
    // Every interactive surface below is built by statefulSurface:
    // a StateListDrawable (disabled / pressed / focused / normal,
    // all with the same rounded corners and bounds, so nothing
    // shifts or clips) inside a RippleDrawable whose mask has
    // those same corners. A tap ripple and a keyboard-focus ring
    // therefore always follow the rounded shape -- never the
    // square default highlight. Pair with clearSquareFocus(root)
    // once per screen to switch that default highlight off.

    private static float safeRadius(float radiusPx) {
        return Math.max(0f, radiusPx);
    }

    /** Focus-ring width scaled from the corner radius the caller
     *  already converted from dp (about 2dp at a 14dp radius). */
    private static int focusStrokePx(float radiusPx) {
        return Math.max(2, Math.min(6, Math.round(radiusPx / 7f)));
    }

    private static GradientDrawable shape(int fill, int stroke,
                                          int strokePx, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(safeRadius(radiusPx));
        if (stroke != 0 && strokePx > 0) d.setStroke(strokePx, stroke);
        return d;
    }

    private static Drawable ripple(int rippleColor, Drawable content,
                                   float radiusPx) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(safeRadius(radiusPx));
        return new RippleDrawable(
                ColorStateList.valueOf(rippleColor), content, mask);
    }

    /**
     * One interactive surface with standard states. The focused
     * state is a rounded ring drawn inside the same bounds (no
     * square outline, no layout shift); pressed deepens the fill;
     * disabled fades to the neutral surface. {@code stroke} is
     * the resting hairline (0 for none), {@code focusStroke} the
     * focus-ring colour.
     */
    private static Drawable statefulSurface(Palette p, int fill,
            int pressedFill, int stroke, int focusStroke,
            int rippleColor, float radiusPx) {
        float r = safeRadius(radiusPx);
        int ring = focusStrokePx(r);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                shape(alpha(p.cardAlt, 150), alpha(p.stroke, 120), 1, r));
        states.addState(new int[]{android.R.attr.state_pressed,
                        android.R.attr.state_focused},
                shape(pressedFill, focusStroke, ring, r));
        states.addState(new int[]{android.R.attr.state_focused},
                shape(fill, focusStroke, ring, r));
        states.addState(new int[]{android.R.attr.state_pressed},
                shape(pressedFill, stroke, stroke != 0 ? 1 : 0, r));
        states.addState(new int[]{},
                shape(fill, stroke, stroke != 0 ? 1 : 0, r));
        return ripple(rippleColor, states, r);
    }

    /** Flat card: solid grey surface, hairline stroke. */
    static Drawable card(Palette p, float radiusPx) {
        return rounded(p.card, p.stroke, radiusPx);
    }

    /** A card that is itself tappable: card fill, standard states. */
    static Drawable interactiveCard(Palette p, float radiusPx) {
        return statefulSurface(p, p.card, p.cardAlt, p.stroke, ACCENT,
                alpha(p.text, p.light ? 26 : 36), radiusPx);
    }

    /**
     * Emphasised flat surface (identity/profile header, gate
     * note): one grey step deeper than a card, hairline stroke.
     * No accent wash.
     */
    static Drawable heroCard(Palette p, float radiusPx) {
        return rounded(p.cardAlt, p.stroke, radiusPx);
    }

    /** Grouped-list section surface (rows sit inside it). */
    static Drawable sectionSurface(Palette p, float radiusPx) {
        return card(p, radiusPx);
    }

    /** Dialog / popup surface: page colour lifted by a hairline,
     *  so it reads as its own layer in both themes. */
    static Drawable dialogSurface(Palette p, float radiusPx) {
        return rounded(p.light ? 0xFFFFFFFF : 0xFF1C1C1E,
                p.stroke, radiusPx);
    }

    /** Bottom-sheet surface: rounded top corners only, square
     *  bottom edge flush with the screen (no floating gap). */
    static Drawable sheetSurface(Palette p, float radiusPx) {
        float r = safeRadius(radiusPx);
        GradientDrawable d = new GradientDrawable();
        d.setColor(p.light ? 0xFFFFFFFF : 0xFF1C1C1E);
        d.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        d.setStroke(1, p.stroke);
        return d;
    }

    /**
     * Standard list / settings row inside a card: transparent at
     * rest (the card shows through), neutral pressed fill, royal
     * focus ring, rounded ripple. Give the row a radius a step
     * smaller than its card so the ripple stays inside it.
     */
    static Drawable listRow(Palette p, float radiusPx) {
        return statefulSurface(p, 0x00000000,
                alpha(p.text, p.light ? 14 : 22), 0, ACCENT,
                alpha(p.text, p.light ? 26 : 36), radiusPx);
    }

    /** Alias naming the same standard row by its other job. */
    static Drawable row(Palette p, float radiusPx) {
        return listRow(p, radiusPx);
    }

    /** Selected list row: pale royal tint + royal hairline. */
    static Drawable selectedRow(Palette p, float radiusPx) {
        return statefulSurface(p, alpha(ACCENT, p.light ? 22 : 40),
                alpha(ACCENT, p.light ? 36 : 58),
                alpha(ACCENT, 130), ACCENT,
                alpha(ACCENT, 52), radiusPx);
    }

    /** Bottom navigation bar surface: flat grey, hairline. */
    static Drawable navBar(Palette p, float radiusPx) {
        return rounded(p.card, p.stroke, radiusPx);
    }

    /**
     * One bottom-navigation item. Selected: flat royal blue
     * (pair with onAccent icon/label). Unselected: transparent
     * with a neutral ripple (pair with sub icon/label) -- set it
     * in both states so every item has proper press feedback and
     * the selected pill never jumps. Focus is a rounded ring.
     */
    static Drawable navItem(Palette p, boolean selected, float radiusPx) {
        if (selected) return primaryButton(p, radiusPx);
        return statefulSurface(p, 0x00000000,
                alpha(p.text, p.light ? 14 : 22), 0, ACCENT,
                alpha(p.text, p.light ? 26 : 36), radiusPx);
    }

    /** Segmented-control track (theme selector and similar). */
    static Drawable segmentedTrack(Palette p, float radiusPx) {
        return rounded(p.cardAlt, p.stroke, radiusPx);
    }

    /** One segment: selected royal blue, else transparent. */
    static Drawable segmentedItem(Palette p, boolean selected,
                                  float radiusPx) {
        return navItem(p, selected, radiusPx);
    }

    /** Flat icon well: grey surface, hairline stroke. */
    static Drawable iconBadge(Palette p, float radiusPx) {
        return rounded(p.cardAlt, p.stroke, radiusPx);
    }

    /**
     * Icon well tinted by meaning: pass a semantic colour
     * (success, warning, danger, favorite, premium, a chart
     * colour) and pair it with that same colour for the icon,
     * so rows are told apart by hue instead of all being blue.
     */
    static Drawable iconBadge(Palette p, float radiusPx, int tint) {
        return rounded(alpha(tint, p.light ? 26 : 40),
                alpha(tint, p.light ? 70 : 100), radiusPx);
    }

    /** Small status/count badge in a semantic colour. */
    static Drawable badge(Palette p, float radiusPx, int tint) {
        return iconBadge(p, radiusPx, tint);
    }

    /** Progress / meter track. */
    static Drawable progressTrack(Palette p, float radiusPx) {
        return rounded(alpha(p.stroke, 130), 0, radiusPx);
    }

    /** Progress / meter fill in the colour of what it measures. */
    static Drawable progressFill(int color, float radiusPx) {
        return rounded(color, 0, radiusPx);
    }

    static Drawable rounded(int fill, int stroke, float radiusPx) {
        return shape(fill, stroke, 1, radiusPx);
    }

    /** Hairline divider in the theme stroke colour. */
    static Drawable divider(Palette p) {
        return new ColorDrawable(p.stroke);
    }

    /**
     * Primary action: flat royal blue, white ripple, one-step
     * deeper blue while pressed, white focus ring inside the
     * corners. Pair with onAccent text/icon.
     */
    static Drawable primaryButton(Palette p, float radiusPx) {
        return statefulSurface(p, ACCENT, ACCENT_PRESSED, 0,
                0xFFFFFFFF, alpha(0xFFFFFFFF, 64), radiusPx);
    }

    /**
     * Secondary action: neutral grey surface (not blue), for the
     * lesser of two choices. Pair with text-colour label/icon.
     */
    static Drawable secondaryButton(Palette p, float radiusPx) {
        return statefulSurface(p, p.cardAlt,
                p.light ? 0xFFDCDCE1 : 0xFF3A3A3C,
                p.stroke, ACCENT,
                alpha(p.text, p.light ? 26 : 36), radiusPx);
    }

    /**
     * Ghost action: flat pale royal-blue tint, royal ripple.
     * Pair with accent text/icon.
     */
    static Drawable ghostButton(Palette p, float radiusPx) {
        return statefulSurface(p, alpha(ACCENT, p.light ? 20 : 38),
                alpha(ACCENT, p.light ? 38 : 60), 0, ACCENT,
                alpha(ACCENT, 52), radiusPx);
    }

    /** Destructive action: flat red. Pair with white text/icon. */
    static Drawable destructiveButton(Palette p, float radiusPx) {
        int fill = p.light ? RED : 0xFFB91C1C;
        return statefulSurface(p, fill, 0xFF991B1B, 0, 0xFFFFFFFF,
                alpha(0xFFFFFFFF, 64), radiusPx);
    }

    /** Confirming/success action: flat green, white text/icon. */
    static Drawable successButton(Palette p, float radiusPx) {
        int fill = p.light ? 0xFF15803D : 0xFF166534;
        return statefulSurface(p, fill, 0xFF14532D, 0, 0xFFFFFFFF,
                alpha(0xFFFFFFFF, 64), radiusPx);
    }

    /**
     * Text field surface. Focused: flat input fill with a solid
     * royal-blue border (no halo, no glow, same bounds as
     * unfocused so nothing shifts). Unfocused: hairline stroke.
     * Prefer {@link #inputFieldStateful(Palette, float)} where
     * the field itself can carry the state list.
     */
    static Drawable inputField(Palette p, float radiusPx, boolean focused) {
        float r = safeRadius(radiusPx);
        if (focused) return shape(p.input, ACCENT, focusStrokePx(r), r);
        return shape(p.input, p.stroke, 1, r);
    }

    /** Input surface that recolours itself on focus/disabled. */
    static Drawable inputFieldStateful(Palette p, float radiusPx) {
        float r = safeRadius(radiusPx);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                shape(alpha(p.cardAlt, 150), alpha(p.stroke, 120), 1, r));
        states.addState(new int[]{android.R.attr.state_focused},
                shape(p.input, ACCENT, focusStrokePx(r), r));
        states.addState(new int[]{}, shape(p.input, p.stroke, 1, r));
        return states;
    }

    /** Legacy name for the focused field; now a flat blue border. */
    static Drawable focusHalo(Palette p, float radiusPx) {
        return inputField(p, radiusPx, true);
    }

    /** Filter/segment chip: selected royal blue, else flat grey. */
    static Drawable chip(Palette p, boolean selected, float radiusPx) {
        if (selected) return primaryButton(p, radiusPx);
        return statefulSurface(p, p.cardAlt,
                p.light ? 0xFFDCDCE1 : 0xFF3A3A3C,
                p.stroke, ACCENT,
                alpha(p.text, p.light ? 26 : 36), radiusPx);
    }

    /**
     * Switch off Android's square default focus highlight for a
     * whole screen (API 26+; older versions draw none). Call once
     * on the root after building it -- it walks every child, so
     * navigation, overlays and dialogs' content are covered too,
     * not just the page. Focus stays visible through the rounded
     * rings in the surfaces above.
     */
    static void clearSquareFocus(View view) {
        if (view == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            view.setDefaultFocusHighlightEnabled(false);
        }
        // Nothing in this design clips to an outline; an outline
        // clip is what squares off rounded corners and shadows.
        view.setClipToOutline(false);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                clearSquareFocus(group.getChildAt(i));
            }
        }
    }

    // ---- Full-screen (edge-to-edge) + safe insets ------------

    /** Safe-area insets in pixels: system bars + display cutout.
     *  {@code imeBottom} is the keyboard height, reported
     *  separately so the caller chooses between adjustResize and
     *  padding for it -- applying both would double-count. */
    static final class SafeInsets {
        final int left, top, right, bottom, imeBottom;
        SafeInsets(int left, int top, int right, int bottom,
                   int imeBottom) {
            this.left = left; this.top = top; this.right = right;
            this.bottom = bottom; this.imeBottom = imeBottom;
        }
    }

    interface SafeInsetsListener {
        void onSafeInsets(SafeInsets insets);
    }

    /**
     * Lay the window out over the whole screen -- behind the
     * status bar, the navigation/gesture bar and the display
     * cutout (notch) -- with transparent bars whose icons follow
     * the palette (dark icons on the white Light page, white
     * icons on the black Dark page). Call in onCreate before
     * setContentView and again whenever the theme changes; then
     * keep content clear of the bars with applySafeInsets or
     * applySafePadding. The page background fills every pixel;
     * only content is inset.
     */
    static void enableEdgeToEdge(Activity activity, Palette p) {
        if (activity != null) enableEdgeToEdge(activity.getWindow(), p);
    }

    static void enableEdgeToEdge(Window window, Palette p) {
        if (window == null || p == null) return;
        window.addFlags(WindowManager.LayoutParams
                .FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.clearFlags(WindowManager.LayoutParams
                .FLAG_TRANSLUCENT_STATUS
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        window.setStatusBarColor(0x00000000);
        window.setNavigationBarColor(0x00000000);
        if (Build.VERSION.SDK_INT >= 28) {
            // Draw into the notch area on every edge.
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.layoutInDisplayCutoutMode = WindowManager
                    .LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attrs);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            // No system scrim behind the gesture bar: the page
            // colour itself runs to the edge.
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController controller =
                    window.getInsetsController();
            if (controller != null) {
                int lightBars = android.view.WindowInsetsController
                        .APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController
                        .APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(
                        p.light ? lightBars : 0, lightBars);
            }
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (p.light) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    /** Extract the safe area from window insets (all API levels
     *  this app supports, minSdk 24). */
    static SafeInsets safeInsets(WindowInsets insets) {
        if (insets == null) return new SafeInsets(0, 0, 0, 0, 0);
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars()
                            | WindowInsets.Type.displayCutout());
            int ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
            return new SafeInsets(bars.left, bars.top, bars.right,
                    bars.bottom, ime);
        }
        int left = insets.getSystemWindowInsetLeft();
        int top = insets.getSystemWindowInsetTop();
        int right = insets.getSystemWindowInsetRight();
        int bottom = insets.getSystemWindowInsetBottom();
        if (Build.VERSION.SDK_INT >= 28
                && insets.getDisplayCutout() != null) {
            android.view.DisplayCutout cutout = insets.getDisplayCutout();
            left = Math.max(left, cutout.getSafeInsetLeft());
            top = Math.max(top, cutout.getSafeInsetTop());
            right = Math.max(right, cutout.getSafeInsetRight());
            bottom = Math.max(bottom, cutout.getSafeInsetBottom());
        }
        return new SafeInsets(left, top, right, bottom, 0);
    }

    /**
     * Report the safe area whenever it changes (rotation, gesture
     * vs button navigation, keyboard, cutout). Insets are not
     * consumed, so children and overlays still receive them. The
     * caller pads its content -- typically top content by
     * {@code top}, the bottom navigation by {@code bottom}, and
     * both by {@code left}/{@code right} in landscape -- while
     * the root background keeps filling the whole screen.
     */
    static void applySafeInsets(View root,
                                final SafeInsetsListener listener) {
        if (root == null || listener == null) return;
        root.setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
                    @Override public WindowInsets onApplyWindowInsets(
                            View v, WindowInsets insets) {
                        listener.onSafeInsets(safeInsets(insets));
                        return insets;
                    }
                });
        root.requestApplyInsets();
    }

    /**
     * Convenience form: pad one view by its normal padding plus
     * the safe area on every side. Use on the content container,
     * not on a view whose background must run edge-to-edge
     * behind the bars. Keyboard height is not added (see
     * SafeInsets.imeBottom); adjustResize keeps handling it.
     */
    static void applySafePadding(final View view, final int baseLeft,
            final int baseTop, final int baseRight,
            final int baseBottom) {
        if (view == null) return;
        applySafeInsets(view, new SafeInsetsListener() {
            @Override public void onSafeInsets(SafeInsets insets) {
                view.setPadding(baseLeft + insets.left,
                        baseTop + insets.top,
                        baseRight + insets.right,
                        baseBottom + insets.bottom);
            }
        });
    }

    /**
     * Proper standard switch: royal-blue track when on, neutral
     * grey track when off, white thumb in both states, rounded
     * focus ring on the track, and a pill-shaped ripple instead
     * of the theme's square selectable background. State-list
     * drawables, so it recolours itself on toggle -- call once
     * when the row is built; no colour-filter updates in the
     * checked-change listener. Small (40x24dp track, 20dp thumb)
     * like Telegram's own settings switches, inside a standard
     * 48dp touch target.
     */
    static void styleSwitch(Switch sw, Palette p) {
        float density = sw.getResources().getDisplayMetrics().density;
        int trackW = Math.round(52 * density);
        int trackH = Math.round(32 * density);
        int thumbD = Math.round(26 * density);
        int ring = Math.max(2, Math.round(2 * density));
        int offFill = p.light ? 0xFFC7C7CC : 0xFF48484A;

        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{-android.R.attr.state_enabled},
                trackShape(alpha(offFill, 110), 0, 0, trackW, trackH));
        track.addState(new int[]{android.R.attr.state_checked,
                        android.R.attr.state_focused},
                trackShape(ACCENT, 0xFFFFFFFF, ring, trackW, trackH));
        track.addState(new int[]{android.R.attr.state_focused},
                trackShape(offFill, ACCENT, ring, trackW, trackH));
        track.addState(new int[]{android.R.attr.state_checked},
                trackShape(ACCENT, 0, 0, trackW, trackH));
        track.addState(new int[]{},
                trackShape(offFill, 0, 0, trackW, trackH));

        StateListDrawable thumb = new StateListDrawable();
        thumb.addState(new int[]{-android.R.attr.state_enabled},
                thumbShape(alpha(0xFFFFFFFF, 170), alpha(offFill, 120),
                        density, thumbD));
        thumb.addState(new int[]{android.R.attr.state_checked},
                thumbShape(0xFFFFFFFF, 0, density, thumbD));
        thumb.addState(new int[]{},
                thumbShape(0xFFFFFFFF, offFill, density, thumbD));

        sw.setShowText(false);
        sw.setTrackDrawable(track);
        sw.setThumbDrawable(thumb);
        sw.setSwitchMinWidth(trackW);
        sw.setSwitchPadding(Math.round(3 * density));
        // Standard touch target around the small track; the
        // background ripple is masked to a pill, and the square
        // default focus highlight is off (the track ring shows
        // focus instead).
        sw.setMinimumWidth(Math.round(56 * density));
        sw.setMinimumHeight(Math.round(48 * density));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0x00000000);
        pill.setCornerRadius(trackH / 2f);
        sw.setBackground(ripple(alpha(ACCENT, 44), pill, trackH / 2f));
        sw.setClipToOutline(false);
        if (Build.VERSION.SDK_INT >= 26) {
            sw.setDefaultFocusHighlightEnabled(false);
        }
    }

    private static GradientDrawable trackShape(int fill, int stroke,
            int strokePx, int w, int h) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(h / 2f);
        if (stroke != 0 && strokePx > 0) d.setStroke(strokePx, stroke);
        d.setSize(w, h);
        return d;
    }

    private static GradientDrawable thumbShape(int fill, int stroke,
            float density, int diameter) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (stroke != 0) {
            d.setStroke(Math.max(1, Math.round(density)), stroke);
        }
        d.setSize(diameter, diameter);
        return d;
    }

    /**
     * Mini theme preview for the small theme selector: the flat
     * page colour of that theme (white/black) with a hairline,
     * or a solid royal-blue ring when selected. The ring colour
     * is always the accent; the legacy ring argument is kept
     * only for API compatibility. Also used as a selected-row
     * surface, where the white/black fill + blue ring reads as
     * "selected" on a grey card in both themes.
     */
    static Drawable themePreview(Palette p, float radiusPx, boolean selected, int ring) {
        float r = safeRadius(radiusPx);
        return shape(p.bgMid, selected ? ACCENT : p.stroke,
                selected ? focusStrokePx(r) : 1, r);
    }

    /**
     * Small theme-selector dot: flat page-colour circle with a
     * hairline and a solid royal-blue centre dot; selected gets
     * a royal-blue outer ring. Sized by the view that hosts it
     * (about 28-32dp reads well next to a theme name).
     */
    static Drawable themeDot(Palette p, boolean selected) {
        GradientDrawable outer = new GradientDrawable();
        outer.setShape(GradientDrawable.OVAL);
        outer.setColor(p.bgMid);
        outer.setStroke(selected ? 3 : 1, selected ? ACCENT : p.stroke);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(ACCENT);
        // Centre dot at roughly one third of the diameter; the
        // proportional insets scale with whatever size hosts it.
        return new ThemeDotDrawable(outer, dot, selected,
                selected ? ACCENT : p.stroke);
    }

    /** LayerDrawable with proportional insets for themeDot. The
     *  ring width scales with the hosted size and is drawn
     *  inside the bounds, so it never clips at the edge. */
    private static final class ThemeDotDrawable extends LayerDrawable {
        private final GradientDrawable outer;
        private final boolean selected;
        private final int ringColor;

        ThemeDotDrawable(GradientDrawable outer, Drawable dot,
                         boolean selected, int ringColor) {
            super(new Drawable[]{outer, dot});
            this.outer = outer;
            this.selected = selected;
            this.ringColor = ringColor;
        }

        @Override public void setBounds(int left, int top, int right, int bottom) {
            super.setBounds(left, top, right, bottom);
            int w = right - left, h = bottom - top;
            int size = Math.min(w, h);
            outer.setStroke(Math.max(1,
                    Math.round(size / (selected ? 12f : 28f))), ringColor);
            int insetX = Math.round(w * 0.34f);
            int insetY = Math.round(h * 0.34f);
            setLayerInset(1, insetX, insetY, insetX, insetY);
        }
    }

    /**
     * Circular logo: the real logo artwork, theme-adapted.
     *
     * The exact V is never redrawn. The original bitmap's own
     * pixels are duotone-recoloured (see LogoTheme): Light is
     * a royal-blue V on white, Dark is a blue-white V on
     * black, with the royal ring in both. Shape, bevels and
     * glow are the real logo's, pixel for pixel.
     *
     * The variant follows the in-app theme choice exactly as
     * MainActivity resolves it (saved Dark/Light/Auto plus the
     * phone's night mode), so existing callers need no change;
     * {@link #setLightTheme(boolean)} pins a variant explicitly
     * and the three-argument constructor does the same.
     */
    static final class LogoView extends View {
        private static Bitmap cachedLogo;
        private Bitmap bmp;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int ringColor;
        private boolean light;
        private boolean explicitTheme;

        LogoView(Context ctx, int ringColor) {
            super(ctx);
            this.ringColor = ringColor;
            initBitmap(ctx);
            applyVariant(resolveLight(ctx));
        }

        LogoView(Context ctx, int ringColor, boolean light) {
            super(ctx);
            this.ringColor = ringColor;
            this.explicitTheme = true;
            initBitmap(ctx);
            applyVariant(light);
        }

        private void initBitmap(Context ctx) {
            if (cachedLogo == null) {
                cachedLogo = BitmapFactory.decodeResource(
                        ctx.getResources(), R.drawable.logo);
            }
            bmp = cachedLogo;
            ring.setStyle(Paint.Style.STROKE);
        }

        /** In-app theme (Dark/Light/Auto) resolved the same way
         *  MainActivity resolves its palette. Falls back to the
         *  phone's night mode if the saved choice is unreadable. */
        private static boolean resolveLight(Context ctx) {
            boolean systemNight = (ctx.getResources()
                    .getConfiguration().uiMode
                    & android.content.res.Configuration
                            .UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration
                            .UI_MODE_NIGHT_YES;
            try {
                return resolveTheme(Store.get(ctx).theme(), systemNight)
                        == THEME_LIGHT;
            } catch (Exception ignored) {
                return !systemNight;
            }
        }

        private void applyVariant(boolean light) {
            this.light = light;
            paint.setColorFilter(new ColorMatrixColorFilter(
                    new ColorMatrix(LogoTheme.matrix(light))));
            disc.setColor(LogoTheme.background(light));
        }

        /** Pin the Light (royal on white) or Dark (blue-white
         *  on black) variant, overriding the saved theme. */
        void setLightTheme(boolean light) {
            explicitTheme = true;
            applyVariant(light);
            invalidate();
        }

        boolean isLightTheme() { return light; }

        void setRingColor(int c) { ringColor = c; invalidate(); }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            // A retained view (dialog, reused header) picks up
            // a theme change made while it was detached.
            if (!explicitTheme) {
                boolean resolved = resolveLight(getContext());
                if (resolved != light) {
                    applyVariant(resolved);
                    invalidate();
                }
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = Math.min(w, h) / 2f;
            float cx = w / 2f, cy = h / 2f;
            // The real logo fitted inside a thin ring that sits
            // fully inside the view bounds, so neither image
            // nor ring is clipped by the edge.
            float ringWidth = Math.max(2f, r * 0.055f);
            float inner = Math.max(0f, r - ringWidth - 1f);
            // Theme disc behind the logo: white in Light, black
            // in Dark -- the same colour the duotone maps the
            // logo's own backdrop to, so disc and artwork meet
            // seamlessly.
            canvas.drawCircle(cx, cy, inner, disc);
            if (bmp != null && inner > 0) {
                Path clip = new Path();
                clip.addCircle(cx, cy, inner, Path.Direction.CW);
                canvas.save();
                canvas.clipPath(clip);
                // 1.62 (was 1.72): the whole exact V -- top bar
                // corners included -- now sits inside the
                // circle instead of being clipped by it.
                float fit = inner * 1.62f;
                float scale = Math.max(fit / bmp.getWidth(),
                        fit / bmp.getHeight());
                float dw = bmp.getWidth() * scale, dh = bmp.getHeight() * scale;
                canvas.drawBitmap(bmp, null,
                        new RectF(cx - dw / 2, cy - dh / 2, cx + dw / 2, cy + dh / 2), paint);
                canvas.restore();
            }
            ring.setColor(ringColor);
            ring.setStrokeWidth(ringWidth);
            canvas.drawCircle(cx, cy, inner + ringWidth / 2f, ring);
        }
    }

    /**
     * Opening emblem animation, drawn from one monotonic
     * progress value (0 to 1, never looping): a fine dot field
     * drifts in, two arcs sweep-draw around the exact V, tick
     * marks arrive in sequence, orbit points travel the arcs,
     * a light band crosses the emblem once, and a green check
     * badge strokes itself in at the end. Nothing blinks,
     * pulses or glows around the logo.
     */
    static final class IntroView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int accent;
        private final int sub;
        private final int success;
        private float progress;

        IntroView(Context ctx, Palette pal) {
            super(ctx);
            accent = pal.accent;
            sub = pal.sub;
            success = pal.success;
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setProgress(float p) {
            progress = Math.max(0f, Math.min(1f, p));
            invalidate();
        }

        private static float seg(float t, float from, float to) {
            if (t <= from) return 0f;
            if (t >= to) return 1f;
            return (t - from) / (to - from);
        }

        private static float easeOut(float t) {
            float u = 1f - t;
            return 1f - u * u * u;
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w / 2f, cy = h / 2f;
            float maxR = Math.min(cx, cy);
            float t = progress;

            // Dot field: rows of fine dots fade in by distance
            // from the centre while drifting a few pixels.
            float dotIn = easeOut(seg(t, 0f, 0.45f));
            if (dotIn > 0f) {
                paint.setStyle(Paint.Style.FILL);
                float gap = maxR * 0.24f;
                float drift = maxR * 0.05f * easeOut(t);
                for (int ix = -4; ix <= 4; ix++) {
                    for (int iy = -4; iy <= 4; iy++) {
                        float x = cx + ix * gap + drift;
                        float y = cy + iy * gap - drift * 0.6f;
                        float d = (float) Math.hypot(x - cx, y - cy)
                                / maxR;
                        if (d < 0.58f || d > 1.02f) continue;
                        int a = (int) (52f * dotIn
                                * Math.max(0f, 1f - (d - 0.58f)));
                        if (a <= 0) continue;
                        paint.setColor(alpha(sub, a));
                        canvas.drawCircle(x, y,
                                Math.max(1.2f, maxR * 0.012f), paint);
                    }
                }
            }

            // Tick marks arrive one after another around the arc.
            float tickT = seg(t, 0.10f, 0.68f);
            paint.setStyle(Paint.Style.STROKE);
            for (int i = 0; i < 36; i++) {
                float local = seg(tickT, i / 36f,
                        Math.min(1f, i / 36f + 0.08f));
                if (local <= 0f) continue;
                double ang = Math.toRadians(-90 + i * 10);
                float r1 = maxR * 0.905f;
                float r2 = maxR * (0.905f + 0.045f * easeOut(local));
                paint.setColor(alpha(accent,
                        (int) (150f * local)));
                paint.setStrokeWidth(Math.max(1.6f, maxR * 0.014f));
                canvas.drawLine(
                        cx + (float) Math.cos(ang) * r1,
                        cy + (float) Math.sin(ang) * r1,
                        cx + (float) Math.cos(ang) * r2,
                        cy + (float) Math.sin(ang) * r2, paint);
            }

            // Two arcs sweep-draw in opposite directions.
            float arc1 = easeOut(seg(t, 0.04f, 0.62f));
            if (arc1 > 0f) {
                float r = maxR * 0.84f;
                paint.setColor(alpha(accent, 235));
                paint.setStrokeWidth(Math.max(3f, maxR * 0.028f));
                canvas.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r),
                        -90f, 318f * arc1, false, paint);
                double end = Math.toRadians(-90 + 318 * arc1);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(accent);
                canvas.drawCircle(cx + (float) Math.cos(end) * r,
                        cy + (float) Math.sin(end) * r,
                        Math.max(3.5f, maxR * 0.032f), paint);
                paint.setStyle(Paint.Style.STROKE);
            }
            float arc2 = easeOut(seg(t, 0.18f, 0.76f));
            if (arc2 > 0f) {
                float r = maxR * 0.72f;
                paint.setColor(alpha(accent, 130));
                paint.setStrokeWidth(Math.max(2f, maxR * 0.018f));
                canvas.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r),
                        90f, -252f * arc2, false, paint);
                double end = Math.toRadians(90 - 252 * arc2);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(alpha(accent, 190));
                canvas.drawCircle(cx + (float) Math.cos(end) * r,
                        cy + (float) Math.sin(end) * r,
                        Math.max(2.6f, maxR * 0.024f), paint);
                paint.setStyle(Paint.Style.STROKE);
            }

            // One light band crosses the emblem, then is gone.
            float band = seg(t, 0.38f, 0.72f);
            if (band > 0f && band < 1f) {
                canvas.save();
                Path clip = new Path();
                clip.addCircle(cx, cy, maxR * 0.66f,
                        Path.Direction.CW);
                canvas.clipPath(clip);
                canvas.rotate(-24f, cx, cy);
                float bx = cx - maxR * 0.85f
                        + maxR * 1.7f * easeOut(band);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(alpha(accent, 26));
                canvas.drawRect(bx - maxR * 0.16f, cy - maxR,
                        bx + maxR * 0.16f, cy + maxR, paint);
                paint.setColor(alpha(accent, 44));
                canvas.drawRect(bx - maxR * 0.045f, cy - maxR,
                        bx + maxR * 0.045f, cy + maxR, paint);
                canvas.restore();
            }

            // Check badge scales in and strokes its tick.
            float badge = easeOut(seg(t, 0.62f, 0.84f));
            if (badge > 0f) {
                float bx = cx + maxR * 0.50f;
                float by = cy + maxR * 0.50f;
                float br = maxR * 0.17f * (0.55f + 0.45f * badge);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(success);
                canvas.drawCircle(bx, by, br, paint);
                float tick = seg(t, 0.74f, 0.94f);
                if (tick > 0f) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setColor(0xFFFFFFFF);
                    paint.setStrokeWidth(Math.max(2.6f, br * 0.20f));
                    float x1 = bx - br * 0.48f, y1 = by + br * 0.02f;
                    float x2 = bx - br * 0.14f, y2 = by + br * 0.38f;
                    float x3 = bx + br * 0.52f, y3 = by - br * 0.38f;
                    if (tick < 0.45f) {
                        float u = tick / 0.45f;
                        canvas.drawLine(x1, y1,
                                x1 + (x2 - x1) * u,
                                y1 + (y2 - y1) * u, paint);
                    } else {
                        canvas.drawLine(x1, y1, x2, y2, paint);
                        float u = (tick - 0.45f) / 0.55f;
                        canvas.drawLine(x2, y2,
                                x2 + (x3 - x2) * u,
                                y2 + (y3 - y2) * u, paint);
                    }
                }
            }
        }
    }

    /** Clean stroke icons drawn natively — no emoji, no image assets. */
    static final class IconView extends View {
        static final int HOME = 0, HISTORY = 1, USER = 2, GEAR = 3, SEARCH = 4,
                PASTE = 5, CHECK = 6, CROSS = 7, ALERT = 8, COPY = 9, SHARE = 10,
                REFRESH = 11, BULK = 12, SHIELD = 13, CHEVRON = 14, BACK = 15, PHONE = 16,
                BELL = 17, STAR = 18, CHART = 19, IMAGE = 20, DOWNLOAD = 21, EYE = 22,
                TROPHY = 23, GLOBE = 24, TABLE = 25, SPARKLE = 26, SAVE = 27, USERS = 28, TRASH = 29,
                SUN = 30, MOON = 31, PLANE = 32, AUTO = 33;
        private final int type;
        private int color;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float reveal = 1f;
        private boolean animatedIcons = true;
        private android.animation.ValueAnimator revealAnimator;

        IconView(Context ctx, int type, int color) {
            super(ctx);
            this.type = type;
            this.color = color;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setColor(int c) { color = c; invalidate(); }

        void setAnimatedIcons(boolean on) {
            animatedIcons = on;
            if (!on) {
                if (revealAnimator != null) revealAnimator.cancel();
                reveal = 1f;
                setAlpha(1f);
                invalidate();
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!animatedIcons) { reveal = 1f; setAlpha(1f); return; }
            if (revealAnimator != null) revealAnimator.cancel();
            reveal = 0f;
            setAlpha(0.35f);
            revealAnimator =
                    android.animation.ValueAnimator.ofFloat(0f, 1f);
            revealAnimator.setDuration(520);
            revealAnimator.setInterpolator(
                    new android.view.animation.DecelerateInterpolator());
            revealAnimator.addUpdateListener(
                    new android.animation.ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(
                        android.animation.ValueAnimator v) {
                    reveal = (Float) v.getAnimatedValue();
                    setAlpha(0.35f + 0.65f * reveal);
                    invalidate();
                }
            });
            revealAnimator.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (revealAnimator != null) revealAnimator.cancel();
            reveal = 1f;
            setAlpha(1f);
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (reveal < 1f) {
                // Soft scale settle only: the whole icon is drawn
                // every frame, never clipped part-way across.
                canvas.save();
                float sc = 0.82f + 0.18f * reveal;
                canvas.scale(sc, sc, w / 2f, h / 2f);
            }
            float s = Math.min(w, h);
            float x = (w - s) / 2f, y = (h - s) / 2f;
            paint.setColor(color);
            paint.setStrokeWidth(Math.max(1.8f, s * 0.085f));
            Path p = new Path();
            switch (type) {
                case HOME:
                    p.moveTo(x + s * .18f, y + s * .48f);
                    p.lineTo(x + s * .5f, y + s * .2f);
                    p.lineTo(x + s * .82f, y + s * .48f);
                    p.moveTo(x + s * .28f, y + s * .42f);
                    p.lineTo(x + s * .28f, y + s * .8f);
                    p.lineTo(x + s * .72f, y + s * .8f);
                    p.lineTo(x + s * .72f, y + s * .42f);
                    canvas.drawPath(p, paint);
                    break;
                case HISTORY:
                    canvas.drawArc(new RectF(x + s * .18f, y + s * .18f, x + s * .82f, y + s * .82f),
                            -60, 300, false, paint);
                    p.moveTo(x + s * .5f, y + s * .34f);
                    p.lineTo(x + s * .5f, y + s * .52f);
                    p.lineTo(x + s * .64f, y + s * .6f);
                    canvas.drawPath(p, paint);
                    break;
                case USER:
                    canvas.drawCircle(x + s * .5f, y + s * .36f, s * .17f, paint);
                    canvas.drawArc(new RectF(x + s * .22f, y + s * .58f, x + s * .78f, y + s * 1.02f),
                            180, 180, false, paint);
                    break;
                case GEAR: {
                    float cx = x + s / 2, cy = y + s / 2;
                    canvas.drawCircle(cx, cy, s * .17f, paint);
                    for (int k = 0; k < 8; k++) {
                        double a = k * Math.PI / 4;
                        canvas.drawLine(cx + (float) Math.cos(a) * s * .27f, cy + (float) Math.sin(a) * s * .27f,
                                cx + (float) Math.cos(a) * s * .38f, cy + (float) Math.sin(a) * s * .38f, paint);
                    }
                    break;
                }
                case SEARCH:
                    canvas.drawCircle(x + s * .42f, y + s * .42f, s * .24f, paint);
                    canvas.drawLine(x + s * .6f, y + s * .6f, x + s * .82f, y + s * .82f, paint);
                    break;
                case PASTE:
                    canvas.drawRoundRect(new RectF(x + s * .28f, y + s * .2f, x + s * .72f, y + s * .84f),
                            s * .08f, s * .08f, paint);
                    canvas.drawRoundRect(new RectF(x + s * .4f, y + s * .12f, x + s * .6f, y + s * .28f),
                            s * .05f, s * .05f, paint);
                    canvas.drawLine(x + s * .4f, y + s * .48f, x + s * .6f, y + s * .48f, paint);
                    canvas.drawLine(x + s * .4f, y + s * .62f, x + s * .6f, y + s * .62f, paint);
                    break;
                case CHECK:
                    p.moveTo(x + s * .24f, y + s * .54f);
                    p.lineTo(x + s * .44f, y + s * .74f);
                    p.lineTo(x + s * .78f, y + s * .3f);
                    canvas.drawPath(p, paint);
                    break;
                case CROSS:
                    canvas.drawLine(x + s * .3f, y + s * .3f, x + s * .7f, y + s * .7f, paint);
                    canvas.drawLine(x + s * .7f, y + s * .3f, x + s * .3f, y + s * .7f, paint);
                    break;
                case ALERT:
                    canvas.drawLine(x + s * .5f, y + s * .26f, x + s * .5f, y + s * .58f, paint);
                    Paint dotP = new Paint(Paint.ANTI_ALIAS_FLAG);
                    dotP.setColor(color);
                    canvas.drawCircle(x + s * .5f, y + s * .74f, s * .05f, dotP);
                    break;
                case COPY:
                    canvas.drawRoundRect(new RectF(x + s * .34f, y + s * .34f, x + s * .8f, y + s * .8f),
                            s * .08f, s * .08f, paint);
                    p.moveTo(x + s * .62f, y + s * .34f);
                    p.lineTo(x + s * .62f, y + s * .26f);
                    p.arcTo(new RectF(x + s * .2f, y + s * .2f, x + s * .62f, y + s * .62f), -90, -90);
                    canvas.drawPath(p, paint);
                    break;
                case SHARE: {
                    Paint node = new Paint(Paint.ANTI_ALIAS_FLAG);
                    node.setStyle(Paint.Style.STROKE);
                    node.setStrokeWidth(paint.getStrokeWidth());
                    node.setColor(color);
                    canvas.drawCircle(x + s * .74f, y + s * .26f, s * .13f, node);
                    canvas.drawCircle(x + s * .26f, y + s * .5f, s * .13f, node);
                    canvas.drawCircle(x + s * .74f, y + s * .74f, s * .13f, node);
                    canvas.drawLine(x + s * .37f, y + s * .44f, x + s * .63f, y + s * .31f, paint);
                    canvas.drawLine(x + s * .37f, y + s * .56f, x + s * .63f, y + s * .69f, paint);
                    break;
                }
                case REFRESH:
                    canvas.drawArc(new RectF(x + s * .2f, y + s * .2f, x + s * .8f, y + s * .8f),
                            -40, 290, false, paint);
                    p.moveTo(x + s * .82f, y + s * .16f);
                    p.lineTo(x + s * .8f, y + s * .36f);
                    p.lineTo(x + s * .62f, y + s * .3f);
                    canvas.drawPath(p, paint);
                    break;
                case BULK:
                    for (int k = 0; k < 3; k++) {
                        float yy = y + s * (.3f + k * .2f);
                        Paint d = new Paint(Paint.ANTI_ALIAS_FLAG);
                        d.setColor(color);
                        canvas.drawCircle(x + s * .26f, yy, s * .045f, d);
                        canvas.drawLine(x + s * .4f, yy, x + s * .78f, yy, paint);
                    }
                    break;
                case SHIELD:
                    p.moveTo(x + s * .5f, y + s * .16f);
                    p.lineTo(x + s * .76f, y + s * .26f);
                    p.lineTo(x + s * .76f, y + s * .5f);
                    p.quadTo(x + s * .76f, y + s * .74f, x + s * .5f, y + s * .86f);
                    p.quadTo(x + s * .24f, y + s * .74f, x + s * .24f, y + s * .5f);
                    p.lineTo(x + s * .24f, y + s * .26f);
                    p.close();
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(x + s * .38f, y + s * .5f);
                    p.lineTo(x + s * .47f, y + s * .6f);
                    p.lineTo(x + s * .64f, y + s * .4f);
                    canvas.drawPath(p, paint);
                    break;
                case CHEVRON: {
                    boolean rtl = getLayoutDirection()
                            == View.LAYOUT_DIRECTION_RTL;
                    float tip = rtl ? x + s * .38f : x + s * .62f;
                    float baseX = rtl ? x + s * .6f : x + s * .4f;
                    p.moveTo(baseX, y + s * .26f);
                    p.lineTo(tip, y + s * .5f);
                    p.lineTo(baseX, y + s * .74f);
                    canvas.drawPath(p, paint);
                    break;
                }
                case BACK: {
                    boolean rtl = getLayoutDirection()
                            == View.LAYOUT_DIRECTION_RTL;
                    float tip = rtl ? x + s * .62f : x + s * .38f;
                    float baseX = rtl ? x + s * .38f : x + s * .62f;
                    p.moveTo(baseX, y + s * .24f);
                    p.lineTo(tip, y + s * .5f);
                    p.lineTo(baseX, y + s * .76f);
                    canvas.drawPath(p, paint);
                    break;
                }
                case PHONE:
                    canvas.drawRoundRect(new RectF(x + s * .32f, y + s * .14f, x + s * .68f, y + s * .86f),
                            s * .08f, s * .08f, paint);
                    canvas.drawLine(x + s * .44f, y + s * .76f, x + s * .56f, y + s * .76f, paint);
                    break;
                case BELL:
                    // Standard bell: knob, dome, flared skirt, clapper.
                    canvas.drawCircle(x + s * .5f, y + s * .17f,
                            s * .045f, paint);
                    p.moveTo(x + s * .5f, y + s * .22f);
                    p.quadTo(x + s * .68f, y + s * .26f,
                            x + s * .68f, y + s * .48f);
                    p.lineTo(x + s * .68f, y + s * .62f);
                    p.lineTo(x + s * .76f, y + s * .72f);
                    p.lineTo(x + s * .24f, y + s * .72f);
                    p.lineTo(x + s * .32f, y + s * .62f);
                    p.lineTo(x + s * .32f, y + s * .48f);
                    p.quadTo(x + s * .32f, y + s * .26f,
                            x + s * .5f, y + s * .22f);
                    canvas.drawPath(p, paint);
                    canvas.drawArc(new RectF(x + s * .43f,
                            y + s * .72f, x + s * .57f,
                            y + s * .86f), 0, 180, false, paint);
                    break;
                case STAR: {
                    float cx = x + s / 2, cy = y + s / 2;
                    for (int k = 0; k < 10; k++) {
                        double a = -Math.PI / 2 + k * Math.PI / 5;
                        float r = (k % 2 == 0) ? s * .36f : s * .16f;
                        float px = cx + (float) Math.cos(a) * r;
                        float py = cy + (float) Math.sin(a) * r;
                        if (k == 0) p.moveTo(px, py); else p.lineTo(px, py);
                    }
                    p.close();
                    canvas.drawPath(p, paint);
                    break;
                }
                case CHART:
                    canvas.drawLine(x + s * .24f, y + s * .78f, x + s * .8f, y + s * .78f, paint);
                    canvas.drawLine(x + s * .36f, y + s * .78f, x + s * .36f, y + s * .52f, paint);
                    canvas.drawLine(x + s * .52f, y + s * .78f, x + s * .52f, y + s * .34f, paint);
                    canvas.drawLine(x + s * .68f, y + s * .78f, x + s * .68f, y + s * .44f, paint);
                    break;
                case IMAGE:
                    canvas.drawRoundRect(new RectF(x + s * .18f, y + s * .24f, x + s * .82f, y + s * .76f),
                            s * .08f, s * .08f, paint);
                    canvas.drawCircle(x + s * .36f, y + s * .42f, s * .07f, paint);
                    p.moveTo(x + s * .22f, y + s * .72f);
                    p.lineTo(x + s * .44f, y + s * .52f);
                    p.lineTo(x + s * .58f, y + s * .64f);
                    p.lineTo(x + s * .68f, y + s * .54f);
                    p.lineTo(x + s * .8f, y + s * .72f);
                    canvas.drawPath(p, paint);
                    break;
                case DOWNLOAD:
                    canvas.drawLine(x + s * .5f, y + s * .2f, x + s * .5f, y + s * .62f, paint);
                    p.moveTo(x + s * .34f, y + s * .48f);
                    p.lineTo(x + s * .5f, y + s * .64f);
                    p.lineTo(x + s * .66f, y + s * .48f);
                    p.moveTo(x + s * .26f, y + s * .78f);
                    p.lineTo(x + s * .74f, y + s * .78f);
                    canvas.drawPath(p, paint);
                    break;
                case EYE:
                    p.moveTo(x + s * .16f, y + s * .5f);
                    p.quadTo(x + s * .5f, y + s * .22f, x + s * .84f, y + s * .5f);
                    p.quadTo(x + s * .5f, y + s * .78f, x + s * .16f, y + s * .5f);
                    canvas.drawPath(p, paint);
                    canvas.drawCircle(x + s * .5f, y + s * .5f, s * .13f, paint);
                    break;
                case TROPHY:
                    p.moveTo(x + s * .3f, y + s * .18f);
                    p.lineTo(x + s * .7f, y + s * .18f);
                    p.lineTo(x + s * .7f, y + s * .38f);
                    p.quadTo(x + s * .7f, y + s * .56f, x + s * .5f, y + s * .56f);
                    p.quadTo(x + s * .3f, y + s * .56f, x + s * .3f, y + s * .38f);
                    p.close();
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(x + s * .3f, y + s * .24f);
                    p.quadTo(x + s * .14f, y + s * .26f, x + s * .2f, y + s * .4f);
                    p.quadTo(x + s * .24f, y + s * .5f, x + s * .34f, y + s * .5f);
                    p.moveTo(x + s * .7f, y + s * .24f);
                    p.quadTo(x + s * .86f, y + s * .26f, x + s * .8f, y + s * .4f);
                    p.quadTo(x + s * .76f, y + s * .5f, x + s * .66f, y + s * .5f);
                    p.moveTo(x + s * .5f, y + s * .56f);
                    p.lineTo(x + s * .5f, y + s * .68f);
                    p.moveTo(x + s * .34f, y + s * .8f);
                    p.lineTo(x + s * .66f, y + s * .8f);
                    p.moveTo(x + s * .4f, y + s * .68f);
                    p.lineTo(x + s * .6f, y + s * .68f);
                    p.lineTo(x + s * .62f, y + s * .8f);
                    p.lineTo(x + s * .38f, y + s * .8f);
                    p.close();
                    canvas.drawPath(p, paint);
                    break;
                case GLOBE:
                    canvas.drawCircle(x + s * .5f, y + s * .5f, s * .34f, paint);
                    canvas.drawLine(x + s * .16f, y + s * .5f, x + s * .84f, y + s * .5f, paint);
                    canvas.drawArc(new RectF(x + s * .34f, y + s * .16f, x + s * .66f, y + s * .84f),
                            90, 180, false, paint);
                    canvas.drawArc(new RectF(x + s * .34f, y + s * .16f, x + s * .66f, y + s * .84f),
                            -90, 180, false, paint);
                    break;
                case TABLE:
                    canvas.drawRoundRect(new RectF(x + s * .18f, y + s * .22f, x + s * .82f, y + s * .78f),
                            s * .06f, s * .06f, paint);
                    canvas.drawLine(x + s * .18f, y + s * .4f, x + s * .82f, y + s * .4f, paint);
                    canvas.drawLine(x + s * .18f, y + s * .59f, x + s * .82f, y + s * .59f, paint);
                    canvas.drawLine(x + s * .46f, y + s * .22f, x + s * .46f, y + s * .78f, paint);
                    break;
                case SPARKLE:
                    p.moveTo(x + s * .5f, y + s * .14f);
                    p.quadTo(x + s * .56f, y + s * .38f, x + s * .82f, y + s * .46f);
                    p.quadTo(x + s * .56f, y + s * .54f, x + s * .5f, y + s * .82f);
                    p.quadTo(x + s * .44f, y + s * .54f, x + s * .18f, y + s * .46f);
                    p.quadTo(x + s * .44f, y + s * .38f, x + s * .5f, y + s * .14f);
                    p.close();
                    canvas.drawPath(p, paint);
                    break;
                case SAVE:
                    p.moveTo(x + s * .24f, y + s * .2f);
                    p.lineTo(x + s * .62f, y + s * .2f);
                    p.lineTo(x + s * .78f, y + s * .36f);
                    p.lineTo(x + s * .78f, y + s * .8f);
                    p.lineTo(x + s * .24f, y + s * .8f);
                    p.close();
                    canvas.drawPath(p, paint);
                    canvas.drawRoundRect(new RectF(x + s * .36f, y + s * .2f, x + s * .62f, y + s * .42f),
                            s * .03f, s * .03f, paint);
                    canvas.drawRoundRect(new RectF(x + s * .34f, y + s * .56f, x + s * .68f, y + s * .8f),
                            s * .03f, s * .03f, paint);
                    break;
                case USERS:
                    canvas.drawCircle(x + s * .38f, y + s * .36f, s * .15f, paint);
                    canvas.drawArc(new RectF(x + s * .14f, y + s * .56f, x + s * .62f, y + s * .98f),
                            180, 180, false, paint);
                    canvas.drawArc(new RectF(x + s * .58f, y + s * .24f, x + s * .84f, y + s * .5f),
                            -70, 200, false, paint);
                    canvas.drawArc(new RectF(x + s * .54f, y + s * .58f, x + s * .9f, y + s * .92f),
                            180, 150, false, paint);
                    break;
                case TRASH:
                    canvas.drawLine(x + s * .2f, y + s * .3f, x + s * .8f, y + s * .3f, paint);
                    p.moveTo(x + s * .4f, y + s * .3f);
                    p.lineTo(x + s * .42f, y + s * .18f);
                    p.lineTo(x + s * .58f, y + s * .18f);
                    p.lineTo(x + s * .6f, y + s * .3f);
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(x + s * .28f, y + s * .3f);
                    p.lineTo(x + s * .32f, y + s * .8f);
                    p.lineTo(x + s * .68f, y + s * .8f);
                    p.lineTo(x + s * .72f, y + s * .3f);
                    canvas.drawPath(p, paint);
                    canvas.drawLine(x + s * .44f, y + s * .44f, x + s * .45f, y + s * .68f, paint);
                    canvas.drawLine(x + s * .56f, y + s * .44f, x + s * .55f, y + s * .68f, paint);
                    break;
                case SUN: {
                    float cx = x + s / 2, cy = y + s / 2;
                    canvas.drawCircle(cx, cy, s * .2f, paint);
                    for (int k = 0; k < 8; k++) {
                        double a = k * Math.PI / 4;
                        canvas.drawLine(
                                cx + (float) Math.cos(a) * s * .3f,
                                cy + (float) Math.sin(a) * s * .3f,
                                cx + (float) Math.cos(a) * s * .42f,
                                cy + (float) Math.sin(a) * s * .42f, paint);
                    }
                    break;
                }
                case MOON:
                    p.moveTo(x + s * .72f, y + s * .18f);
                    p.arcTo(new RectF(x + s * .2f, y + s * .16f,
                            x + s * .84f, y + s * .84f), -55, 250);
                    p.quadTo(x + s * .52f, y + s * .62f,
                            x + s * .72f, y + s * .18f);
                    p.close();
                    canvas.drawPath(p, paint);
                    break;
                case AUTO: {
                    // Half-filled circle: follows phone light/dark.
                    canvas.drawCircle(x + s * .5f, y + s * .5f,
                            s * .34f, paint);
                    Paint half = new Paint(Paint.ANTI_ALIAS_FLAG);
                    half.setColor(color);
                    half.setStyle(Paint.Style.FILL);
                    canvas.drawArc(new RectF(x + s * .16f,
                            y + s * .16f, x + s * .84f,
                            y + s * .84f), -90, 180, true, half);
                    break;
                }
                case PLANE:
                    // Paper plane (Telegram continue / send).
                    p.moveTo(x + s * .14f, y + s * .5f);
                    p.lineTo(x + s * .86f, y + s * .16f);
                    p.lineTo(x + s * .62f, y + s * .86f);
                    p.lineTo(x + s * .46f, y + s * .62f);
                    p.close();
                    p.moveTo(x + s * .46f, y + s * .62f);
                    p.lineTo(x + s * .86f, y + s * .16f);
                    canvas.drawPath(p, paint);
                    break;
                default:
                    canvas.drawCircle(x + s / 2, y + s / 2, s * .3f, paint);
            }
            if (reveal < 1f) canvas.restore();
        }
    }


    /**
     * Legacy shine sweep: intentionally draws nothing in the
     * flat design. Kept so existing callers compile unchanged.
     */
    static final class ShineView extends View {
        ShineView(Context ctx, int color) { super(ctx); }
        void setProgress(float p) {}
        @Override protected void onDraw(Canvas canvas) {}
    }

    /**
     * Legacy ambient glow: intentionally draws nothing in the
     * flat design (solid white/black page instead). Kept, with
     * its full API, so existing callers compile unchanged; it
     * runs no handler and costs nothing.
     */
    static final class GlowView extends View {
        GlowView(Context ctx, Palette pal) { super(ctx); }
        void setPalette(Palette p) {}
        void setAnimated(boolean on) {}
        @Override protected void onDraw(Canvas canvas) {}
    }

    /**
     * Animated no-connection signal: radiating arcs that fade in
     * sequence with a soft slash, drawn like an SVG stroke icon.
     * Animations-off shows the still final frame.
     */
    static final class SignalView extends View {
        private final int color;
        private final int slashColor;
        private boolean animated = true;
        private long startMs;
        private final android.os.Handler handler =
                new android.os.Handler(android.os.Looper.getMainLooper());
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                invalidate();
                if (animated && isAttachedToWindow()) {
                    handler.postDelayed(this, 50);
                }
            }
        };

        SignalView(Context ctx, int color, int slashColor) {
            super(ctx);
            this.color = color;
            this.slashColor = slashColor;
        }

        void setAnimated(boolean on) {
            animated = on;
            handler.removeCallbacks(tick);
            if (on && isAttachedToWindow()) handler.post(tick);
            invalidate();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            startMs = System.currentTimeMillis();
            if (animated) {
                handler.removeCallbacks(tick);
                handler.post(tick);
            }
        }

        @Override protected void onDetachedFromWindow() {
            handler.removeCallbacks(tick);
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w / 2f, cy = h * 0.78f;
            float maxR = Math.min(w, h) * 0.46f;
            float t = animated
                    ? ((System.currentTimeMillis() - startMs) % 2400L)
                            / 2400f
                    : 1f;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            for (int k = 0; k < 3; k++) {
                float r = maxR * (0.38f + 0.31f * k);
                float phase = animated
                        ? Math.max(0f, Math.min(1f,
                                t * 1.6f - k * 0.28f))
                        : 1f;
                int alpha = (int) (70 + 170 * phase);
                p.setColor(alpha(color, alpha));
                p.setStrokeWidth(Math.max(3f, maxR * 0.085f));
                canvas.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r),
                        -145, 110, false, p);
            }
            Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            dot.setColor(color);
            canvas.drawCircle(cx, cy, Math.max(4f, maxR * 0.09f), dot);
            // Soft slash: no connection.
            Paint slash = new Paint(Paint.ANTI_ALIAS_FLAG);
            slash.setColor(alpha(slashColor, 235));
            slash.setStrokeWidth(Math.max(3.5f, maxR * 0.09f));
            slash.setStrokeCap(Paint.Cap.ROUND);
            float d = maxR * 0.92f;
            canvas.drawLine(cx - d * 0.72f, cy - d * 1.02f,
                    cx + d * 0.72f, cy + d * 0.28f, slash);
        }
    }

    /**
     * Flat pull-to-refresh ring: solid surface disc (white in
     * Light, dark grey in Dark, following the system night mode
     * since this view receives no palette), grey track, royal
     * blue sweep arc and chevron. No metal, no glass.
     */
    static final class PullRingView extends View {
        private float progress; // 0..1 pull sweep
        private boolean spinning;
        private float spinAngle;
        private final boolean night;
        private final android.os.Handler handler =
                new android.os.Handler(android.os.Looper.getMainLooper());
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                spinAngle = (spinAngle + 14f) % 360f;
                invalidate();
                if (spinning && isAttachedToWindow()) {
                    handler.postDelayed(this, 32);
                }
            }
        };

        PullRingView(Context ctx) {
            super(ctx);
            night = (ctx.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        }

        void setProgress(float p) {
            progress = Math.max(0f, Math.min(1f, p));
            invalidate();
        }

        void setSpinning(boolean on) {
            spinning = on;
            handler.removeCallbacks(tick);
            if (on && isAttachedToWindow()) handler.post(tick);
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            handler.removeCallbacks(tick);
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f - 5f;
            // Flat disc + hairline.
            Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
            disc.setColor(night ? 0xFF1C1C1E : 0xFFFFFFFF);
            canvas.drawCircle(cx, cy, r + 4f, disc);
            Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(1f);
            edge.setColor(night ? 0xFF38383A : 0xFFD9D9DE);
            canvas.drawCircle(cx, cy, r + 4f, edge);
            Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeWidth(4f);
            track.setColor(night ? 0xFF38383A : 0xFFE5E5EA);
            canvas.drawCircle(cx, cy, r, track);
            Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(4f);
            ring.setStrokeCap(Paint.Cap.ROUND);
            ring.setColor(ACCENT);
            RectF arc = new RectF(cx - r, cy - r, cx + r, cy + r);
            if (spinning) {
                canvas.save();
                canvas.rotate(spinAngle, cx, cy);
                canvas.drawArc(arc, -90, 270, false, ring);
                canvas.restore();
            } else if (progress > 0f) {
                canvas.drawArc(arc, -90, 360f * progress, false, ring);
            }
            // Chevron, brightens as the pull reaches trigger.
            Paint chev = new Paint(Paint.ANTI_ALIAS_FLAG);
            chev.setStyle(Paint.Style.STROKE);
            chev.setStrokeWidth(3.4f);
            chev.setStrokeCap(Paint.Cap.ROUND);
            chev.setStrokeJoin(Paint.Join.ROUND);
            chev.setColor(alpha(ACCENT,
                    spinning ? 255 : (int) (110 + 145 * progress)));
            Path path = new Path();
            float s = r * 0.42f;
            path.moveTo(cx - s, cy - s * 0.35f);
            path.lineTo(cx, cy + s * 0.55f);
            path.lineTo(cx + s, cy - s * 0.35f);
            canvas.drawPath(path, chev);
        }
    }

    /** Donut chart of exact on-device counts. */
    static final class DonutView extends View {
        private final int[] values;
        private final int[] colors;
        private final int centerColor;
        private final int trackColor;
        private final String centerTop;
        private final String centerBottom;
        private float anim = 1f;

        DonutView(Context ctx, int[] values, int[] colors,
                  int centerColor, int trackColor, String centerTop, String centerBottom) {
            super(ctx);
            this.values = values;
            this.colors = colors;
            this.centerColor = centerColor;
            this.trackColor = trackColor;
            this.centerTop = centerTop;
            this.centerBottom = centerBottom;
        }

        void animateIn() {
            anim = 0f;
            android.animation.ValueAnimator a =
                    android.animation.ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(900);
            a.setInterpolator(new android.view.animation.DecelerateInterpolator());
            a.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(android.animation.ValueAnimator v) {
                    anim = (Float) v.getAnimatedValue();
                    invalidate();
                }
            });
            a.start();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float size = Math.min(w, h);
            if (size <= 0) return;
            float stroke = size * 0.16f;
            RectF arc = new RectF((w - size) / 2 + stroke / 2, (h - size) / 2 + stroke / 2,
                    (w + size) / 2 - stroke / 2, (h + size) / 2 - stroke / 2);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(stroke);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(trackColor);
            canvas.drawArc(arc, 0, 360, false, p);
            int total = 0;
            if (values != null) {
                for (int v : values) total += Math.max(0, v);
            }
            if (total > 0 && colors != null && colors.length > 0) {
                float start = -90f;
                for (int i = 0; i < values.length; i++) {
                    if (values[i] <= 0) continue;
                    float fullSweep = 360f * values[i] / total;
                    float sweep = fullSweep * anim;
                    // Gap between segments is proportional, so a
                    // small exact share still shows instead of
                    // being eaten by a fixed gap.
                    float gap = Math.min(1.5f, sweep * 0.18f);
                    p.setColor(colors[i % colors.length]);
                    canvas.drawArc(arc, start + gap,
                            Math.max(0f, sweep - gap * 2f), false, p);
                    start += fullSweep;
                }
            }
            // Centre text is fitted inside the ring's inner
            // circle: long exact counts shrink instead of
            // overlapping the ring or clipping at the edge.
            float innerWidth = Math.max(1f, size - stroke * 2f - size * 0.08f);
            Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
            text.setTextAlign(Paint.Align.CENTER);
            text.setColor(centerColor);
            text.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.BOLD));
            drawFittedText(canvas, text, centerTop == null ? "" : centerTop,
                    size * 0.22f, innerWidth, w / 2, h / 2 + size * 0.04f);
            text.setTypeface(android.graphics.Typeface.create(
                    "sans-serif", android.graphics.Typeface.NORMAL));
            drawFittedText(canvas, text,
                    centerBottom == null ? "" : centerBottom,
                    size * 0.095f, innerWidth, w / 2, h / 2 + size * 0.17f);
        }

        private static void drawFittedText(Canvas canvas, Paint paint,
                String value, float textSize, float maxWidth,
                float cx, float baseline) {
            if (value.isEmpty()) return;
            paint.setTextSize(textSize);
            float measured = paint.measureText(value);
            if (measured > maxWidth && measured > 0) {
                paint.setTextSize(Math.max(1f,
                        textSize * maxWidth / measured));
            }
            canvas.drawText(value, cx, baseline, paint);
        }

    }
}
