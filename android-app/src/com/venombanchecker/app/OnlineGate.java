package com.venombanchecker.app;

/**
 * Pure online-only gate + pull-to-refresh decisions (JVM-tested).
 * Page/tab numbers mirror MainActivity: pages TABS=0 RESULT=1
 * COUNTRY=2 BULK=3 WATCH=4 OVERVIEW=5 LANGUAGE=6; tabs HOME=0 HISTORY=1
 * PROFILE=2 SETTINGS=3. Core work (checking, live stats, updates) needs a validated internet connection;
 * History, Settings, language, themes, Profile, Watchlist and an
 * already-shown result stay viewable behind the gate note.
 */
final class OnlineGate {
    private OnlineGate() {}

    static final int PAGE_TABS = 0, PAGE_RESULT = 1, PAGE_COUNTRY = 2,
            PAGE_BULK = 3, PAGE_WATCH = 4, PAGE_OVERVIEW = 5,
            PAGE_LANGUAGE = 6;
    static final int TAB_HOME = 0, TAB_HISTORY = 1, TAB_PROFILE = 2,
            TAB_SETTINGS = 3;

    /** Validated internet only: a no-internet Wi-Fi is offline. */
    static boolean validated(boolean hasInternet, boolean isValidated) {
        return hasInternet && isValidated;
    }

    /** Pages that stay viewable with no connection (gate note). */
    static boolean viewableOffline(int page, int tab) {
        if (page == PAGE_RESULT || page == PAGE_COUNTRY
                || page == PAGE_WATCH || page == PAGE_LANGUAGE) {
            return true;
        }
        return page == PAGE_TABS && tab != TAB_HOME;
    }

    /**
     * Full no-connection overlay: only on core pages, and never
     * yanked over an in-progress check/bulk (that finishes or
     * fails gracefully first, then the overlay appears).
     */
    static boolean showOverlay(boolean online, int page, int tab,
                               boolean checking, boolean bulkRunning) {
        if (online || checking || bulkRunning) return false;
        return !viewableOffline(page, tab);
    }

    /** Slim gate note on viewable pages (and during a check). */
    static boolean showNote(boolean online, int page, int tab,
                            boolean checking, boolean bulkRunning) {
        if (online) return false;
        return !showOverlay(online, page, tab, checking, bulkRunning);
    }

    // ---- pull-to-refresh ----

    /** Pull distance (dp) that triggers a refresh on release. */
    static final float PULL_TRIGGER_DP = 72f;
    /** Furthest the content travels while pulling (dp). */
    static final float PULL_MAX_DP = 118f;
    /** Resting offset (dp) while the spinner runs. */
    static final float PULL_REST_DP = 64f;

    /** Damped pull offset for a raw downward drag (same units). */
    static float dampedPull(float dragDp) {
        if (dragDp <= 0f) return 0f;
        float damped = dragDp * 0.52f;
        return Math.min(PULL_MAX_DP, damped);
    }

    static boolean pullTriggers(float pullDp) {
        return pullDp >= PULL_TRIGGER_DP;
    }

    /** Spinner ring sweep 0..1 while pulling / refreshing. */
    static float pullProgress(float pullDp) {
        return Math.max(0f, Math.min(1f, pullDp / PULL_TRIGGER_DP));
    }

    // ---- legacy queued checks (pre-online-only builds) ----

    /** Old queued checks run once when back online, never lost. */
    static boolean runLegacyQueue(boolean online, int queued) {
        return online && queued > 0;
    }

    /** Offline with old queued checks: surface the count honestly. */
    static boolean surfaceLegacyQueue(boolean online, int queued) {
        return !online && queued > 0;
    }

    // ---- history search normalization ----

    /**
     * Search digits for a history query: "+44 20..." and
     * "0044 20..." both search as "4420...", matching the stored
     * international digits. Plain digit fragments pass through.
     */
    static String normalizeSearchDigits(String query) {
        if (query == null) return "";
        String trimmed = query.trim();
        String digits = trimmed.replaceAll("[^0-9]", "");
        if (trimmed.startsWith("+")) return digits;
        if (digits.startsWith("00") && digits.length() > 2) {
            return digits.substring(2);
        }
        return digits;
    }

    static boolean searchMatches(String phone, String query) {
        String q = normalizeSearchDigits(query);
        if (q.isEmpty()) return true;
        String digits = phone == null ? ""
                : phone.replaceAll("[^0-9]", "");
        return digits.contains(q);
    }
}
