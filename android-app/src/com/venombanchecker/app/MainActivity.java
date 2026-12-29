package com.venombanchecker.app;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑 — standalone native Android app.
 * Launcher label is plain "Venom Ban Checker" (strings.xml) so stores
 * do not flag the fancy font; inside the app the fancy brand is used.
 * Profile, settings and all results live on the device, with
 * optional Telegram login/sync from Profile. The only WebView is
 * the Telegram Login dialog (blank page at the trusted check
 * origin; the check website itself never loads in the app).
 */
public class MainActivity extends Activity {
    static final String BRAND = "𝐕𝐄𝐍𝐎𝐌 𝐁𝐀𝐍 𝐂𝐇𝐄𝐂𝐊𝐄𝐑";
    static final String PLAIN_NAME = "Venom Ban Checker";
    private static final int TAB_HOME = 0, TAB_HISTORY = 1, TAB_PROFILE = 2, TAB_SETTINGS = 3;
    private static final int PAGE_TABS = 0, PAGE_RESULT = 1, PAGE_COUNTRY = 2, PAGE_BULK = 3, PAGE_WATCH = 4, PAGE_OVERVIEW = 5, PAGE_LANGUAGE = 6, PAGE_PRIVACY = 7;
    static final String WEBSITE_URL = "https://check.venomtechwrld.name.ng";
    static final String MINI_APP_URL = "https://t.me/venom_mod_bot/check";

    private Store store;
    private Ui.Palette pal;
    private final Handler ui = new Handler(Looper.getMainLooper());
    // Separate executors: bulk never blocks a single/manual check,
    // and background work never blocks either.
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final ExecutorService bulkNet =
            Executors.newSingleThreadExecutor();
    private final ExecutorService bgNet =
            Executors.newCachedThreadPool();
    private long lastTapAt;
    private String lastTapKey = "";
    private int historyShownLimit = 100;
    private String savedBulk = "";
    private String savedCountryQuery = "";
    private boolean countryForDefaultSaved;
    private boolean liveStatsError;
    private boolean bulkStopRequested;
    private LinearLayout bulkStopBtn;
    private android.content.BroadcastReceiver powerSaveReceiver;

    private FrameLayout root;
    private boolean resumedOnce;
    private FrameLayout content;
    private LinearLayout navBar;
    private LinearLayout shell;
    private View splash;
    private int tab = TAB_HOME;
    private int languageReturnTab = TAB_SETTINGS;
    private int page = PAGE_TABS;
    private int insetTop, insetBottom;
    private int insetLeft, insetRight, imeBottom;
    // Scroll position to restore after a data-only rebuild
    // (sync landing, live stats, resume) so the page the user
    // is reading never jumps back to the top under them.
    private int pendingScrollY = -1;
    private int pendingListIndex = -1;
    private int pendingListTop;

    private EditText phoneInput;
    private TextView phoneError, countryBtnLabel, checkBtnLabel;
    private ProgressBar checkSpinner;
    private Ui.IconView checkIcon;
    private String selectedIso;
    private String savedPhone = "";
    private boolean checking;

    private Store.Entry resultEntry;
    private boolean countryForDefault;
    private EditText bulkInput;
    private LinearLayout bulkResults;
    private TextView bulkProgress;
    private ProgressBar bulkBar;
    private boolean bulkRunning;

    private String historyQuery = "";
    private int historyFilter;

    // In-app updater state
    private View updateOverlay;
    private Updater.Manifest updateManifest;
    private boolean updateForced;
    private boolean updateDownloading;
    private boolean statsFetching;
    private long lastStatsFetchAt;
    private boolean updateChecking;
    private File pendingInstallFile;
    private boolean awaitingInstallPermission;
    private boolean updateAutoDownloading;
    private int updateAutoPercent;
    private TextView updateRowSubtitle;
    private View whatsNewOverlay;
    // v5.2.0 update immediacy state
    private boolean introDone;
    private boolean whatsNewDeferred;
    private int sessionDismissedUpdateVersion;
    private long lastUpdateCheckAt;
    private Updater.Manifest pendingPopupManifest;
    private boolean pendingPopupForced;
    private boolean pendingPopupManual;
    private boolean pendingPopupReady;
    // Online-only gate state
    private boolean onlineNow = true;
    private View gateOverlay;
    private LinearLayout gateNote;
    private ConnectivityManager.NetworkCallback networkCallback;
    private long liveStatsFetchedAt;
    private boolean legacyQueueRunning;
    private final java.util.List<Store.Entry> bulkEntries =
            new ArrayList<>();
    private LinearLayout bulkWatchAllWrap;
    private final Runnable hourlyUpdateTick = new Runnable() {
        @Override public void run() {
            if (onlineNow && Updater.hourlyRecheckDue(
                    System.currentTimeMillis(), lastUpdateCheckAt)
                    && !updateChecking && updateOverlay == null) {
                fetchUpdateManifest(false);
            }
            ui.postDelayed(this, Updater.HOURLY_RECHECK_MS);
        }
    };
    private TelegramLoginDialog telegramLoginDialog;
    // Sync status for Profile: a failure stays visible with a
    // Try again button until a newer successful sync lands, and
    // a Syncing label older than the watchdog is shown as
    // retryable instead of spinning forever.
    private boolean syncFailedUi;
    private long syncFailedAtSynced;
    private long syncUiStartedAt;
    private boolean syncWatchdogPosted;
    private final Runnable syncWatchdog = new Runnable() {
        @Override public void run() {
            syncWatchdogPosted = false;
            if (TelegramSync.isSyncing() && page == PAGE_TABS
                    && tab == TAB_PROFILE && splash == null
                    && updateOverlay == null && !checking
                    && !bulkRunning) {
                captureScrollState();
                showTab(TAB_PROFILE, false);
            }
        }
    };
    private final TelegramSync.Listener telegramListener =
            new TelegramSync.Listener() {
                @Override public void onTelegramSyncChanged(
                        String errorKind) {
                    onTelegramSyncChangedUi(errorKind);
                }
            };
    private String lang = "en";
    static volatile String currentLang = "en";
    private java.util.Map<String, Object> liveStats;
    private int statsRange = 7;

    String t(String key) { currentLang = lang; return I18n.t(lang, key); }

    /**
     * The user's own picked country always wins (Mini App rule):
     * manual pick or full-number paste sets it, launch never
     * overrides it with locale/list order. Fresh install only
     * starts on Nigeria until the user picks or pastes.
     */
    private String effectiveCountryIso() {
        return Countries.initialIso(store.lastCountryIsoOrNull(),
                store.defaultCountryIsoOrNull());
    }

    private void showSelectedCountry() {
        if (countryBtnLabel != null) {
            String[] c = Countries.byIso(selectedIso);
            countryBtnLabel.setText(c[3] + " +" + c[2]);
        }
    }

    /**
     * Current checker country only: the country read from a
     * full international number being typed, pasted, restored
     * or checked. Checking a foreign number must never rewrite
     * the Default country or the launch country.
     */
    private void applyCurrentCountry(String iso) {
        if (iso == null || !Countries.isKnown(iso)) return;
        selectedIso = iso;
        store.setCurrentCountryIso(iso);
        showSelectedCountry();
    }

    /**
     * A country the user picked himself in the Home picker: an
     * explicit choice, so it sticks as his country (Store
     * records it as picked/default) until he changes it.
     */
    private void applyPickedCountry(String iso) {
        if (iso == null || !Countries.isKnown(iso)) return;
        selectedIso = iso;
        store.setPickedCountryIso(iso);
        showSelectedCountry();
    }

    /**
     * The explicit Default country (Settings picker only): it
     * becomes the default and the current selection, so Home
     * follows the setting the user just changed.
     */
    private void applyDefaultCountry(String iso) {
        if (iso == null || !Countries.isKnown(iso)) return;
        store.setDefaultCountryIso(iso);
        selectedIso = iso;
        store.setCurrentCountryIso(iso);
        showSelectedCountry();
    }

    /** The stored Default country, validated; never the
     *  country of the number that happens to be checked. */
    private String defaultCountryIso() {
        String iso = store.defaultCountryIsoOrNull();
        if (iso != null && Countries.isKnown(iso)) {
            return iso.toUpperCase(Locale.US);
        }
        return effectiveCountryIso();
    }

    /**
     * Mini App behavior: pasting/typing a complete international
     * number first reads its country code and switches the picker
     * to that country. National numbers never switch anything.
     */
    private void maybeSwitchCountryFromInput(String text) {
        if (text == null) return;
        String trimmed = text.trim();
        if (!trimmed.startsWith("+")) return;
        String digits = trimmed.replaceAll("[^0-9]", "");
        String[] match = Countries.detectInput(digits);
        if (match != null && !match[0].equalsIgnoreCase(selectedIso)) {
            applyCurrentCountry(match[0]);
        }
    }
    private String resolveLanguage() {
        String saved = store.language();
        if (saved != null && !saved.isEmpty()) return saved;
        String sys = Locale.getDefault().getLanguage();
        for (String c : I18n.CODES) if (c.equals(sys)) return sys;
        return "en";
    }
    /** Auto theme follows the phone's light/dark setting. */
    private int resolvedThemeIndex() {
        int night = getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return Ui.resolveTheme(store.theme(),
                night == android.content.res.Configuration
                        .UI_MODE_NIGHT_YES);
    }

    @Override public void onConfigurationChanged(
            android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (store != null && store.theme() == Ui.THEME_AUTO) {
            CheckWidget.refreshAll(this);
            rebuildAll();
        }
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Report.installCrashCounter(this);
        store = Store.get(this);
        store.noteAppOpened();
        cleanupLegacyProfilePhoto();
        lang = resolveLanguage();
        pal = Ui.theme(resolvedThemeIndex());
        selectedIso = effectiveCountryIso();
        buildRoot();
        Notify.ensureChannel(this);
        if (saved != null) {
            tab = saved.getInt("tab", TAB_HOME);
            page = saved.getInt("page", PAGE_TABS);
            savedPhone = saved.getString("savedPhone", "");
            savedBulk = saved.getString("savedBulk", "");
            historyQuery = saved.getString("historyQuery", "");
            historyFilter = saved.getInt("historyFilter", 0);
            savedCountryQuery = saved.getString("countryQuery", "");
            countryForDefault = saved.getBoolean("countryForDefault", false);
            statsRange = saved.getInt("statsRange", 7);
            historyShownLimit = Math.max(100,
                    saved.getInt("historyShownLimit", 100));
            String resultJson = saved.getString("resultEntry", "");
            if (resultJson != null && !resultJson.isEmpty()) {
                try {
                    resultEntry = Store.Entry.fromJson(
                            Json.obj(Json.parse(resultJson)));
                } catch (Exception ignored) { resultEntry = null; }
            }
            selectedIso = saved.getString("selectedIso", selectedIso);
            String pendingPath = saved.getString("pendingInstall", "");
            if (pendingPath != null && !pendingPath.isEmpty()) {
                pendingInstallFile = new File(pendingPath);
            }
            awaitingInstallPermission =
                    saved.getBoolean("awaitingInstall", false);
            // Session dismissal is never persisted/restored.
        }
        store.clearStatsCache();
        TelegramSync.setListener(telegramListener);
        onlineNow = Report.online(this);
        showTab(tab, false);
        if (page == PAGE_RESULT && resultEntry != null) {
            showResult(resultEntry, false);
        } else if (page == PAGE_BULK) showBulk(false);
        else if (page == PAGE_WATCH) showWatchPage(false);
        else if (page == PAGE_OVERVIEW) showOverviewPage(false);
        else if (page == PAGE_COUNTRY) showCountryPicker(countryForDefault);
        else if (page == PAGE_LANGUAGE) showLanguagePicker();
        handleOpenIntent(getIntent());
        showSplash();
        registerNetworkCallback();
        updateGate();
        Notify.scheduleNext(this);
        runDueWatchesOnOpen();
        processLegacyQueue();
        if (onlineNow) {
            reportInstallOnce();
            fetchLiveStats();
        }
        registerPowerSaveReceiver();
        TelegramSync.resume(this);
        // Legacy persisted dismissal must never hide an update.
        store.setUpdateDismissedVersion(0);
        store.setUpdateLastReminded(0L);
        // Clean update files for versions already installed.
        cleanupStaleUpdateFilesAsync(0);
        // Update check starts NOW, in parallel with the intro, on
        // every launch — no throttle. If an update exists, its
        // popup appears the moment the intro ends; What's New
        // never blocks it. Hourly recheck while the app stays open.
        if (onlineNow) fetchUpdateManifest(false);
        ui.removeCallbacks(hourlyUpdateTick);
        ui.postDelayed(hourlyUpdateTick, Updater.HOURLY_RECHECK_MS);
    }

    /** Intro finished (or was skipped): update popup first. */
    private void onIntroDone() {
        if (introDone) return;
        introDone = true;
        if (pendingPopupManifest != null) {
            Updater.Manifest m = pendingPopupManifest;
            boolean forced = pendingPopupForced;
            boolean manual = pendingPopupManual;
            boolean ready = pendingPopupReady;
            pendingPopupManifest = null;
            presentUpdate(m, forced, manual, ready);
        } else {
            showWhatsNewIfNeeded();
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        out.putInt("page", page);
        out.putString("savedPhone",
                phoneInput != null ? phoneInput.getText().toString()
                        : savedPhone);
        out.putString("savedBulk",
                bulkInput != null ? bulkInput.getText().toString()
                        : savedBulk);
        out.putString("historyQuery", historyQuery);
        out.putInt("historyFilter", historyFilter);
        out.putString("countryQuery", savedCountryQuery);
        out.putBoolean("countryForDefault", countryForDefault);
        out.putInt("statsRange", statsRange);
        out.putInt("historyShownLimit", historyShownLimit);
        out.putString("resultEntry", resultEntry == null ? ""
                : Json.write(resultEntry.toJson()));
        out.putString("selectedIso", selectedIso);
        out.putString("pendingInstall", pendingInstallFile == null
                ? "" : pendingInstallFile.getAbsolutePath());
        out.putBoolean("awaitingInstall", awaitingInstallPermission);
    }

    @Override protected void onDestroy() {
        unregisterNetworkCallback();
        if (powerSaveReceiver != null) {
            try { unregisterReceiver(powerSaveReceiver); }
            catch (Exception ignored) {}
            powerSaveReceiver = null;
        }
        TelegramSync.clearListener(telegramListener);
        if (telegramLoginDialog != null) {
            telegramLoginDialog.dismiss();
            telegramLoginDialog = null;
        }
        net.shutdownNow();
        bulkNet.shutdownNow();
        bgNet.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenIntent(intent);
    }

    @Override protected void onResume() {
        super.onResume();
        if (awaitingInstallPermission) {
            awaitingInstallPermission = false;
            if (canInstallPackages()) {
                launchInstaller();
            } else if (updateOverlay != null) {
                showInstallPermissionHelp();
            }
        }
        onlineNow = Report.online(this);
        updateGate();
        processLegacyQueue();
        runDueWatchesOnOpen();
        maybeShowSaveError();
        if (telegramLoginDialog == null
                || !telegramLoginDialog.isShowing()) {
            // While the login dialog is up (returning from
            // confirming in Telegram), resuming would resurrect a
            // stale pending-login poll whose cached error could
            // clear the new login. Resume after it closes.
            TelegramSync.resume(this);
        }
        if (telegramLoginDialog != null
                && telegramLoginDialog.isShowing()) {
            // Back from confirming in the Telegram app: let the
            // login WebView finish and deliver its callback;
            // rebuilding the page underneath would disturb it.
            telegramLoginDialog.onHostResume();
            return;
        }
        if (!resumedOnce) { resumedOnce = true; return; }
        // Refresh counts/watch state that may have changed in
        // background, without losing the reading position.
        captureScrollState();
        if (page == PAGE_TABS && !checking && !bulkRunning) showTab(tab, false);
        else if (page == PAGE_WATCH) showWatchPage(false);
        else if (page == PAGE_OVERVIEW) showOverviewPage(false);
        else { pendingScrollY = -1; pendingListIndex = -1; }
    }

    @Override protected void onPause() {
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int requestCode,
            String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 9001) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            toast(granted ? t("notifications_on_listening")
                    : t("watch_saved_notifications"));
            if (granted) runDueWatchesOnOpen();
            if (page == PAGE_WATCH) showWatchPage(false);
            else if (page == PAGE_TABS && tab == TAB_SETTINGS) showTab(tab, false);
        }
    }

    private void handleOpenIntent(Intent intent) {
        if (intent == null) return;
        // Android App Link (see AppLinks): open Home/checker and
        // prefill ?number=/?phone= when it is safely one number.
        // Prefill only — a link never starts a check by itself.
        if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            Uri data = intent.getData();
            if (data != null && AppLinks.isAppLink(
                    data.getScheme(), data.getHost())) {
                String number = "";
                try {
                    number = AppLinks.cleanNumberQuery(
                            data.getQueryParameter("number"));
                    if (number.isEmpty()) {
                        number = AppLinks.cleanNumberQuery(
                                data.getQueryParameter("phone"));
                    }
                } catch (Exception ignored) {
                    // Malformed query: open Home with no prefill.
                    number = "";
                }
                if (!number.isEmpty()) savedPhone = number;
                showTab(TAB_HOME, false);
                updateGate();
            }
            // Consume the link either way so a recreate (rotation,
            // theme change) does not replay it over the page the
            // user has since opened. A VIEW intent for any other
            // host is ignored: this activity only claims the
            // AppLinks hosts in the manifest.
            intent.setData(null);
            intent.setAction(Intent.ACTION_MAIN);
            return;
        }
        if (intent.getBooleanExtra("widgetCheck", false)) {
            showTab(TAB_HOME, false);
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    if (phoneInput != null && Report.online(
                            MainActivity.this)) {
                        phoneInput.requestFocus();
                        android.view.inputmethod.InputMethodManager imm =
                                (android.view.inputmethod
                                        .InputMethodManager)
                                        getSystemService(
                                                INPUT_METHOD_SERVICE);
                        if (imm != null) {
                            imm.showSoftInput(phoneInput,
                                    android.view.inputmethod
                                            .InputMethodManager
                                            .SHOW_IMPLICIT);
                        }
                    }
                    updateGate();
                }
            }, 350L);
            return;
        }
        if (intent.getBooleanExtra(Notify.EXTRA_WATCH, false)) {
            showWatchPage(false);
            return;
        }
        String phone = intent.getStringExtra(Notify.EXTRA_PHONE);
        if (phone != null) {
            String digits = phone.replaceAll("[^0-9]", "");
            for (Store.Entry e : TelegramSync.mergedHistory(this, store)) {
                if (digits.equals(e.phone.replaceAll("[^0-9]", ""))) {
                    tab = TAB_HISTORY;
                    showResult(e, false);
                    return;
                }
            }
            showWatchPage(false);
        }
    }

    private void runDueWatchesOnOpen() {
        boolean anyWork = false;
        long nowMs = System.currentTimeMillis();
        for (Store.WatchEntry w : store.allWatches()) {
            if (w.pendingAlert
                    || (!w.terminal && w.nextCheck > 0
                            && w.nextCheck <= nowMs)) {
                anyWork = true;
                break;
            }
        }
        if (!anyWork) return;
        new Thread(new Runnable() {
            @Override public void run() {
                final int checked = Notify.runDue(getApplicationContext());
                if (checked > 0) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            captureScrollState();
                            if (page == PAGE_TABS && !checking && !bulkRunning) {
                                showTab(tab, false);
                            } else if (page == PAGE_WATCH) {
                                showWatchPage(false);
                            } else {
                                pendingScrollY = -1;
                                pendingListIndex = -1;
                            }
                        }
                    });
                }
            }
        }, "watch-open").start();
    }

    boolean notificationsReady() {
        if (!store.notifications()) return false;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 26) {
            android.app.NotificationChannel ch =
                    nm.getNotificationChannel(Notify.CHANNEL_ID);
            if (ch == null || ch.getImportance()
                    == NotificationManager.IMPORTANCE_NONE) return false;
        }
        return true;
    }

    /** Surface a protected/corrupt save failure once, standard wording. */
    void maybeShowSaveError() {
        if (store != null && store.consumeSaveError()) {
            toast(t("save_failed"));
        }
    }

    /** Effective motion: preference + battery saver + reduced motion. */
    boolean animationsOn() {
        if (store == null || !store.animations()) return false;
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    getSystemService(Context.POWER_SERVICE);
            if (pm != null && Build.VERSION.SDK_INT >= 21
                    && pm.isPowerSaveMode()) return false;
            float scale = android.provider.Settings.Global.getFloat(
                    getContentResolver(),
                    android.provider.Settings.Global
                            .ANIMATOR_DURATION_SCALE, 1f);
            if (scale == 0f) return false;
        } catch (Exception ignored) {}
        return true;
    }

    private void registerPowerSaveReceiver() {
        if (Build.VERSION.SDK_INT < 21 || powerSaveReceiver != null) return;
        powerSaveReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                // Battery saver on/off: rebuild so animated
                // views pick up the new motion setting.
                if (!checking && !bulkRunning) rebuildAll();
            }
        };
        try {
            registerReceiver(powerSaveReceiver,
                    new android.content.IntentFilter(
                            android.os.PowerManager
                                    .ACTION_POWER_SAVE_MODE_CHANGED));
        } catch (Exception ignored) { powerSaveReceiver = null; }
    }

    void announce(String message) {
        if (root != null && message != null && !message.isEmpty()) {
            root.announceForAccessibility(message);
        }
    }

    void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9001);
        }
    }

    private void buildRoot() {
        // Full screen: the page background runs behind the status
        // bar, gesture/navigation bar and the notch; only the
        // content and the bottom navigation are inset below.
        Ui.enableEdgeToEdge(this, pal);
        root = new FrameLayout(this);
        root.setLayoutDirection(I18n.isRtl(lang)
                ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        root.setBackground(Ui.background(pal));
        Ui.applySafeInsets(root, new Ui.SafeInsetsListener() {
            @Override public void onSafeInsets(Ui.SafeInsets insets) {
                insetLeft = insets.left;
                insetTop = insets.top;
                insetRight = insets.right;
                insetBottom = insets.bottom;
                imeBottom = insets.imeBottom;
                applyInsets();
            }
        });
        shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        content = new FrameLayout(this);
        shell.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        gateNote = new LinearLayout(this);
        gateNote.setOrientation(LinearLayout.HORIZONTAL);
        gateNote.setGravity(Gravity.CENTER_VERTICAL);
        gateNote.setVisibility(View.GONE);
        shell.addView(gateNote, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        shell.addView(navBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        applyInsets();
        updateSystemBars();
    }

    /**
     * Safe-area padding, classified by edge: content clears the
     * status bar/notch on top and a side notch in landscape;
     * the bottom navigation clears the gesture/navigation bar
     * and sits above the keyboard instead of under it, so its
     * labels are never covered. Physical left/right (not
     * start/end): a notch is on a physical edge in RTL too.
     * The root background itself is never padded, so the page
     * colour fills the whole screen behind the bars.
     */
    private void applyInsets() {
        if (content == null) return;
        content.setPadding(insetLeft, insetTop, insetRight, 0);
        if (navBar != null) {
            navBar.setPadding(dp(14) + insetLeft, dp(4),
                    dp(14) + insetRight, dp(10) + insetBottom);
        }
        if (shell != null) {
            // Keyboard: lift the whole shell (content + nav) by
            // the part of the keyboard taller than the nav bar
            // inset already applied, never double-counting it.
            shell.setPadding(0, 0, 0,
                    Math.max(0, imeBottom - insetBottom));
        }
        // Overlays already on screen follow the same safe area
        // (insets can arrive after the splash is built).
        if (splash != null) {
            splash.setPadding(insetLeft, insetTop, insetRight,
                    insetBottom);
        }
        for (View overlay : new View[]{gateOverlay, updateOverlay,
                whatsNewOverlay}) {
            if (overlay != null) {
                overlay.setPadding(dp(22) + insetLeft,
                        dp(22) + insetTop, dp(22) + insetRight,
                        dp(22) + insetBottom);
            }
        }
        if (gateNote != null && gateNote.getLayoutParams()
                instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams)
                            gateNote.getLayoutParams();
            lp.setMargins(dp(14) + insetLeft, dp(6),
                    dp(14) + insetRight, dp(2));
            gateNote.setLayoutParams(lp);
        }
    }

    private void updateSystemBars() {
        // Re-apply on theme change so bar icons follow the page.
        Ui.enableEdgeToEdge(this, pal);
    }

    /** Remember the reading position before a data-only rebuild. */
    private void captureScrollState() {
        pendingScrollY = -1;
        pendingListIndex = -1;
        if (content == null) return;
        View scrollable = findScrollable(content);
        if (scrollable instanceof ScrollView) {
            pendingScrollY = scrollable.getScrollY();
        } else if (scrollable instanceof ListView) {
            ListView list = (ListView) scrollable;
            pendingListIndex = list.getFirstVisiblePosition();
            View first = list.getChildAt(0);
            pendingListTop = first == null ? 0 : first.getTop();
        }
    }

    private View findScrollable(View view) {
        if (view instanceof ScrollView || view instanceof ListView) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findScrollable(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private void restoreScrollState(final View pageView) {
        if (pendingScrollY < 0 && pendingListIndex < 0) return;
        final int y = pendingScrollY;
        final int index = pendingListIndex;
        final int top = pendingListTop;
        pendingScrollY = -1;
        pendingListIndex = -1;
        pageView.post(new Runnable() {
            @Override public void run() {
                View scrollable = findScrollable(pageView);
                if (scrollable instanceof ScrollView && y > 0) {
                    ((ScrollView) scrollable).scrollTo(0, y);
                } else if (scrollable instanceof ListView
                        && index > 0) {
                    ((ListView) scrollable)
                            .setSelectionFromTop(index, top);
                }
            }
        });
    }

    private void applyLayoutDirection() {
        if (root != null) {
            root.setLayoutDirection(I18n.isRtl(lang)
                    ? View.LAYOUT_DIRECTION_RTL
                    : View.LAYOUT_DIRECTION_LTR);
        }
    }

    private void rebuildAll() {
        captureScrollState();
        applyLayoutDirection();
        pal = Ui.theme(resolvedThemeIndex());
        root.setBackground(Ui.background(pal));
        updateSystemBars();
        if (gateOverlay != null) { root.removeView(gateOverlay); gateOverlay = null; }
        if (page == PAGE_RESULT && resultEntry != null) showResult(resultEntry, false);
        else if (page == PAGE_COUNTRY) showCountryPicker(countryForDefault);
        else if (page == PAGE_BULK) showBulk(false);
        else if (page == PAGE_WATCH) showWatchPage(false);
        else if (page == PAGE_OVERVIEW) showOverviewPage(false);
        else if (page == PAGE_LANGUAGE) showLanguagePicker();
        else if (page == PAGE_PRIVACY) showPrivacyPage(false);
        else showTab(tab, false);
        updateGate();
    }

    private void buildNav() {
        navBar.removeAllViews();
        navBar.setBackgroundColor(Color.TRANSPARENT);
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setBackground(Ui.navBar(pal, dp(28)));
        pill.setPaddingRelative(dp(6), dp(6), dp(6), dp(6));
        pill.setGravity(Gravity.CENTER_VERTICAL);
        navBar.addView(pill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        String[] labels = {t("home"), t("history"), t("profile"), t("settings")};
        int[] icons = {Ui.IconView.HOME, Ui.IconView.HISTORY, Ui.IconView.USER, Ui.IconView.GEAR};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            boolean selected = page == PAGE_TABS && tab == i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPaddingRelative(dp(2), dp(6), dp(2), dp(5));
            item.setBackground(Ui.navItem(pal, selected, dp(20)));
            FrameLayout iconWrap = new FrameLayout(this);
            Ui.IconView navIcon = new Ui.IconView(this, icons[i],
                    selected ? pal.onAccent : pal.sub);
            navIcon.setAnimatedIcons(animationsOn());
            iconWrap.addView(navIcon,
                    new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
            if (selected && animationsOn()) {
                iconWrap.setScaleX(0.85f); iconWrap.setScaleY(0.85f);
                iconWrap.animate().scaleX(1f).scaleY(1f).setDuration(300)
                        .setInterpolator(
                                new android.view.animation.OvershootInterpolator(2f))
                        .start();
            }
            if (i == TAB_SETTINGS && store.pendingUpdateVersion() > currentVersionCode()) {
                View dot = new View(this);
                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                dotBg.setColor(semRed());
                dotBg.setStroke(dp(1), pal.card);
                dot.setBackground(dotBg);
                FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(
                        dp(9), dp(9), Gravity.TOP | Gravity.END);
                iconWrap.addView(dot, dotLp);
            }
            item.addView(iconWrap, new LinearLayout.LayoutParams(dp(28), dp(24)));
            // Standard bottom-navigation label: always visible,
            // always one line -- long translations shrink to fit
            // their quarter instead of wrapping to a second line
            // and making the bar jump in height.
            TextView label = fitOneLine(text(labels[i], 11.5f,
                    selected ? pal.onAccent : pal.sub, selected),
                    9, 12);
            label.setGravity(Gravity.CENTER);
            label.setIncludeFontPadding(false);
            item.addView(label, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            item.setClickable(true);
            item.setFocusable(true);
            item.setSelected(selected);
            item.setContentDescription(labels[i]
                    + (selected ? " · " + t("selected_label") : ""));
            item.setMinimumHeight(dp(56));
            pressable(item);
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    haptic(v);
                    if (page != PAGE_TABS || tab != idx) showTab(idx, true);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            pill.addView(item, lp);
        }
    }

    /** Rounded surfaces only: never Android's square default
     *  focus highlight (keyboard/TV focus). API 26+; older
     *  versions have no default focus highlight to disable. */
    private void noSquareFocus(View view) {
        if (view == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            view.setDefaultFocusHighlightEnabled(false);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                noSquareFocus(group.getChildAt(i));
            }
        }
    }

    private void setContentPage(View view, boolean animate) {
        content.removeAllViews();
        content.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildNav();
        updateGate();
        // Rounded surfaces only, on the page, the bottom
        // navigation and any overlay already on the root.
        noSquareFocus(root);
        restoreScrollState(view);
        if (animate && animationsOn()) {
            view.setAlpha(0f);
            view.setTranslationY(dp(18));
            view.animate().alpha(1f).translationY(0f).setDuration(320)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
            staggerIn(view, 0);
        }
    }

    /** Cards rise in one after another on first view. */
    private void staggerIn(View view, int depth) {
        if (depth > 2 || !(view instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) view;
        for (int i = 0; i < g.getChildCount(); i++) {
            View child = g.getChildAt(i);
            if (depth == 1) {
                child.setAlpha(0f);
                child.setTranslationY(dp(22));
                child.animate().alpha(1f).translationY(0f)
                        .setStartDelay(Math.min(i * 55L, 440L))
                        .setDuration(340)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
            } else {
                staggerIn(child, depth + 1);
            }
        }
    }

    private void showTab(int idx, boolean animate) {
        tab = idx;
        page = PAGE_TABS;
        View v;
        switch (idx) {
            case TAB_HISTORY: v = buildHistoryPage(); break;
            case TAB_PROFILE: v = buildProfilePage(); break;
            case TAB_SETTINGS: v = buildSettingsPage(); break;
            default: v = buildHomePage(); break;
        }
        setContentPage(v, animate);
        announce(idx == TAB_HISTORY ? t("search_history")
                : idx == TAB_PROFILE ? t("profile")
                : idx == TAB_SETTINGS ? t("settings") : t("home"));
    }

    @Override public void onBackPressed() {
        if (gateOverlay != null) {
            // Back from the gate goes to viewable History.
            showTab(TAB_HISTORY, true);
            return;
        }
        if (whatsNewOverlay != null) { dismissWhatsNew(); return; }
        if (updateOverlay != null) {
            // Forced updates block the app; optional ones dismiss.
            if (!updateForced) dismissUpdatePopup(true);
            return;
        }
        // No skipping the opening animation: Back is ignored
        // while it plays; it ends on its own timer.
        if (splash != null) { return; }
        if (page == PAGE_RESULT || page == PAGE_BULK || page == PAGE_WATCH
                || page == PAGE_OVERVIEW) {
            showTab(tab, true); return;
        }
        if (page == PAGE_COUNTRY) {
            showTab(countryForDefault ? TAB_SETTINGS : TAB_HOME, true);
            return;
        }
        if (page == PAGE_LANGUAGE) {
            showTab(languageReturnTab, true);
            return;
        }
        if (page == PAGE_PRIVACY) {
            showTab(TAB_SETTINGS, true);
            return;
        }
        if (tab != TAB_HOME) { showTab(TAB_HOME, true); return; }
        super.onBackPressed();
    }

    private void showSplash() {
        FrameLayout s = new FrameLayout(this);
        s.setBackground(Ui.background(pal));
        s.setClickable(true);
        s.setFocusable(true);
        s.setPadding(insetLeft, insetTop, insetRight, insetBottom);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        FrameLayout emblem = new FrameLayout(this);
        final Ui.IntroView introArt = new Ui.IntroView(this, pal);
        emblem.addView(introArt, new FrameLayout.LayoutParams(
                dp(232), dp(232), Gravity.CENTER));
        final Ui.LogoView logo = new Ui.LogoView(this, pal.accent);
        emblem.addView(logo, new FrameLayout.LayoutParams(
                dp(112), dp(112), Gravity.CENTER));
        col.addView(emblem, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView brand = fitOneLine(text(BRAND, 28f,
                pal.text, true), 18, 28);
        brand.setGravity(Gravity.CENTER);
        brand.setLetterSpacing(0.04f);
        brand.setPaddingRelative(dp(16), dp(20), dp(16), 0);
        col.addView(brand);
        LinearLayout tagRow = new LinearLayout(this);
        tagRow.setOrientation(LinearLayout.HORIZONTAL);
        tagRow.setGravity(Gravity.CENTER);
        TextView tag = text(t("wa_status"), 14.5f, pal.sub, false);
        tag.setLetterSpacing(0.14f);
        tag.setPaddingRelative(dp(8), 0, dp(8), 0);
        tagRow.addView(tag);
        tagRow.setPaddingRelative(0, dp(10), 0, 0);
        col.addView(tagRow);
        // Royal-blue loading bar
        LinearLayout barWrap = new LinearLayout(this);
        barWrap.setOrientation(LinearLayout.HORIZONTAL);
        barWrap.setBackground(Ui.rounded(Ui.alpha(pal.stroke, 120), 0, dp(4)));
        final View barFill = new View(this);
        barFill.setBackground(Ui.primaryButton(pal, dp(4)));
        barWrap.addView(barFill, new LinearLayout.LayoutParams(0, dp(5), 0.001f));
        final View barRest = new View(this);
        barWrap.addView(barRest, new LinearLayout.LayoutParams(0, dp(5), 1f));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(170), dp(5));
        barLp.topMargin = dp(30);
        barLp.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(barWrap, barLp);
        s.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        s.setContentDescription(BRAND);
        // No tap-to-skip: the splash stays clickable only so
        // touches cannot fall through to the app underneath;
        // it dismisses itself when the animation finishes.
        splash = s;
        if (shell != null) shell.setVisibility(View.INVISIBLE);
        root.addView(s, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        noSquareFocus(s);
        // The opening animation is drawn frame by frame here,
        // not with ViewPropertyAnimator: battery saver and a
        // zero system animator scale used to make it vanish in
        // about 420ms, so it looked missing. The splash itself
        // stays fully opaque; only its contents animate. An
        // explicit Animations-off choice gets a calm static
        // opening screen, still shown long enough to be seen.
        final boolean animateIntro = store == null || store.animations();
        final long introMs = animateIntro ? 2150L : 950L;
        if (animateIntro) {
            logo.setScaleX(0.68f); logo.setScaleY(0.68f);
            logo.setAlpha(0f);
            logo.setRotation(-6f);
            logo.setTranslationY(dp(30));
            brand.setAlpha(0f); brand.setTranslationY(dp(24));
            brand.setLetterSpacing(0.16f);
            tagRow.setAlpha(0f); tagRow.setTranslationY(dp(14));
            introArt.setProgress(0f);
        } else {
            introArt.setProgress(1f);
        }
        final long start = System.currentTimeMillis();
        final Runnable tick = new Runnable() {
            private float seg(float t, float from, float to) {
                if (t <= from) return 0f;
                if (t >= to) return 1f;
                return (t - from) / (to - from);
            }
            private float easeOut(float t) {
                float u = 1f - t;
                return 1f - u * u * u;
            }
            private float easeOutBack(float t) {
                float u = t - 1f;
                return 1f + 2.2f * u * u * u
                        + 1.2f * u * u;
            }
            @Override public void run() {
                if (splash != s) return;
                float t = Math.min(1f,
                        (System.currentTimeMillis() - start)
                                / (float) introMs);
                // One monotonic timeline, no looping or blinking:
                // arcs draw, the exact V rises and settles with a
                // small overshoot, brand spacing resolves, the
                // tagline arrives, then a short finished hold.
                introArt.setProgress(animateIntro ? t : 1f);
                float barT = animateIntro
                        ? easeOut(seg(t, 0.12f, 0.96f)) : 1f;
                barFill.setLayoutParams(new LinearLayout.LayoutParams(
                        0, dp(5), Math.max(0.001f, barT)));
                barRest.setLayoutParams(new LinearLayout.LayoutParams(
                        0, dp(5), Math.max(0.001f, 1f - barT)));
                if (animateIntro) {
                    float logoT = seg(t, 0.08f, 0.54f);
                    float settled = easeOutBack(logoT);
                    float scale = 0.68f + 0.32f * settled;
                    logo.setScaleX(scale); logo.setScaleY(scale);
                    logo.setAlpha(easeOut(seg(t, 0.08f, 0.32f)));
                    logo.setRotation(-6f * (1f - easeOut(logoT)));
                    logo.setTranslationY(
                            dp(30) * (1f - easeOut(logoT)));
                    float brandT = easeOut(seg(t, 0.42f, 0.74f));
                    brand.setAlpha(brandT);
                    brand.setTranslationY(dp(24) * (1f - brandT));
                    brand.setLetterSpacing(
                            0.16f - 0.12f * brandT);
                    float tagT = easeOut(seg(t, 0.58f, 0.86f));
                    tagRow.setAlpha(tagT);
                    tagRow.setTranslationY(dp(14) * (1f - tagT));
                }
                if (t < 1f) ui.postDelayed(this, 16);
            }
        };
        ui.post(tick);
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (splash == s) dismissSplash();
            }
        }, introMs);
    }

    private void dismissSplash() {
        if (splash == null) { onIntroDone(); updateGate(); return; }
        final View s = splash;
        splash = null;
        if (shell != null) shell.setVisibility(View.VISIBLE);
        onIntroDone();
        updateGate();
        // Remove the opaque intro at once: it must never fade
        // transparently over the main app underneath.
        s.animate().cancel();
        root.removeView(s);
    }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    /** Standard text size everywhere (no font-size setting). */
    private float sp(float base) {
        return base;
    }

    TextView text(String value, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(sizeSp));
        t.setTextColor(color);
        t.setTypeface(bold ? Typeface.create("sans-serif-medium", Typeface.BOLD)
                : Typeface.create("sans-serif", Typeface.NORMAL));
        t.setIncludeFontPadding(true);
        return t;
    }

    private LinearLayout column(int pad) {
        // Small-phone audit: tighter gutters under 360dp wide.
        int widthDp = getResources().getConfiguration().screenWidthDp;
        if (pad == 18 && widthDp > 0 && widthDp < 360) pad = 14;
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        // Extra bottom room so the last card always clears the
        // bottom navigation pill (content sits above it).
        l.setPaddingRelative(dp(pad), dp(pad), dp(pad), dp(pad + 16));
        return l;
    }

    private ScrollView scroll(View child) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(child, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }


    // ---------- Online-only gate + pull-to-refresh ----------

    /** Wrap a ScrollView page with pull-to-refresh. */
    private View scrollRefresh(View child, final String action) {
        ScrollView sv = scroll(child);
        PullRefreshLayout layout = new PullRefreshLayout(
                this, sv, sv, t("pull_refresh"),
                new PullRefreshLayout.OnRefresh() {
                    @Override public void onRefresh(
                            PullRefreshLayout layout) {
                        doPullRefresh(action, layout);
                    }
                });
        layout.setHapticsEnabled(store.haptics());
        return layout;
    }

    /** Wrap a page whose scrollable is a ListView (History). */
    private View pullWrap(View pageView, View scrollable,
                          final String action) {
        PullRefreshLayout layout = new PullRefreshLayout(
                this, pageView, scrollable, t("pull_refresh"),
                new PullRefreshLayout.OnRefresh() {
                    @Override public void onRefresh(
                            PullRefreshLayout layout) {
                        doPullRefresh(action, layout);
                    }
                });
        layout.setHapticsEnabled(store.haptics());
        return layout;
    }

    /**
     * Pull-to-refresh actions: force live stats (throttle
     * bypassed), update check on Home,
     * counts/watch state refreshed by rebuilding the page. The
     * spinner ends when the work signals done (watchdog in the
     * layout guarantees it never sticks).
     */
    private void doPullRefresh(final String action,
                               final PullRefreshLayout layout) {
        onlineNow = Report.online(this);
        if (!onlineNow) {
            layout.finishRefresh();
            updateGate();
            toast(t("no_connection"));
            return;
        }
        final boolean[] finished = {false};
        final Runnable finish = new Runnable() {
            @Override public void run() {
                if (finished[0]) return;
                finished[0] = true;
                layout.finishRefresh();
            }
        };
        // Minimum spin so the ring reads as a refresh.
        ui.postDelayed(finish, 850L);
        processLegacyQueue();
        runDueWatchesOnOpen();
        TelegramSync.requestSync(this, true, false);
        if ("home".equals(action) || "overview".equals(action)) {
            fetchLiveStats(true, finish);
        }
        if ("home".equals(action)) fetchUpdateManifest(false);
        // Rebuild for fresh counts once stats have had a
        // moment; the fetch callbacks rebuild again on arrival.
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (checking || bulkRunning) return;
                if ("history".equals(action)
                        && page == PAGE_TABS && tab == TAB_HISTORY) {
                    showTab(TAB_HISTORY, false);
                } else if ("profile".equals(action)
                        && page == PAGE_TABS && tab == TAB_PROFILE) {
                    showTab(TAB_PROFILE, false);
                } else if ("watch".equals(action)
                        && page == PAGE_WATCH) {
                    showWatchPage(false);
                } else if ("overview".equals(action)
                        && page == PAGE_OVERVIEW) {
                    showOverviewPage(false);
                } else if ("home".equals(action)
                        && page == PAGE_TABS && tab == TAB_HOME) {
                    showTab(TAB_HOME, false);
                }
            }
        }, 900L);
    }

    /** Instant gate on connectivity change (validated internet). */
    private void registerNetworkCallback() {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            onConnectivityMaybeChanged();
                        }
                    });
                }
                @Override public void onLost(Network network) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            onConnectivityMaybeChanged();
                        }
                    });
                }
                @Override public void onCapabilitiesChanged(
                        Network network, NetworkCapabilities caps) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            onConnectivityMaybeChanged();
                        }
                    });
                }
            };
            NetworkRequest request = new NetworkRequest.Builder()
                    .addCapability(
                            NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            cm.registerNetworkCallback(request, networkCallback);
        } catch (Exception ignored) {
            networkCallback = null;
        }
    }

    private void unregisterNetworkCallback() {
        if (networkCallback == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(networkCallback);
        } catch (Exception ignored) {}
        networkCallback = null;
    }

    private void onConnectivityMaybeChanged() {
        boolean now = Report.online(this);
        if (now == onlineNow) { updateGate(); return; }
        onlineNow = now;
        if (now) {
            // Auto-recovery: dismiss gate, refresh everything.
            boolean hadGate = gateOverlay != null;
            dismissGateOverlay();
            updateGate();
            toast(t("back_online"));
            processLegacyQueue();
            runDueWatchesOnOpen();
            fetchLiveStats(true, null);
            fetchUpdateManifest(false);
            if (hadGate && !checking && !bulkRunning) {
                rebuildAll();
            }
        } else {
            updateGate();
        }
    }

    /** Show/hide the gate overlay + note for the current page. */
    private void updateGate() {
        if (root == null || store == null) return;
        boolean overlay = OnlineGate.showOverlay(onlineNow, page, tab,
                checking, bulkRunning);
        if (overlay && splash == null && gateOverlay == null) {
            showGateOverlay();
        } else if (!overlay && gateOverlay != null) {
            dismissGateOverlay();
        }
        boolean note = OnlineGate.showNote(onlineNow, page, tab,
                checking, bulkRunning);
        if (gateNote != null) {
            if (note) buildGateNote();
            gateNote.setVisibility(note ? View.VISIBLE : View.GONE);
        }
    }

    private void buildGateNote() {
        gateNote.removeAllViews();
        gateNote.setBackground(Ui.heroCard(pal, dp(16)));
        gateNote.setPaddingRelative(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(14) + insetLeft, dp(6),
                dp(14) + insetRight, dp(2));
        gateNote.setLayoutParams(lp);
        Ui.SignalView signal = new Ui.SignalView(this, pal.accent,
                semRed());
        signal.setAnimated(animationsOn());
        gateNote.addView(signal, new LinearLayout.LayoutParams(
                dp(30), dp(30)));
        TextView msg = text(gateNoteText(), 12.5f, pal.text, false);
        msg.setPaddingRelative(dp(10), 0, 0, 0);
        gateNote.addView(msg, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        gateNote.setContentDescription(gateNoteText());
        gateNote.setAccessibilityLiveRegion(
                View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private String gateNoteText() {
        String base = t("gate_note");
        int queued = store.checkQueue().size();
        if (OnlineGate.surfaceLegacyQueue(onlineNow, queued)) {
            base += " " + t("earlier_checks_pending")
                    .replace("{n}", String.valueOf(queued));
        }
        return base;
    }

    private void dismissGateOverlay() {
        if (gateOverlay == null) return;
        final View overlay = gateOverlay;
        gateOverlay = null;
        if (animationsOn()) {
            overlay.animate().alpha(0f).setDuration(240)
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            root.removeView(overlay);
                        }
                    }).start();
        } else {
            root.removeView(overlay);
        }
    }

    /** Beautiful no-connection screen: fitted logo, animated
     *  signal, Retry, and viewable History / Settings escapes. */
    private void showGateOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackground(Ui.background(pal));
        overlay.setLayoutDirection(I18n.isRtl(lang)
                ? View.LAYOUT_DIRECTION_RTL
                : View.LAYOUT_DIRECTION_LTR);
        overlay.setPadding(dp(22) + insetLeft, dp(22) + insetTop,
                dp(22) + insetRight, dp(22) + insetBottom);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        center.addView(col, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(center, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout emblem = new FrameLayout(this);
        Ui.IntroView rings = new Ui.IntroView(this, pal);
        rings.setProgress(0.62f);
        emblem.addView(rings, new FrameLayout.LayoutParams(
                dp(190), dp(190), Gravity.CENTER));
        Ui.LogoView logo = brandLogoView();
        logo.setContentDescription(PLAIN_NAME);
        emblem.addView(logo, new FrameLayout.LayoutParams(
                dp(96), dp(96), Gravity.CENTER));
        Ui.SignalView signal = new Ui.SignalView(this,
                pal.accent, semRed());
        signal.setAnimated(animationsOn());
        FrameLayout.LayoutParams signalLp = new FrameLayout.LayoutParams(
                dp(64), dp(64), Gravity.BOTTOM | Gravity.END);
        signalLp.bottomMargin = dp(6);
        signalLp.setMarginEnd(dp(14));
        emblem.addView(signal, signalLp);
        col.addView(emblem, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView brand = text(BRAND, 20f,
                pal.text, true);
        brand.setGravity(Gravity.CENTER);
        brand.setPaddingRelative(0, dp(14), 0, 0);
        col.addView(brand);
        TextView title = text(t("no_connection"), 27f, pal.text, true);
        title.setGravity(Gravity.CENTER);
        title.setPaddingRelative(0, dp(18), 0, 0);
        title.setAccessibilityLiveRegion(
                View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
        col.addView(title);
        TextView desc = text(t("no_connection_desc"), 15f, pal.sub,
                false);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(0f, 1.25f);
        desc.setPaddingRelative(dp(6), dp(12), dp(6), 0);
        col.addView(desc);
        int queued = store.checkQueue().size();
        if (OnlineGate.surfaceLegacyQueue(onlineNow, queued)) {
            TextView pending = text(t("earlier_checks_pending")
                    .replace("{n}", String.valueOf(queued)),
                    13.5f, pal.accent, true);
            pending.setGravity(Gravity.CENTER);
            pending.setPaddingRelative(dp(6), dp(12), dp(6), 0);
            col.addView(pending);
        }
        LinearLayout retry = actionButton(t("retry"),
                Ui.IconView.REFRESH, true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        onlineNow = Report.online(MainActivity.this);
                        if (onlineNow) {
                            onConnectivityMaybeChanged();
                        } else {
                            toast(t("no_connection"));
                            updateGate();
                        }
                    }
                });
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        retryLp.topMargin = dp(26);
        col.addView(retry, retryLp);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout historyBtn = actionButton(t("view_history"),
                Ui.IconView.HISTORY, false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        showTab(TAB_HISTORY, true);
                    }
                });
        row.addView(historyBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout settingsBtn = actionButton(t("settings"),
                Ui.IconView.GEAR, false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        showTab(TAB_SETTINGS, true);
                    }
                });
        LinearLayout.LayoutParams settingsLp =
                new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        settingsLp.setMarginStart(dp(12));
        row.addView(settingsBtn, settingsLp);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(12);
        col.addView(row, rowLp);
        overlay.setContentDescription(t("no_connection") + ". "
                + t("no_connection_desc"));
        gateOverlay = overlay;
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        noSquareFocus(overlay);
        if (animationsOn()) {
            overlay.setAlpha(0f);
            overlay.animate().alpha(1f).setDuration(280).start();
            col.setTranslationY(dp(18));
            col.animate().translationY(0f).setDuration(380)
                    .setInterpolator(
                            new android.view.animation
                                    .DecelerateInterpolator())
                    .start();
        }
    }

    /** True when core work may run; otherwise gate + explain. */
    private boolean requireOnline() {
        onlineNow = Report.online(this);
        if (onlineNow) return true;
        updateGate();
        if (gateOverlay == null) toast(t("no_connection"));
        return false;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.card(pal, dp(22)));
        c.setPaddingRelative(dp(18), dp(18), dp(18), dp(18));
        return c;
    }

    private void addCard(LinearLayout parent, View cardView, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMargin);
        parent.addView(cardView, lp);
    }

    private TextView sectionTitle(String value) {
        TextView t = text(value, 12.5f, pal.accent, true);
        t.setLetterSpacing(0.11f);
        return t;
    }

    private void haptic(View v) {
        if (store.haptics()) v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** Alert dialog on the rounded dialog surface, with the
     *  square default focus highlight off inside it too. */
    private void showRoundedDialog(
            android.app.AlertDialog.Builder builder) {
        android.app.AlertDialog dialog = builder.create();
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.dialogSurface(pal, dp(24)));
            noSquareFocus(dialog.getWindow().getDecorView());
        }
    }

    private void hideKeyboard() {
        View f = getCurrentFocus();
        if (f != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(f.getWindowToken(), 0);
        }
    }

    static String fmtDateTime(long ms) {
        return BanData.fmtDateTime(ms, currentLang);
    }

    static String fmtDate(long ms) {
        if (ms <= 0) return "";
        SimpleDateFormat f = new SimpleDateFormat("d MMM yyyy",
                BanData.localeFor(currentLang));
        return f.format(new Date(ms));
    }

    /** Locale grouping, Western digits always. */
    String fmtNumLocale(long v) {
        return java.text.NumberFormat.getIntegerInstance(
                BanData.localeFor(lang)).format(v);
    }

    // ---------- shared widgets ----------

    // Semantic colours, one meaning each, in both themes:
    // royal blue = primary/information, red = banned/danger,
    // green = not banned/success, amber = Official WhatsApp
    // Required / needs attention, gold = favourite/first place,
    // violet = premium/watching. Categorical series (languages,
    // countries, sources) use Ui.chartColor so neighbours are
    // told apart by hue, never by shades of blue alone.
    private int semRed() { return pal.danger; }
    private int semGreen() { return pal.success; }
    private int semAmber() { return pal.warning; }
    private int semGold() { return pal.favorite; }
    private int semViolet() { return pal.premium; }

    /**
     * One line that shrinks to fit its slot instead of wrapping,
     * clipping or pushing its neighbours (nav labels, buttons,
     * stat values, chips). Auto-size on API 26+; older versions
     * keep the ellipsis from oneLine.
     */
    private TextView fitOneLine(TextView t, int minSp, int maxSp) {
        oneLine(t);
        t.setMinWidth(0);
        if (Build.VERSION.SDK_INT >= 26) {
            t.setAutoSizeTextTypeUniformWithConfiguration(
                    minSp, maxSp, 1,
                    TypedValue.COMPLEX_UNIT_SP);
        }
        return t;
    }

    /**
     * Brand line that always fits in full: auto-size in dp, so
     * a large system font scale can never push it into an
     * ellipsis. Used for the header brand + subtitle only.
     */
    private TextView fitBrandLine(TextView t, int minDp, int maxDp) {
        oneLine(t);
        t.setMinWidth(0);
        if (Build.VERSION.SDK_INT >= 26) {
            t.setAutoSizeTextTypeUniformWithConfiguration(
                    minDp, maxDp, 1,
                    TypedValue.COMPLEX_UNIT_DIP);
        }
        return t;
    }

    /** Up to two wrapped lines, then ellipsis: titles/subtitles
     *  that must never be cut to one clipped line. */
    private TextView wrapTwo(TextView t) {
        t.setSingleLine(false);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setMinWidth(0);
        return t;
    }

    /** Coloured icon well for a settings/list row. */
    private FrameLayout iconBadge(int icon, int color, int sizeDp) {
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(Ui.iconBadge(pal, dp(11), color));
        Ui.IconView iv = new Ui.IconView(this, icon, color);
        iv.setAnimatedIcons(animationsOn());
        badge.addView(iv, new FrameLayout.LayoutParams(
                dp(sizeDp - 14), dp(sizeDp - 14), Gravity.CENTER));
        return badge;
    }

    /**
     * Central expand-on-touch: every button/card/pill/nav item
     * springs down on press and expands back with a soft overshoot
     * on release. Never consumes the touch, so clicks and ripples
     * keep working; animations-off means no motion at all.
     */
    private void pressable(final View v) {
        if (v == null) return;
        noSquareFocus(v);
        if (!animationsOn()) return;
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view,
                    android.view.MotionEvent ev) {
                int action = ev.getActionMasked();
                if (action == android.view.MotionEvent.ACTION_DOWN) {
                    view.animate().scaleX(0.965f).scaleY(0.965f)
                            .alpha(0.92f).setDuration(90)
                            .setInterpolator(new android.view.animation
                                    .DecelerateInterpolator())
                            .start();
                } else if (action
                        == android.view.MotionEvent.ACTION_UP
                        || action
                        == android.view.MotionEvent.ACTION_CANCEL) {
                    view.animate().scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(260)
                            .setInterpolator(new android.view.animation
                                    .OvershootInterpolator(2.2f))
                            .start();
                }
                return false;
            }
        });
    }

    /** Smooth height expand/collapse for a body view. */
    private void animateExpand(final View body, final boolean expand) {
        Object prev = body.getTag(0x7f0a0001);
        if (prev instanceof android.animation.ValueAnimator) {
            ((android.animation.ValueAnimator) prev).cancel();
        }
        body.animate().cancel();
        if (!animationsOn()) {
            body.setVisibility(expand ? View.VISIBLE : View.GONE);
            return;
        }
        if (expand) {
            body.setVisibility(View.VISIBLE);
            body.measure(
                    View.MeasureSpec.makeMeasureSpec(
                            body.getWidth() > 0 ? body.getWidth()
                                    : getResources().getDisplayMetrics()
                                            .widthPixels,
                            View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0,
                            View.MeasureSpec.UNSPECIFIED));
            final int target = body.getMeasuredHeight();
            body.getLayoutParams().height = 0;
            body.requestLayout();
            android.animation.ValueAnimator a =
                    android.animation.ValueAnimator.ofInt(0, target);
            a.setDuration(280);
            a.setInterpolator(new android.view.animation
                    .DecelerateInterpolator());
            a.addUpdateListener(
                    new android.animation.ValueAnimator
                            .AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(
                        android.animation.ValueAnimator v) {
                    body.getLayoutParams().height =
                            (Integer) v.getAnimatedValue();
                    body.requestLayout();
                }
            });
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(
                        android.animation.Animator animation) {
                    body.getLayoutParams().height =
                            ViewGroup.LayoutParams.WRAP_CONTENT;
                    body.requestLayout();
                }
            });
            body.setTag(0x7f0a0001, a);
            body.setAlpha(0f);
            body.animate().alpha(1f).setDuration(240).start();
            a.start();
        } else {
            final int start = body.getHeight();
            android.animation.ValueAnimator a =
                    android.animation.ValueAnimator.ofInt(start, 0);
            a.setDuration(240);
            a.setInterpolator(new android.view.animation
                    .DecelerateInterpolator());
            a.addUpdateListener(
                    new android.animation.ValueAnimator
                            .AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(
                        android.animation.ValueAnimator v) {
                    body.getLayoutParams().height =
                            (Integer) v.getAnimatedValue();
                    body.requestLayout();
                }
            });
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(
                        android.animation.Animator animation) {
                    body.setVisibility(View.GONE);
                    body.getLayoutParams().height =
                            ViewGroup.LayoutParams.WRAP_CONTENT;
                    body.requestLayout();
                }
            });
            body.setTag(0x7f0a0001, a);
            body.animate().alpha(0f).setDuration(180).start();
            a.start();
        }
    }

    /**
     * Make a card collapsible: first child is the header (tap to
     * expand/collapse), the rest becomes the animated body. A
     * rotating chevron joins the header when it is a row.
     */
    private void makeCollapsible(final LinearLayout cardView,
                                 String description) {
        if (cardView.getChildCount() < 2) return;
        final LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        while (cardView.getChildCount() > 1) {
            View child = cardView.getChildAt(1);
            cardView.removeViewAt(1);
            body.addView(child);
        }
        cardView.addView(body);
        View header = cardView.getChildAt(0);
        final Ui.IconView chevron = new Ui.IconView(this,
                Ui.IconView.CHEVRON, pal.sub);
        chevron.setRotation(90f);
        if (header instanceof LinearLayout
                && ((LinearLayout) header).getOrientation()
                        == LinearLayout.HORIZONTAL) {
            LinearLayout.LayoutParams clp =
                    new LinearLayout.LayoutParams(dp(20), dp(20));
            clp.setMarginStart(dp(8));
            ((LinearLayout) header).addView(chevron, clp);
        } else {
            LinearLayout headRow = new LinearLayout(this);
            headRow.setOrientation(LinearLayout.HORIZONTAL);
            headRow.setGravity(Gravity.CENTER_VERTICAL);
            cardView.removeViewAt(0);
            headRow.addView(header, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            headRow.addView(chevron,
                    new LinearLayout.LayoutParams(dp(20), dp(20)));
            cardView.addView(headRow, 0);
            header = headRow;
        }
        final boolean[] expanded = {true};
        View tapTarget = header;
        tapTarget.setClickable(true);
        tapTarget.setFocusable(true);
        tapTarget.setSelected(true);
        tapTarget.setMinimumHeight(dp(48));
        tapTarget.setContentDescription(description + " · "
                + t("collapse"));
        pressable(tapTarget);
        tapTarget.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                expanded[0] = !expanded[0];
                animateExpand(body, expanded[0]);
                chevron.animate()
                        .rotation(expanded[0] ? 90f : 0f)
                        .setDuration(240).start();
                v.setSelected(expanded[0]);
                v.setContentDescription(description + " · "
                        + t(expanded[0] ? "collapse" : "expand"));
            }
        });
    }

    private LinearLayout actionButton(String label, int icon, boolean primary,
                                      View.OnClickListener onClick) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER);
        b.setPaddingRelative(dp(12), dp(13), dp(12), dp(13));
        b.setMinimumHeight(dp(52));
        b.setBackground(primary ? Ui.primaryButton(pal, dp(16)) : Ui.ghostButton(pal, dp(16)));
        b.setClickable(true);
        b.setFocusable(true);
        int fg = primary ? pal.onAccent : pal.accent;
        if (icon >= 0) {
            Ui.IconView iv = new Ui.IconView(this, icon, fg);
            iv.setAnimatedIcons(animationsOn());
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(20), dp(20));
            ip.setMarginEnd(dp(8));
            b.addView(iv, ip);
        }
        TextView t = fitOneLine(text(label, 15.5f, fg, true),
                11, 16);
        t.setGravity(Gravity.CENTER);
        b.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        b.setContentDescription(label);
        b.setOnClickListener(onClick);
        pressable(b);
        return b;
    }

    /** Shorter full-width action button so a full result fits
     *  one screen with its buttons stacked line by line. */
    private void compactActionButton(View button) {
        button.setMinimumHeight(dp(44));
        button.setPaddingRelative(dp(10), dp(8), dp(10), dp(8));
    }

    private EditText input(String hint, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(Ui.alpha(pal.sub, 170));
        e.setTextColor(pal.text);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16.5f));
        e.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        e.setInputType(inputType);
        e.setSingleLine(true);
        e.setBackground(Ui.inputFieldStateful(pal, dp(14)));
        e.setPaddingRelative(dp(14), dp(13), dp(14), dp(13));
        e.setMinimumHeight(dp(52));
        e.setContentDescription(hint);
        e.setHighlightColor(Ui.alpha(pal.accent, 90));
        e.setMinWidth(0);
        noSquareFocus(e);
        return e;
    }

    /** Force one straight line with end-ellipsis (names, numbers). */
    private TextView oneLine(TextView t) {
        t.setSingleLine(true);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    // Numbers only: letters can never be typed or pasted into a
    // phone field; a single leading + is kept for country detection.
    private InputFilter phoneFilter() {
        return new InputFilter() {
            @Override public CharSequence filter(CharSequence source, int start, int end,
                    android.text.Spanned dest, int dstart, int dend) {
                String cleaned = Inputs.filterPhoneInsert(
                        source.subSequence(start, end), dest, dstart, dend);
                return cleaned.contentEquals(source.subSequence(start, end))
                        ? null : cleaned;
            }
        };
    }

    private InputFilter digitsFilter() {
        return new InputFilter() {
            @Override public CharSequence filter(CharSequence source, int start, int end,
                    android.text.Spanned dest, int dstart, int dend) {
                String cleaned = Inputs.filterDigitsInsert(
                        source.subSequence(start, end), dest, dstart, dend);
                return cleaned.contentEquals(source.subSequence(start, end))
                        ? null : cleaned;
            }
        };
    }

    private InputFilter bulkFilter() {
        return new InputFilter() {
            @Override public CharSequence filter(CharSequence source, int start, int end,
                    android.text.Spanned dest, int dstart, int dend) {
                String cleaned = Inputs.filterBulkInsert(
                        source.subSequence(start, end), dest, dstart, dend);
                return cleaned.contentEquals(source.subSequence(start, end))
                        ? null : cleaned;
            }
        };
    }

    // Name: one straight line, max 75 characters, typing and paste.
    private InputFilter nameFilter() {
        return new InputFilter() {
            @Override public CharSequence filter(CharSequence source, int start, int end,
                    android.text.Spanned dest, int dstart, int dend) {
                String cleaned = Inputs.filterNameInsert(
                        source.subSequence(start, end), dest, dstart, dend);
                return cleaned.contentEquals(source.subSequence(start, end))
                        ? null : cleaned;
            }
        };
    }


    /** Brand logo only — standard app identity, no profile photo. */
    private Ui.LogoView brandLogoView() {
        return new Ui.LogoView(this, pal.accent);
    }

    /** One-time cleanup of the removed profile-photo feature's file. */
    private void cleanupLegacyProfilePhoto() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "profile-photo.jpg");
            if (f.isFile()) f.delete();
        } catch (Exception ignored) {}
    }

    /**
     * Sun/moon header switch: one tap flips between Light and
     * Dark (from Auto it switches to the opposite of what is
     * showing). Auto remains available in Settings.
     */
    private LinearLayout themeToggleButton() {
        LinearLayout btn = new LinearLayout(this);
        btn.setOrientation(LinearLayout.HORIZONTAL);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Ui.ghostButton(pal, dp(999)));
        Ui.IconView icon = new Ui.IconView(this,
                pal.light ? Ui.IconView.MOON : Ui.IconView.SUN,
                pal.accent);
        icon.setAnimatedIcons(animationsOn());
        btn.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        btn.setMinimumWidth(dp(44));
        btn.setMinimumHeight(dp(44));
        btn.setClickable(true);
        btn.setFocusable(true);
        btn.setContentDescription(t("app_theme") + " · "
                + t(pal.light ? "theme_dark" : "theme_light"));
        pressable(btn);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                store.setTheme(pal.light
                        ? Ui.THEME_DARK : Ui.THEME_LIGHT);
                TelegramSync.requestSyncDebounced(MainActivity.this);
                CheckWidget.refreshAll(MainActivity.this);
                rebuildAll();
            }
        });
        return btn;
    }

    /** Standard header, Home page only: main V logo and the
     *  full brand at the start; language, theme and the framed
     *  Telegram profile (or connect button) at the end, in
     *  compact 44dp controls so the brand is never truncated.
     *  Tapping the profile opens Profile, where connecting
     *  happens when signed out. Other pages carry only their
     *  own title, no repeated header. */
    private LinearLayout headerRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Ui.LogoView logo = brandLogoView();
        logo.setContentDescription(PLAIN_NAME);
        row.addView(logo, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPaddingRelative(dp(8), 0, dp(2), 0);
        titles.setMinimumWidth(0);
        titles.addView(fitBrandLine(text(BRAND, 15f, pal.text, true),
                8, 15));
        titles.addView(fitBrandLine(text(t("wa_status"), 11.5f,
                pal.sub, false), 8, 12));
        row.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout language = new LinearLayout(this);
        language.setOrientation(LinearLayout.HORIZONTAL);
        language.setGravity(Gravity.CENTER);
        language.setBackground(Ui.ghostButton(pal, dp(999)));
        Ui.IconView globe = new Ui.IconView(this,
                Ui.IconView.GLOBE, pal.accent);
        globe.setAnimatedIcons(animationsOn());
        language.addView(globe,
                new LinearLayout.LayoutParams(dp(22), dp(22)));
        language.setMinimumWidth(dp(44));
        language.setMinimumHeight(dp(44));
        language.setClickable(true);
        language.setFocusable(true);
        language.setContentDescription(t("language") + " · "
                + I18n.name(lang));
        pressable(language);
        language.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                if (page == PAGE_LANGUAGE) return;
                languageReturnTab = page == PAGE_TABS
                        ? tab : TAB_SETTINGS;
                showLanguagePicker();
            }
        });
        LinearLayout.LayoutParams languageLp =
                new LinearLayout.LayoutParams(dp(44), dp(44));
        languageLp.setMarginStart(dp(2));
        row.addView(language, languageLp);
        LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(
                dp(44), dp(44));
        toggleLp.setMarginStart(dp(2));
        row.addView(themeToggleButton(), toggleLp);
        TelegramSync.ProfileInfo info = TelegramSync.profile(this);
        View telegramInner;
        if (info != null) {
            telegramInner = telegramAvatar(34, info);
        } else {
            LinearLayout connect = new LinearLayout(this);
            connect.setOrientation(LinearLayout.HORIZONTAL);
            connect.setGravity(Gravity.CENTER);
            connect.setBackground(Ui.primaryButton(pal, dp(999)));
            Ui.IconView plane = new Ui.IconView(this,
                    Ui.IconView.PLANE, pal.onAccent);
            plane.setAnimatedIcons(animationsOn());
            connect.addView(plane,
                    new LinearLayout.LayoutParams(dp(21), dp(21)));
            telegramInner = connect;
        }
        // A clear circular frame around the profile picture /
        // connect button, with the picture inset inside it.
        FrameLayout telegram = new FrameLayout(this);
        GradientDrawable frame = new GradientDrawable();
        frame.setShape(GradientDrawable.OVAL);
        frame.setColor(pal.card);
        frame.setStroke(dp(2), pal.accent);
        telegram.setBackground(frame);
        telegram.addView(telegramInner, new FrameLayout.LayoutParams(
                dp(34), dp(34), Gravity.CENTER));
        telegram.setContentDescription(info != null
                ? t("profile") : t("continue_telegram"));
        telegram.setClickable(true);
        telegram.setFocusable(true);
        telegram.setMinimumWidth(dp(44));
        telegram.setMinimumHeight(dp(44));
        pressable(telegram);
        telegram.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v); showTab(TAB_PROFILE, true);
            }
        });
        LinearLayout.LayoutParams telegramLp =
                new LinearLayout.LayoutParams(dp(44), dp(44));
        telegramLp.setMarginStart(dp(4));
        row.addView(telegram, telegramLp);
        return row;
    }

    /** Compact page title + subtitle under the brand header. */
    private void addPageTitle(LinearLayout pageCol, String title,
                              String subtitle) {
        TextView titleView = fitOneLine(text(title, 21f,
                pal.text, true), 15, 21);
        titleView.setPaddingRelative(0, dp(14), 0, 0);
        pageCol.addView(titleView);
        if (subtitle != null && !subtitle.isEmpty()) {
            pageCol.addView(wrapTwo(text(subtitle, 13f,
                    pal.sub, false)));
        }
    }

    /**
     * Telegram-style list row: icon, label (+ optional smaller
     * line), chevron. Used for links and settings entries so
     * every screen reads as one organized list.
     */
    private LinearLayout navRow(int icon, String label, String sub,
                                View.OnClickListener onClick) {
        return navRow(icon, label, sub, pal.accent, onClick);
    }

    private LinearLayout navRow(int icon, String label, String sub,
                                int iconColor,
                                View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(2), dp(10), dp(2), dp(10));
        row.setMinimumHeight(dp(60));
        row.setBackground(Ui.listRow(pal, dp(14)));
        row.setClickable(true);
        row.setFocusable(true);
        if (icon >= 0) {
            LinearLayout.LayoutParams ip =
                    new LinearLayout.LayoutParams(dp(36), dp(36));
            ip.setMarginEnd(dp(12));
            row.addView(iconBadge(icon, iconColor, 36), ip);
        }
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setMinimumWidth(0);
        titles.addView(wrapTwo(text(label, 15f, pal.text, false)));
        if (sub != null && !sub.isEmpty()) {
            titles.addView(wrapTwo(text(sub, 12.5f, pal.sub, false)));
        }
        LinearLayout.LayoutParams titlesLp =
                new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titlesLp.setMarginEnd(dp(8));
        row.addView(titles, titlesLp);
        row.addView(new Ui.IconView(this, Ui.IconView.CHEVRON, pal.sub),
                new LinearLayout.LayoutParams(dp(18), dp(18)));
        row.setContentDescription(sub == null || sub.isEmpty()
                ? label : label + " " + sub);
        pressable(row);
        row.setOnClickListener(onClick);
        return row;
    }

    /** Divider layout inset to align after a row's icon badge. */
    private LinearLayout.LayoutParams dividerLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.setMarginStart(dp(50));
        return lp;
    }

    /** Hairline divider between list rows in a card. */
    private View rowDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(Ui.alpha(pal.stroke, 110));
        return divider;
    }

    private LinearLayout statBox(String value, String label, int valueColor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(Ui.card(pal, dp(16)));
        box.setPaddingRelative(dp(8), dp(13), dp(8), dp(13));
        // Equal height in a row whatever the label length, so
        // neighbouring boxes never step or clip each other.
        box.setMinimumHeight(dp(84));
        box.setContentDescription(label + ": " + value);
        TextView v = fitOneLine(text(value, 20f, valueColor, true),
                12, 20);
        v.setGravity(Gravity.CENTER);
        box.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        try {
            countUp(v, Long.parseLong(value.replaceAll("[^0-9-]", "")));
        } catch (Exception ignored) {}
        TextView l = wrapTwo(text(label, 11.5f, pal.sub, false));
        l.setGravity(Gravity.CENTER);
        box.addView(l, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    /** Checks whose status is known from saved history: the
     *  breakdown total. counts[0] is the lifetime total, which
     *  can be larger; a donut/legend must sum to its own centre,
     *  so it uses this, never the lifetime number. */
    private int breakdownTotal(int[] counts) {
        int total = 0;
        for (int i : new int[]{1, 2, 3, 6}) {
            if (counts.length > i) total += Math.max(0, counts[i]);
        }
        return total;
    }

    /**
     * Your checks, classified the same everywhere: lifetime
     * total, then every status that makes it up -- Banned, Not
     * Banned and Official WhatsApp Required always (leaving
     * Official out is what made the numbers not add up), plus
     * Unknown when any exist. Four or five boxes go two-by-two
     * on a phone so no label is squeezed or clipped.
     */
    private void addStatRow(LinearLayout parent, int[] counts,
                            boolean includeOfficial) {
        java.util.List<String[]> items = new ArrayList<>();
        java.util.List<Integer> colors = new ArrayList<>();
        items.add(new String[]{fmtCount(counts[0]),
                t("total_checks")});
        colors.add(pal.accent);
        items.add(new String[]{fmtCount(counts[1]), t("banned")});
        colors.add(semRed());
        items.add(new String[]{fmtCount(counts[2]),
                t("not_banned")});
        colors.add(semGreen());
        if (includeOfficial) {
            items.add(new String[]{fmtCount(counts[3]),
                    t("official_required")});
            colors.add(semAmber());
        }
        if (counts.length > 6 && counts[6] > 0) {
            items.add(new String[]{fmtCount(counts[6]),
                    t("status_unknown")});
            colors.add(pal.sub);
        }
        int perRow = items.size() > 3 ? 2 : items.size();
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int start = 0; start < items.size(); start += perRow) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            if (start > 0) row.setPaddingRelative(0, dp(10), 0, 0);
            for (int i = start;
                    i < Math.min(start + perRow, items.size()); i++) {
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(0,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                1f);
                if (i > start) lp.setMarginStart(dp(10));
                row.addView(statBox(items.get(i)[0],
                        items.get(i)[1], colors.get(i)), lp);
            }
            // Odd last box keeps the same width as the rest.
            if (items.size() % perRow == 1 && perRow == 2
                    && start + perRow >= items.size()) {
                View spacer = new View(this);
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(0,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                1f);
                lp.setMarginStart(dp(10));
                row.addView(spacer, lp);
            }
            grid.addView(row);
        }
        addCard(parent, grid, 14);
    }

    /**
     * Result breakdown (Profile + Overview, one classification):
     * donut segments, legend rows and bars all use the same
     * breakdown total, Official WhatsApp Required is always
     * shown in amber, Unknown joins when it exists, and on a
     * narrow phone the legend stacks under the donut instead of
     * being squeezed beside it.
     */
    private void addBreakdown(LinearLayout cardView, int[] counts) {
        int total = breakdownTotal(counts);
        boolean hasUnknown = counts.length > 6 && counts[6] > 0;
        int[] values = hasUnknown
                ? new int[]{counts[1], counts[2], counts[3], counts[6]}
                : new int[]{counts[1], counts[2], counts[3]};
        int[] colors = hasUnknown
                ? new int[]{semRed(), semGreen(), semAmber(), pal.sub}
                : new int[]{semRed(), semGreen(), semAmber()};
        boolean narrow = getResources().getConfiguration()
                .screenWidthDp < 400;
        LinearLayout statsRow = new LinearLayout(this);
        statsRow.setOrientation(narrow ? LinearLayout.VERTICAL
                : LinearLayout.HORIZONTAL);
        statsRow.setGravity(Gravity.CENTER);
        Ui.DonutView donut = new Ui.DonutView(this, values, colors,
                pal.text, Ui.alpha(pal.stroke, 120),
                fmtCount(total), t("checks_label"));
        int donutSize = narrow ? 132 : 128;
        LinearLayout.LayoutParams donutLp =
                new LinearLayout.LayoutParams(dp(donutSize),
                        dp(donutSize));
        if (narrow) donutLp.gravity = Gravity.CENTER_HORIZONTAL;
        statsRow.addView(donut, donutLp);
        if (animationsOn()) donut.animateIn();
        LinearLayout legend = new LinearLayout(this);
        legend.setOrientation(LinearLayout.VERTICAL);
        legend.setPaddingRelative(narrow ? 0 : dp(16),
                narrow ? dp(8) : 0, 0, 0);
        legend.addView(legendRow(t("banned"), counts[1], total,
                semRed()));
        legend.addView(legendRow(t("not_banned"), counts[2], total,
                semGreen()));
        legend.addView(legendRow(t("official_required"), counts[3],
                total, semAmber()));
        if (hasUnknown) {
            legend.addView(legendRow(t("status_unknown"), counts[6],
                    total, pal.sub));
        }
        statsRow.addView(legend, narrow
                ? new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams statsLp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        statsLp.topMargin = dp(12);
        cardView.addView(statsRow, statsLp);
    }

    // Result-image status colours: red banned, green not
    // banned, amber Official WhatsApp Required, grey unknown.
    static int statusColor(String status) {
        if ("banned".equals(status)) return Ui.RED;
        if ("active".equals(status)) return Ui.GREEN;
        if ("blocked".equals(status)) return Ui.WARNING;
        return 0xFF636366;
    }

    // On-screen status colours: readable in Light theme too.
    int statusColorUi(String status) {
        if ("banned".equals(status)) return semRed();
        if ("active".equals(status)) return semGreen();
        if ("blocked".equals(status)) return semAmber();
        return pal.sub; // unknown: neutral grey
    }

    static String statusLabel(String status) {
        if ("banned".equals(status)) return "Banned";
        if ("blocked".equals(status)) return "Official WhatsApp Required";
        if ("active".equals(status)) return "Not Banned";
        return "Unknown";
    }

    String statusLabelUi(String status) {
        if ("banned".equals(status)) return t("banned");
        if ("blocked".equals(status)) return t("official_required");
        if ("active".equals(status)) return t("not_banned");
        return t("status_unknown");
    }

    /** Rapid-tap dedupe for check/install actions. */
    private boolean tapDeduped(String key) {
        long now = System.currentTimeMillis();
        if (key.equals(lastTapKey) && now - lastTapAt < 700L) return true;
        lastTapKey = key;
        lastTapAt = now;
        return false;
    }

    // ---------- Home ----------
    private View buildHomePage() {
        LinearLayout pageCol = column(18);
        pageCol.addView(headerRow());
        TelegramSync.ProfileInfo tgInfo = TelegramSync.profile(this);
        String name = tgInfo != null
                && !tgInfo.telegramName.isEmpty()
                ? Inputs.displayName(tgInfo.telegramName)
                : tgInfo != null && !tgInfo.name.isEmpty()
                        ? Inputs.displayName(tgInfo.name)
                        : Inputs.displayName(store.username());
        TextView greeting = oneLine(text(
                name.isEmpty() ? t("welcome") : t("hello") + ", " + name,
                20f, pal.text, true));
        greeting.setPaddingRelative(0, dp(14), 0, 0);
        pageCol.addView(greeting);
        pageCol.addView(oneLine(text(t("home_subtitle"),
                13f, pal.sub, false)));
        // Pulsing live dot, compact under the greeting.
        LinearLayout liveRow = new LinearLayout(this);
        liveRow.setOrientation(LinearLayout.HORIZONTAL);
        liveRow.setGravity(Gravity.CENTER_VERTICAL);
        liveRow.setPaddingRelative(0, dp(8), 0, 0);
        final View liveDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(semGreen());
        liveDot.setBackground(dotBg);
        liveRow.addView(liveDot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        TextView liveLabel = text(t("live_now"), 11.5f, semGreen(), true);
        liveLabel.setLetterSpacing(0.08f);
        liveLabel.setPaddingRelative(dp(6), 0, 0, 0);
        liveRow.addView(liveLabel);
        liveRow.setContentDescription(t("live_now"));
        pageCol.addView(liveRow);
        if (animationsOn()) {
            android.animation.ObjectAnimator pulse =
                    android.animation.ObjectAnimator.ofFloat(liveDot,
                            "alpha", 1f, 0.35f, 1f);
            pulse.setDuration(1600);
            pulse.setRepeatCount(
                    android.animation.ValueAnimator.INFINITE);
            pulse.start();
            liveDot.addOnAttachStateChangeListener(
                    new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {}
                @Override public void onViewDetachedFromWindow(View v) {
                    pulse.cancel();
                }
            });
        }

        // Named navigation pills (Mini App parity): each clearly
        // opens its page, expand-on-touch like everything else.
        LinearLayout pillRow = new LinearLayout(this);
        pillRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] pills = {
                {t("search_history"), "history"},
                {t("live_stats"), "stats"},
                {t("settings"), "settings"}};
        int[] pillIcons = {Ui.IconView.HISTORY,
                Ui.IconView.CHART, Ui.IconView.GEAR};
        for (int i = 0; i < pills.length; i++) {
            final String dest = pills[i][1];
            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER);
            pill.setPaddingRelative(dp(8), dp(11), dp(8), dp(11));
            Ui.IconView pillIcon = new Ui.IconView(this,
                    pillIcons[i], pal.onAccent);
            pillIcon.setAnimatedIcons(animationsOn());
            LinearLayout.LayoutParams pillIconLp =
                    new LinearLayout.LayoutParams(dp(19), dp(19));
            pillIconLp.setMarginEnd(dp(6));
            pill.addView(pillIcon, pillIconLp);
            TextView pillLabel = fitOneLine(text(pills[i][0], 13f,
                    pal.onAccent, true), 10, 13);
            pillLabel.setGravity(Gravity.CENTER);
            pill.addView(pillLabel, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            pill.setMinimumHeight(dp(48));
            pill.setBackground(Ui.primaryButton(pal, dp(999)));
            pill.setClickable(true);
            pill.setFocusable(true);
            pill.setContentDescription(pills[i][0]);
            pressable(pill);
            pill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    haptic(v);
                    if ("history".equals(dest)) {
                        showTab(TAB_HISTORY, true);
                    } else if ("stats".equals(dest)) {
                        showOverviewPage(true);
                    } else {
                        showTab(TAB_SETTINGS, true);
                    }
                }
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) plp.setMarginStart(dp(9));
            pillRow.addView(pill, plp);
        }
        // Check card first: navigation pills follow it below.
        LinearLayout checkCard = card();
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(new Ui.IconView(this, Ui.IconView.SEARCH, pal.accent),
                new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView ct = oneLine(text(t("check_number"), 18f, pal.text, true));
        ct.setPaddingRelative(dp(9), 0, 0, 0);
        titleRow.addView(ct, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        checkCard.addView(titleRow);

        // A restored full number reads its country code first, like
        // the Mini App; otherwise the user's picked country stands.
        savedPhone = Inputs.cleanPhonePaste(savedPhone);
        maybeSwitchCountryFromInput(savedPhone);
        // Country pill beside the number field, like the Mini App
        final String[] country = Countries.byIso(selectedIso);
        LinearLayout countryPill = new LinearLayout(this);
        countryPill.setOrientation(LinearLayout.HORIZONTAL);
        countryPill.setGravity(Gravity.CENTER_VERTICAL);
        countryPill.setBackground(Ui.inputField(pal, dp(14), false));
        countryPill.setPaddingRelative(dp(12), dp(14), dp(10), dp(14));
        countryPill.setClickable(true);
        countryPill.setFocusable(true);
        countryBtnLabel = oneLine(text(country[3] + " +" + country[2], 15.5f, pal.text, true));
        countryPill.addView(countryBtnLabel);
        countryPill.setContentDescription(t("country"));
        countryPill.setMinimumHeight(dp(52));
        pressable(countryPill);
        countryPill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { haptic(v); showCountryPicker(false); }
        });
        // Phone input + paste
        LinearLayout phoneRow = new LinearLayout(this);
        phoneRow.setOrientation(LinearLayout.HORIZONTAL);
        phoneRow.setGravity(Gravity.CENTER_VERTICAL);
        phoneInput = input(t("phone_number"), InputType.TYPE_CLASS_PHONE);
        phoneInput.setFilters(new InputFilter[]{phoneFilter()});
        if (!savedPhone.isEmpty()) {
            phoneInput.setText(savedPhone);
            phoneInput.setSelection(phoneInput.getText().length());
        }
        phoneInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                savedPhone = s.toString();
                maybeSwitchCountryFromInput(savedPhone);
            }
        });
        phoneInput.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        phoneInput.setTextDirection(View.TEXT_DIRECTION_LTR);
        phoneInput.setMinimumHeight(dp(52));
        phoneInput.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                if (phoneInput != null) {
                    // Flat royal-blue border while typing.
                    phoneInput.setBackground(
                            Ui.inputField(pal, dp(14), hasFocus));
                }
                if (hasFocus || phoneInput == null) return;
                String text = phoneInput.getText().toString().trim();
                if (!text.startsWith("+")) return;
                String digits = text.replaceAll("[^0-9]", "");
                String code = Countries.byIso(selectedIso)[2];
                if (digits.startsWith(code) && digits.length() > code.length()) {
                    phoneInput.setText(digits.substring(code.length()));
                }
            }
        });
        phoneInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        phoneInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent ev) {
                startCheck();
                return true;
            }
        });
        phoneRow.addView(countryPill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams phoneLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        phoneLp.setMarginStart(dp(10));
        phoneRow.addView(phoneInput, phoneLp);
        LinearLayout paste = new LinearLayout(this);
        paste.setGravity(Gravity.CENTER);
        paste.setBackground(Ui.ghostButton(pal, dp(14)));
        paste.setPaddingRelative(dp(13), dp(13), dp(13), dp(13));
        paste.addView(new Ui.IconView(this, Ui.IconView.PASTE, pal.accent),
                new LinearLayout.LayoutParams(dp(20), dp(20)));
        paste.setContentDescription(t("paste_number"));
        paste.setMinimumWidth(dp(52));
        paste.setMinimumHeight(dp(52));
        pressable(paste);
        paste.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip()
                        && cm.getPrimaryClip().getItemCount() > 0) {
                    CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(MainActivity.this);
                    String rawPaste = t == null ? "" : t.toString();
                    if (Inputs.phoneTruncated(rawPaste)) {
                        toast(t("number_too_long_paste"));
                        return;
                    }
                    if (Inputs.hasMultipleNumbers(rawPaste)) {
                        toast(t("multiple_numbers_paste"));
                        savedBulk = Inputs.cleanBulkPaste(rawPaste);
                        showBulk(true);
                        return;
                    }
                    String cleaned = Inputs.cleanPhonePaste(rawPaste);
                    if (!cleaned.isEmpty()) {
                        phoneInput.setText(cleaned);
                        phoneInput.setSelection(phoneInput.getText().length());
                        toast(t("pasted"));
                        return;
                    }
                }
                toast(t("clipboard_empty"));
            }
        });
        LinearLayout.LayoutParams pasteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pasteLp.setMarginStart(dp(10));
        phoneRow.addView(paste, pasteLp);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(16);
        checkCard.addView(phoneRow, prLp);

        TextView hint = text(t("phone_hint"),
                12.5f, pal.sub, false);
        hint.setPaddingRelative(dp(2), dp(8), dp(2), 0);
        checkCard.addView(hint);

        phoneError = text("", 13.5f, semRed(), false);
        phoneError.setPaddingRelative(dp(2), dp(6), dp(2), 0);
        phoneError.setVisibility(View.GONE);
        phoneError.setAccessibilityLiveRegion(
                View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
        checkCard.addView(phoneError);

        // Check button with spinner
        LinearLayout checkBtn = new LinearLayout(this);
        checkBtn.setOrientation(LinearLayout.HORIZONTAL);
        checkBtn.setGravity(Gravity.CENTER);
        checkBtn.setPaddingRelative(dp(16), dp(15), dp(16), dp(15));
        checkBtn.setBackground(Ui.primaryButton(pal, dp(16)));
        checkBtn.setClickable(true);
        checkSpinner = new ProgressBar(this);
        checkSpinner.setIndeterminate(true);
        checkSpinner.getIndeterminateDrawable().setColorFilter(
                pal.onAccent, android.graphics.PorterDuff.Mode.SRC_IN);
        checkSpinner.setVisibility(View.GONE);
        LinearLayout.LayoutParams spinLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        spinLp.setMarginEnd(dp(10));
        checkBtn.addView(checkSpinner, spinLp);
        checkIcon = new Ui.IconView(this,
                Ui.IconView.SEARCH, pal.onAccent);
        checkIcon.setAnimatedIcons(animationsOn());
        LinearLayout.LayoutParams checkIconLp =
                new LinearLayout.LayoutParams(dp(21), dp(21));
        checkIconLp.setMarginEnd(dp(8));
        checkBtn.addView(checkIcon, checkIconLp);
        checkBtnLabel = oneLine(text(checking ? t("checking") : t("check"), 16.5f, pal.onAccent, true));
        checkBtn.addView(checkBtnLabel);
        checkBtn.setContentDescription(t("check_number"));
        checkBtn.setMinimumHeight(dp(56));
        pressable(checkBtn);
        checkBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { haptic(v); startCheck(); }
        });
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.topMargin = dp(16);
        checkCard.addView(checkBtn, cbLp);
        if (checking) {
            checkSpinner.setVisibility(View.VISIBLE);
            checkIcon.setVisibility(View.GONE);
        }
        addCard(pageCol, checkCard, 14);
        addCard(pageCol, pillRow, 14);

        // Quick actions: Watchlist / Bulk / Paste & Check
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        int watchCount = store.watches().size();
        quickRow.addView(quickTile(Ui.IconView.EYE, t("watchlist"),
                watchCount == 0 ? t("notify_on_unban")
                        : watchCount == 1 ? t("number_count_one")
                        : t("numbers_count").replace("{n}",
                                String.valueOf(watchCount)),
                semViolet(),
                new View.OnClickListener() {
                    @Override public void onClick(View v) { haptic(v); showWatchPage(true); }
                }), quickLp(true));
        quickRow.addView(quickTile(Ui.IconView.BULK, t("bulk_check"), t("bulk_sub"),
                Ui.chartColor(pal, 7),
                new View.OnClickListener() {
                    @Override public void onClick(View v) { haptic(v); showBulk(true); }
                }), quickLp(false));
        quickRow.addView(quickTile(Ui.IconView.PASTE, t("paste_check"), t("from_clipboard"),
                Ui.chartColor(pal, 5),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        ClipboardManager cm = (ClipboardManager)
                                getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null && cm.hasPrimaryClip()
                                && cm.getPrimaryClip().getItemCount() > 0) {
                            CharSequence t = cm.getPrimaryClip().getItemAt(0)
                                    .coerceToText(MainActivity.this);
                            String rawPaste = t == null ? "" : t.toString();
                            if (Inputs.phoneTruncated(rawPaste)) {
                                toast(t("number_too_long_paste"));
                                return;
                            }
                            if (Inputs.hasMultipleNumbers(rawPaste)) {
                                toast(t("multiple_numbers_paste"));
                                savedBulk = Inputs.cleanBulkPaste(rawPaste);
                                showBulk(true);
                                return;
                            }
                            final String cleaned =
                                    Inputs.cleanPhonePaste(rawPaste);
                            if (!cleaned.isEmpty()) {
                                // Confirm before checking a pasted
                                // number the user may not have seen.
                                showRoundedDialog(
                                        new android.app.AlertDialog.Builder(
                                        MainActivity.this)
                                        .setTitle(t("paste_check"))
                                        .setMessage(cleaned)
                                        .setPositiveButton(t("check"),
                                                (d, w) -> {
                                                    savedPhone = cleaned;
                                                    if (phoneInput != null) {
                                                        phoneInput.setText(savedPhone);
                                                    }
                                                    startCheck();
                                                })
                                        .setNegativeButton(t("cancel"),
                                                null));
                                return;
                            }
                        }
                        toast(t("clipboard_empty"));
                    }
                }), quickLp(false));
        addCard(pageCol, quickRow, 14);

        // Your stats (on-device/synced history), classified
        // apart from the community Live Stats card below it.
        TextView yourStats = sectionTitle(t("your_stats")
                .toUpperCase(BanData.localeFor(lang)));
        yourStats.setPaddingRelative(dp(2), dp(20), dp(2), 0);
        pageCol.addView(yourStats);
        addStatRow(pageCol, TelegramSync.mergedCounts(this, store), true);
        addLiveStatsCard(pageCol);

        // Overview entry
        LinearLayout overviewCard = card();
        overviewCard.setOrientation(LinearLayout.HORIZONTAL);
        overviewCard.setGravity(Gravity.CENTER_VERTICAL);
        overviewCard.setClickable(true);
        overviewCard.setFocusable(true);
        overviewCard.addView(new Ui.IconView(this, Ui.IconView.CHART, pal.accent),
                new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout overviewTitles = new LinearLayout(this);
        overviewTitles.setOrientation(LinearLayout.VERTICAL);
        overviewTitles.setPaddingRelative(dp(12), 0, 0, 0);
        overviewTitles.addView(text(t("overview"), 16.5f, pal.text, true));
        overviewTitles.addView(text(t("overview_sub"),
                13f, pal.sub, false));
        overviewCard.addView(overviewTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        overviewCard.addView(new Ui.IconView(this, Ui.IconView.CHEVRON, pal.sub),
                new LinearLayout.LayoutParams(dp(20), dp(20)));
        overviewCard.setContentDescription(t("overview"));
        pressable(overviewCard);
        overviewCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { haptic(v); showOverviewPage(true); }
        });
        addCard(pageCol, overviewCard, 14);

        // Watching preview / tip so Home feels complete
        List<Store.WatchEntry> watches = store.watches();
        if (!watches.isEmpty()) {
            LinearLayout watchHead = new LinearLayout(this);
            watchHead.setOrientation(LinearLayout.HORIZONTAL);
            watchHead.setGravity(Gravity.CENTER_VERTICAL);
            watchHead.setPaddingRelative(dp(2), dp(20), dp(2), dp(4));
            watchHead.addView(sectionTitle(t("watching").toUpperCase(BanData.localeFor(lang))),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView seeWatch = text(t("see_all"), 13.5f, pal.accent, true);
            seeWatch.setPaddingRelative(dp(10), dp(6), dp(2), dp(6));
            seeWatch.setMinimumHeight(dp(48));
            seeWatch.setGravity(Gravity.CENTER_VERTICAL);
            seeWatch.setClickable(true);
            seeWatch.setFocusable(true);
            seeWatch.setContentDescription(t("see_all"));
            pressable(seeWatch);
            seeWatch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { haptic(v); showWatchPage(true); }
            });
            watchHead.addView(seeWatch);
            pageCol.addView(watchHead);
            int wn = Math.min(2, watches.size());
            for (int i = 0; i < wn; i++) {
                addCard(pageCol, watchRow(watches.get(i), true), i == 0 ? 6 : 10);
            }
        } else {
            LinearLayout tip = card();
            tip.setOrientation(LinearLayout.HORIZONTAL);
            tip.setGravity(Gravity.CENTER_VERTICAL);
            tip.addView(new Ui.IconView(this, Ui.IconView.BELL, pal.accent),
                    new LinearLayout.LayoutParams(dp(26), dp(26)));
            LinearLayout tipTitles = new LinearLayout(this);
            tipTitles.setOrientation(LinearLayout.VERTICAL);
            tipTitles.setPaddingRelative(dp(12), 0, 0, 0);
            tipTitles.addView(text(t("unban_tip_title"),
                    15.5f, pal.text, true));
            tipTitles.addView(text(t("unban_tip_sub"),
                    13f, pal.sub, false));
            tip.addView(tipTitles, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            addCard(pageCol, tip, 14);
        }

        // Recent checks
        List<Store.Entry> history = TelegramSync.mergedHistory(this, store);
        LinearLayout recentHead = new LinearLayout(this);
        recentHead.setOrientation(LinearLayout.HORIZONTAL);
        recentHead.setGravity(Gravity.CENTER_VERTICAL);
        recentHead.setPaddingRelative(dp(2), dp(20), dp(2), dp(4));
        recentHead.addView(sectionTitle(t("recent_checks").toUpperCase(BanData.localeFor(lang))),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!history.isEmpty()) {
            TextView seeAll = text(t("see_all"), 13.5f, pal.accent, true);
            seeAll.setPaddingRelative(dp(10), dp(6), dp(2), dp(6));
            seeAll.setMinimumHeight(dp(48));
            seeAll.setGravity(Gravity.CENTER_VERTICAL);
            seeAll.setClickable(true);
            seeAll.setFocusable(true);
            seeAll.setContentDescription(t("see_all"));
            pressable(seeAll);
            seeAll.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { haptic(v); showTab(TAB_HISTORY, true); }
            });
            recentHead.addView(seeAll);
        }
        pageCol.addView(recentHead);
        if (history.isEmpty()) {
            LinearLayout empty = card();
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.addView(new Ui.IconView(this, Ui.IconView.SHIELD, pal.accent),
                    new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView emptyTitle = text(t("no_checks"), 16.5f, pal.text, true);
            emptyTitle.setGravity(Gravity.CENTER);
            emptyTitle.setPaddingRelative(0, dp(10), 0, 0);
            empty.addView(emptyTitle);
            TextView emptySub = text(t("checked_numbers_here"),
                    13.5f, pal.sub, false);
            emptySub.setGravity(Gravity.CENTER);
            empty.addView(emptySub);
            addCard(pageCol, empty, 6);
        } else {
            int n = Math.min(5, history.size());
            for (int i = 0; i < n; i++) {
                addCard(pageCol, historyRow(history.get(i)), i == 0 ? 6 : 10);
            }
        }
        return scrollRefresh(pageCol, "home");
    }


    private LinearLayout.LayoutParams quickLp(boolean first) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (!first) lp.setMarginStart(dp(10));
        return lp;
    }

    private LinearLayout quickTile(int icon, String title, String sub,
                                   int color,
                                   View.OnClickListener onClick) {
        LinearLayout tile = card();
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPaddingRelative(dp(8), dp(16), dp(8), dp(14));
        tile.setClickable(true);
        tile.setFocusable(true);
        FrameLayout badge = new FrameLayout(this);
        View bg = new View(this);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Ui.alpha(color, 30));
        ring.setStroke(dp(1.5f), Ui.alpha(color, 160));
        bg.setBackground(ring);
        badge.addView(bg, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        badge.addView(new Ui.IconView(this, icon, color),
                new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        tile.addView(badge);
        TextView t = fitOneLine(text(title, 14.5f, pal.text, true),
                11, 15);
        t.setGravity(Gravity.CENTER);
        t.setPaddingRelative(0, dp(9), 0, 0);
        tile.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView st = wrapTwo(text(sub, 11.5f, pal.sub, false));
        st.setGravity(Gravity.CENTER);
        tile.addView(st, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        tile.setContentDescription(title);
        tile.setMinimumHeight(dp(112));
        pressable(tile);
        tile.setOnClickListener(onClick);
        return tile;
    }

    /** Normalize user input to international digits, or null if unusable. */
    String normalizeNumber(String raw, String iso) {
        PhoneRules.Result r = PhoneRules.validate(raw, iso);
        return r.ok ? r.digits : null;
    }

    /** Exact validation reason, translated, with country/length filled. */
    String validationReason(PhoneRules.Result r) {
        String msg = t(PhoneRules.reasonKey(r.reason));
        String country = r.iso == null ? "" : Countries.byIso(r.iso)[1];
        String expected = r.expectedMin < 0 ? ""
                : r.expectedMin == r.expectedMax
                        ? String.valueOf(r.expectedMin)
                        : r.expectedMin + "-" + r.expectedMax;
        return msg.replace("{country}", country)
                .replace("{expected}", expected);
    }

    private void setCheckingUi(boolean on) {
        checking = on;
        if (on) announce(t("checking"));
        if (!on) updateGate();
        if (checkSpinner != null) checkSpinner.setVisibility(on ? View.VISIBLE : View.GONE);
        if (checkIcon != null) checkIcon.setVisibility(on ? View.GONE : View.VISIBLE);
        if (checkBtnLabel != null) checkBtnLabel.setText(on ? t("checking") : t("check"));
    }

    private void showPhoneError(String msg) {
        if (phoneError == null) { toast(msg); return; }
        phoneError.setText(msg);
        phoneError.setVisibility(View.VISIBLE);
    }

    private void startCheck() {
        if (checking || tapDeduped("check")) return;
        String raw = phoneInput == null ? "" : phoneInput.getText().toString();
        if (Inputs.phoneTruncated(raw)) {
            showPhoneError(t("number_too_long_paste"));
            return;
        }
        maybeSwitchCountryFromInput(raw);
        // Embedded exact validation first.
        PhoneRules.Result validation =
                PhoneRules.validate(raw, selectedIso);
        if (!validation.ok) {
            showPhoneError(validationReason(validation));
            return;
        }
        final String digits = validation.digits;
        if (phoneError != null) phoneError.setVisibility(View.GONE);
        if (!requireOnline()) {
            showPhoneError(t("no_connection"));
            return;
        }
        hideKeyboard();
        setCheckingUi(true);
        runCheck(digits, new CheckCallback() {
            @Override public void onResult(Store.Entry entry) {
                setCheckingUi(false);
                maybeShowSaveError();
                showResult(entry, true, true);
            }
            @Override public void onError(Checker.CheckException e) {
                setCheckingUi(false);
                showPhoneError(errorMessageWithDetail(e));
            }
        });
    }

    interface CheckCallback {
        void onResult(Store.Entry entry);
        void onError(Checker.CheckException e);
    }

    void runCheck(final String digits, final CheckCallback cb) {
        net.execute(new Runnable() {
            @Override public void run() {
                try {
                    // Single check: one automatic retry on transient failure.
                    // History saves only after success, so no double-save.
                    Checker.Result r = Checker.checkWithRetry(digits);
                    final Store.Entry entry = store.addResult(r);
                    TelegramSync.requestSyncDebounced(MainActivity.this);
                    reportCheck(entry, "single");
                    ui.post(new Runnable() {
                        @Override public void run() { cb.onResult(entry); }
                    });
                } catch (final Checker.CheckException e) {
                    ui.post(new Runnable() {
                        @Override public void run() { cb.onError(e); }
                    });
                } catch (final RuntimeException e) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            cb.onError(new Checker.CheckException(
                                    Checker.ERR_FAILED));
                        }
                    });
                }
            }
        });
    }

    String errorMessage(int code) {
        switch (code) {
            case Checker.ERR_RATE_LIMITED:
                return t("error_rate_limited");
            case Checker.ERR_INVALID:
                return t("error_invalid_number");
            case Checker.ERR_NETWORK:
                return t("error_no_connection");
            default:
                return t("error_check_failed");
        }
    }

    /** Friendly message plus a small diagnostic code line when one exists. */
    String errorMessageWithDetail(Checker.CheckException e) {
        String msg = errorMessage(e.code);
        if (e.detail != null && !e.detail.isEmpty()) {
            // Keep the message simple and helpful for everyone.
        }
        return msg;
    }

    // ---------- Result ----------
    private void showResult(Store.Entry entry, boolean animate) {
        showResult(entry, animate, false);
    }

    /** Sound only for a fresh check, never on reopen/rebuild. */
    private void showResult(Store.Entry entry, boolean animate,
                            boolean fresh) {
        if (fresh) playResultSound(entry);
        resultEntry = entry;
        page = PAGE_RESULT;
        setContentPage(buildResultPage(entry), animate);
        announce(statusLabelUi(entry.status) + " · " + entry.phone);
    }

    /** Framed header icon action (Favorite / Notify) on the
     *  result page: 44dp touch target, round tinted disc. */
    private FrameLayout resultHeaderIcon(int icon, int color,
            String description, boolean selected,
            View.OnClickListener onClick) {
        FrameLayout b = new FrameLayout(this);
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(Ui.alpha(color, selected ? 36 : 18));
        disc.setStroke(dp(1), Ui.alpha(color, selected ? 150 : 70));
        b.setBackground(disc);
        b.setClickable(true);
        b.setFocusable(true);
        b.setSelected(selected);
        b.setContentDescription(description);
        b.setOnClickListener(onClick);
        pressable(b);
        Ui.IconView iv = new Ui.IconView(this, icon, color);
        iv.setAnimatedIcons(animationsOn());
        b.addView(iv, new FrameLayout.LayoutParams(dp(21), dp(21),
                Gravity.CENTER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                dp(44), dp(44));
        lp.setMarginStart(dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    private View buildResultPage(final Store.Entry e) {
        // One screen, one table, no scrolling — from a fresh
        // check, History, Favorites, Watchlist and bulk alike,
        // because every one of them opens this same page. Every
        // Favorite and Notify are icons in the result header,
        // not buttons. Share Result is the only button below
        // the table, full width on its own line; Back returns
        // to check another number. A full banned table
        // compacts (smaller header/rows/button) so everything
        // fits one screen with no scrolling.
        java.util.List<String[]> banRows = BanData.rows(e.banInfo);
        int totalRows = 3 + banRows.size()
                + (e.countryName == null || e.countryName.isEmpty()
                        ? 0 : 1);
        int heightDp = getResources().getConfiguration()
                .screenHeightDp;
        final boolean compact = totalRows > 6
                || (heightDp > 0 && heightDp < 700);
        LinearLayout pageCol = column(compact ? 12 : 16);
        if (compact) {
            pageCol.setPaddingRelative(dp(12), dp(6), dp(12), dp(4));
        }
        LinearLayout backRow = new LinearLayout(this);
        backRow.setOrientation(LinearLayout.HORIZONTAL);
        backRow.setGravity(Gravity.CENTER_VERTICAL);
        backRow.setClickable(true);
        backRow.setFocusable(true);
        backRow.setMinimumHeight(dp(compact ? 34 : 44));
        backRow.setContentDescription(t("back"));
        pressable(backRow);
        backRow.setPaddingRelative(0, 0, dp(12), dp(2));
        backRow.addView(new Ui.IconView(this, Ui.IconView.BACK, pal.accent),
                new LinearLayout.LayoutParams(dp(21), dp(21)));
        TextView backLabel = text(t("back"), 15f, pal.accent, true);
        backLabel.setPaddingRelative(dp(4), 0, 0, 0);
        backRow.addView(backLabel);
        backRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { haptic(v); showTab(tab, true); }
        });
        pageCol.addView(backRow);

        int sc = statusColorUi(e.status);
        String countryLine = e.countryName == null ? "" : e.countryName;
        if (e.countryIso != null) {
            String flag = Countries.byIso(e.countryIso)[3];
            countryLine = (flag + "  " + countryLine).trim();
        }
        LinearLayout table = card();
        table.setPaddingRelative(dp(compact ? 10 : 14),
                dp(compact ? 7 : 12), dp(compact ? 10 : 14),
                dp(compact ? 7 : 12));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout emblem = new FrameLayout(this);
        View ringBg = new View(this);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Ui.alpha(sc, 30));
        ring.setStroke(dp(2), sc);
        ringBg.setBackground(ring);
        emblem.addView(ringBg, new FrameLayout.LayoutParams(
                dp(compact ? 38 : 52), dp(compact ? 38 : 52),
                Gravity.CENTER));
        int iconType = "banned".equals(e.status) ? Ui.IconView.CROSS
                : "active".equals(e.status) ? Ui.IconView.CHECK
                : Ui.IconView.ALERT;
        emblem.addView(new Ui.IconView(this, iconType, sc),
                new FrameLayout.LayoutParams(dp(compact ? 20 : 27),
                        dp(compact ? 20 : 27), Gravity.CENTER));
        head.addView(emblem);
        LinearLayout headTitles = new LinearLayout(this);
        headTitles.setOrientation(LinearLayout.VERTICAL);
        headTitles.setPaddingRelative(dp(12), 0, 0, 0);
        headTitles.setMinimumWidth(0);
        headTitles.addView(fitOneLine(text(statusLabelUi(e.status),
                compact ? 18f : 20f, sc, true), 14, 20));
        headTitles.addView(fitOneLine(text(e.phone,
                compact ? 15f : 16f, pal.text, true), 12, 16));
        if (!countryLine.isEmpty()) {
            headTitles.addView(fitOneLine(text(countryLine,
                    compact ? 12f : 13f, pal.sub, false), 10, 13));
        }
        head.addView(headTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // Favorite and Notify live here as header icons, not as
        // full-width buttons below the table.
        final boolean favorite = store.isFavorite(e.phone);
        head.addView(resultHeaderIcon(Ui.IconView.STAR,
                favorite ? Ui.favorite(pal) : pal.sub,
                favorite ? t("favorited") : t("favorite"), favorite,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        boolean now = store.toggleFavorite(e.phone);
                        TelegramSync.requestSyncDebounced(
                                MainActivity.this);
                        toast(now ? t("added_favorites")
                                : t("removed_favorites"));
                        if (page == PAGE_RESULT) showResult(e, false);
                    }
                }));
        if ("banned".equals(e.status)) {
            final boolean watching = store.isWatching(e.phone);
            head.addView(resultHeaderIcon(Ui.IconView.BELL,
                    watching ? pal.accent : pal.sub,
                    watching ? t("stop_watching") : t("watch_unban"),
                    watching, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v); toggleWatch(e);
                        }
                    }));
        }
        table.addView(head);
        if ("blocked".equals(e.status)) {
            TextView note = text(t("official_note"), 12.5f,
                    pal.sub, false);
            note.setPaddingRelative(dp(2), dp(8), dp(2), 0);
            table.addView(note);
        }
        int rowIdx = 0;
        addTableRow(table, t("phone_number"), e.phone, rowIdx++, compact);
        if (!countryLine.isEmpty()) {
            addTableRow(table, t("country"), countryLine, rowIdx++, compact);
        }
        addTableRow(table, t("ban_status"),
                statusLabelUi(e.status), rowIdx++, compact);
        addTableRow(table, t("official"),
                "unknown".equals(e.status) ? t("status_unknown")
                        : e.needOfficialWa ? t("required")
                        : t("not_required"), rowIdx++, compact);
        for (String[] row : banRows) {
            String value = "Yes".equals(row[2]) ? t("yes_label")
                    : "No".equals(row[2]) ? t("no_label") : row[2];
            addTableRow(table, banLabel(row[0], row[1]), value,
                    rowIdx++, compact);
        }
        addCard(pageCol, table, compact ? 2 : 4);

        // One Share Result button, full width on its own
        // line: Save Image, Share Image and Copy Number live
        // inside its standard bottom sheet, not as separate
        // buttons crowding the result. There is no Check
        // another number button — Back is enough.
        LinearLayout shareBtn = actionButton(t("share_result"),
                Ui.IconView.SHARE, true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v); shareResult(e);
                    }
                });
        if (compact) compactActionButton(shareBtn);
        addCard(pageCol, shareBtn, compact ? 10 : 12);

        return pageCol;
    }

    private boolean imageWorkRunning;

    /** Result image work off the UI thread; chooser on UI thread. */
    private void shareResultImageAsync(final Store.Entry e) {
        if (imageWorkRunning) return;
        imageWorkRunning = true;
        toast(t("preparing_image"));
        announce(t("preparing_image"));
        final Ui.Palette palette = pal;
        final String language = lang;
        final String caption = resultTableText(e);
        bgNet.execute(new Runnable() {
            @Override public void run() {
                final File f = ShareFiles.prepareResultImage(
                        MainActivity.this, e, palette, language);
                ui.post(new Runnable() {
                    @Override public void run() {
                        imageWorkRunning = false;
                        if (f == null) {
                            toast(t("image_failed"));
                        } else {
                            ShareFiles.sharePreparedImage(
                                    MainActivity.this, f, language,
                                    caption);
                        }
                    }
                });
            }
        });
    }

    private void saveResultImageAsync(final Store.Entry e) {
        if (imageWorkRunning) return;
        imageWorkRunning = true;
        toast(t("preparing_image"));
        announce(t("preparing_image"));
        final Ui.Palette palette = pal;
        final String language = lang;
        bgNet.execute(new Runnable() {
            @Override public void run() {
                final boolean ok = ShareFiles.saveResultImage(
                        MainActivity.this, e, palette, language);
                ui.post(new Runnable() {
                    @Override public void run() {
                        imageWorkRunning = false;
                        toast(ok ? t("image_saved")
                                : t("image_save_failed"));
                    }
                });
            }
        });
    }

    private void shareHistoryCsvAsync() {
        if (imageWorkRunning) return;
        imageWorkRunning = true;
        toast(t("export_history"));
        final java.util.List<Store.Entry> history =
                TelegramSync.mergedHistory(this, store);
        final String language = lang;
        bgNet.execute(new Runnable() {
            @Override public void run() {
                final File f = ShareFiles.prepareHistoryCsv(
                        MainActivity.this, history, language);
                ui.post(new Runnable() {
                    @Override public void run() {
                        imageWorkRunning = false;
                        if (f == null) {
                            toast(t("export_failed"));
                        } else {
                            ShareFiles.sharePreparedCsv(
                                    MainActivity.this, f, language);
                        }
                    }
                });
            }
        });
    }

    /** Start/stop watching a banned number. Quiet confirmation, no timing talk. */
    void toggleWatch(Store.Entry e) {
        if (store.isWatching(e.phone)) {
            store.removeWatch(e.phone);
            TelegramSync.requestSyncDebounced(this);
            Notify.scheduleNext(this);
            toast(t("stopped_watching").replace("{phone}", e.phone));
        } else {
            Store.WatchEntry w = store.addWatch(e);
            TelegramSync.requestSyncDebounced(this);
            if (w == null) {
                toast(t("watchlist_full").replace("{n}",
                        String.valueOf(Watch.MAX_WATCHES)));
                return;
            }
            Notify.ensureChannel(this);
            Notify.scheduleNext(this);
            toast(t("listening_unban"));
            requestNotificationPermissionIfNeeded();
        }
        if (page == PAGE_RESULT && resultEntry != null) showResult(resultEntry, false);
        else if (page == PAGE_WATCH) showWatchPage(false);
        else if (page == PAGE_OVERVIEW) showOverviewPage(false);
        else if (page == PAGE_TABS) showTab(tab, false);
    }


    // ---------- Overview ----------
    void showOverviewPage(boolean animate) {
        page = PAGE_OVERVIEW;
        LinearLayout pageCol = column(18);
        LinearLayout backRow = new LinearLayout(this);
        backRow.setOrientation(LinearLayout.HORIZONTAL);
        backRow.setGravity(Gravity.CENTER_VERTICAL);
        backRow.setClickable(true);
        backRow.setFocusable(true);
        backRow.setMinimumHeight(dp(48));
        backRow.setContentDescription(t("back"));
        pressable(backRow);
        backRow.setPaddingRelative(0, dp(4), dp(12), dp(8));
        backRow.addView(new Ui.IconView(this, Ui.IconView.BACK, pal.accent),
                new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView backLabel = text(t("back"), 15f, pal.accent, true);
        backLabel.setPaddingRelative(dp(4), 0, 0, 0);
        backRow.addView(backLabel);
        backRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { haptic(v); showTab(tab, true); }
        });
        pageCol.addView(backRow);
        pageCol.addView(text(t("overview"), 24f, pal.text, true));
        pageCol.addView(text(t("overview_stats_sub"),
                14f, pal.sub, false));

        int[] counts = TelegramSync.mergedCounts(this, store);

        // Hero: brand card (the one profile lives in Profile).
        LinearLayout hero = card();
        LinearLayout heroRow = new LinearLayout(this);
        heroRow.setOrientation(LinearLayout.HORIZONTAL);
        heroRow.setGravity(Gravity.CENTER_VERTICAL);
        Ui.IconView heroIcon = new Ui.IconView(this, Ui.IconView.SHIELD,
                pal.accent);
        heroIcon.setAnimatedIcons(animationsOn());
        heroRow.addView(heroIcon, new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout heroTitles = new LinearLayout(this);
        heroTitles.setOrientation(LinearLayout.VERTICAL);
        heroTitles.setPaddingRelative(dp(12), 0, 0, 0);
        heroTitles.addView(oneLine(text(BRAND, 16f, pal.text, true)));
        heroTitles.addView(oneLine(text(t("wa_status"),
                12.5f, pal.accent, true)));
        heroTitles.addView(oneLine(text(t("member_since") + " "
                + fmtDate(store.memberSince()) + "  ·  "
                + t("version_label").replace("{version}",
                        currentVersionName()), 12.5f, pal.sub, false)));
        heroRow.addView(heroTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hero.addView(heroRow);
        LinearLayout heroStats = new LinearLayout(this);
        heroStats.setOrientation(LinearLayout.HORIZONTAL);
        heroStats.setPaddingRelative(0, dp(16), 0, 0);
        heroStats.addView(statBox(fmtCount(counts[0]), t("total_checks"), pal.accent),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams hb2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hb2.setMarginStart(dp(10));
        heroStats.addView(statBox(fmtCount(counts[4]), t("today"),
                Ui.chartColor(pal, 7)), hb2);
        LinearLayout.LayoutParams hb3 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hb3.setMarginStart(dp(10));
        heroStats.addView(statBox(fmtCount(store.watches().size()),
                t("watching"), semViolet()), hb3);
        hero.addView(heroStats);
        addCard(pageCol, hero, 16);

        addFullLiveStats(pageCol);

        // Result breakdown: donut + legend bars
        LinearLayout statsCard = card();
        statsCard.addView(sectionTitle(t("overview").toUpperCase(BanData.localeFor(lang))));
        addBreakdown(statsCard, counts);
        makeCollapsible(statsCard, t("stats_label"));
        addCard(pageCol, statsCard, 14);

        // Activity: only what the hero above does not already
        // show (today + watching live there), so no number is
        // repeated on the same screen.
        LinearLayout actCard = card();
        actCard.addView(sectionTitle(t("your_activity").toUpperCase(BanData.localeFor(lang))));
        LinearLayout actRow1 = new LinearLayout(this);
        actRow1.setOrientation(LinearLayout.HORIZONTAL);
        actRow1.setPaddingRelative(0, dp(12), 0, 0);
        actRow1.addView(statBox(fmtCount(counts[5]), t("this_week"),
                Ui.chartColor(pal, 9)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout.LayoutParams ab2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        ab2.setMarginStart(dp(10));
        actRow1.addView(statBox(fmtCount(store.favorites().size()),
                t("favorites"), semGold()), ab2);
        actCard.addView(actRow1);
        makeCollapsible(actCard, t("your_activity"));
        addCard(pageCol, actCard, 14);

        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout watchBtn = actionButton(t("watchlist"), Ui.IconView.EYE, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { haptic(v); showWatchPage(true); }
                });
        LinearLayout historyBtn = actionButton(t("history"), Ui.IconView.HISTORY, false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        showTab(TAB_HISTORY, true);
                    }
                });
        quickRow.addView(watchBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams histLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        histLp.setMarginStart(dp(12));
        quickRow.addView(historyBtn, histLp);
        addCard(pageCol, quickRow, 14);

        // Service info: real domain/bot/channel/version/download.
        LinearLayout serviceCard = card();
        serviceCard.addView(sectionTitle(t("links").toUpperCase(BanData.localeFor(lang))));
        LinearLayout serviceHead = new LinearLayout(this);
        serviceHead.setOrientation(LinearLayout.HORIZONTAL);
        serviceHead.setGravity(Gravity.CENTER_VERTICAL);
        serviceHead.setPaddingRelative(0, dp(12), 0, dp(4));
        Ui.IconView serviceIcon = new Ui.IconView(this, Ui.IconView.GLOBE,
                pal.accent);
        serviceIcon.setAnimatedIcons(animationsOn());
        serviceHead.addView(serviceIcon,
                new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout serviceTitles = new LinearLayout(this);
        serviceTitles.setOrientation(LinearLayout.VERTICAL);
        serviceTitles.setPaddingRelative(dp(12), 0, 0, 0);
        serviceTitles.addView(oneLine(text(BRAND, 15f, pal.text, true)));
        serviceTitles.addView(oneLine(text(PLAIN_NAME + " · Version "
                + currentVersionName(), 12.5f, pal.sub, false)));
        serviceHead.addView(serviceTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        serviceCard.addView(serviceHead);
        serviceCard.addView(linkRow(Ui.IconView.GLOBE,
                t("website_label"), "check.venomtechwrld.name.ng",
                Ui.chartColor(pal, 7), WEBSITE_URL));
        serviceCard.addView(linkRow(Ui.IconView.PLANE,
                t("miniapp_label"), "t.me/venom_mod_bot/check",
                semViolet(), MINI_APP_URL));
        serviceCard.addView(linkRow(Ui.IconView.DOWNLOAD,
                t("download_main_app"),
                Secrets.siteHost() + "/download",
                semGreen(), Secrets.downloadUrl()));
        serviceCard.addView(linkRow(Ui.IconView.PLANE,
                t("telegram_bot"), "@venom_mod_bot",
                pal.accent, Secrets.botUrl()));
        serviceCard.addView(linkRow(Ui.IconView.USERS,
                t("telegram_channel"), "@number_venom",
                semAmber(), Secrets.channelUrl()));
        makeCollapsible(serviceCard, t("links"));
        addCard(pageCol, serviceCard, 14);
        setContentPage(scrollRefresh(pageCol, "overview"), animate);
    }

    // ---------- Watchlist ----------
    void showWatchPage(boolean animate) {
        page = PAGE_WATCH;
        LinearLayout pageCol = column(18);
        LinearLayout backRow = new LinearLayout(this);
        backRow.setOrientation(LinearLayout.HORIZONTAL);
        backRow.setGravity(Gravity.CENTER_VERTICAL);
        backRow.setClickable(true);
        backRow.setFocusable(true);
        backRow.setMinimumHeight(dp(48));
        backRow.setContentDescription(t("back"));
        pressable(backRow);
        backRow.setPaddingRelative(0, dp(4), dp(12), dp(8));
        backRow.addView(new Ui.IconView(this, Ui.IconView.BACK, pal.accent),
                new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView backLabel = text(t("back"), 15f, pal.accent, true);
        backLabel.setPaddingRelative(dp(4), 0, 0, 0);
        backRow.addView(backLabel);
        backRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { haptic(v); showTab(tab, true); }
        });
        pageCol.addView(backRow);
        pageCol.addView(text(t("watchlist"), 24f, pal.text, true));
        pageCol.addView(text(t("watchlist_sub"),
                14f, pal.sub, false));

        if (!notificationsReady()) {
            LinearLayout banner = card();
            banner.setOrientation(LinearLayout.HORIZONTAL);
            banner.setGravity(Gravity.CENTER_VERTICAL);
            banner.addView(new Ui.IconView(this, Ui.IconView.BELL, pal.accent),
                    new LinearLayout.LayoutParams(dp(26), dp(26)));
            LinearLayout titles = new LinearLayout(this);
            titles.setOrientation(LinearLayout.VERTICAL);
            titles.setPaddingRelative(dp(12), 0, 0, 0);
            titles.addView(text(t("notifications_off"), 15.5f, pal.text, true));
            titles.addView(text(t("notifications_off_sub"),
                    13f, pal.sub, false));
            banner.addView(titles, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            banner.setClickable(true);
            banner.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    haptic(v);
                    if (!store.notifications()) {
                        store.setNotifications(true);
                        TelegramSync.requestSyncDebounced(MainActivity.this);
                        Notify.ensureChannel(MainActivity.this);
                    }
                    if (Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                                    != PackageManager.PERMISSION_GRANTED) {
                        requestNotificationPermissionIfNeeded();
                    } else {
                        openNotificationSettings();
                    }
                }
            });
            addCard(pageCol, banner, 16);
        }

        List<Store.WatchEntry> watches = store.watches();
        if (watches.isEmpty()) {
            LinearLayout empty = card();
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.addView(new Ui.IconView(this, Ui.IconView.BELL, pal.accent),
                    new LinearLayout.LayoutParams(dp(42), dp(42)));
            TextView t = text(t("nothing_watched"), 16.5f, pal.text, true);
            t.setGravity(Gravity.CENTER);
            t.setPaddingRelative(0, dp(10), 0, 0);
            empty.addView(t);
            TextView st = text(MainActivity.this.t("unban_tip_sub"),
                    13.5f, pal.sub, false);
            st.setGravity(Gravity.CENTER);
            empty.addView(st);
            addCard(pageCol, empty, 16);
        } else {
            for (Store.WatchEntry w : watches) {
                addCard(pageCol, watchRow(w, false), 12);
            }
        }
        setContentPage(scrollRefresh(pageCol, "watch"), animate);
    }

    void openNotificationSettings() {
        try {
            Intent i;
            if (Build.VERSION.SDK_INT >= 26) {
                i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            } else {
                i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(Uri.parse("package:" + getPackageName()));
            }
            startActivity(i);
        } catch (Exception e) {
            toast(t("open_notif_settings").replace("{brand}", BRAND));
        }
    }

    private LinearLayout watchRow(final Store.WatchEntry w, boolean compact) {
        LinearLayout row = card();
        row.setPaddingRelative(dp(16), dp(15), dp(16), dp(15));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        int sc = statusColorUi(w.status);
        FrameLayout badge = new FrameLayout(this);
        View bg = new View(this);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Ui.alpha(sc, 30));
        ring.setStroke(dp(1.5f), sc);
        bg.setBackground(ring);
        badge.addView(bg, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));
        badge.addView(new Ui.IconView(this, Ui.IconView.EYE, sc),
                new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        top.addView(badge);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPaddingRelative(dp(13), 0, 0, 0);
        titles.addView(oneLine(text(w.phone, 16.5f, pal.text, true)));
        String sub = statusLabelUi(w.status)
                + (w.countryName == null ? "" : " · " + w.countryName);
        TextView subView = text(sub, 12.5f, pal.sub, false);
        subView.setMaxLines(2);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(subView);
        top.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(top);
        if (!compact) {
            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout checkNow = actionButton(t("check_now"), Ui.IconView.REFRESH, true,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            checkWatchNow(w);
                        }
                    });
            LinearLayout stop = actionButton(t("stop_watching"), Ui.IconView.CROSS, false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            store.removeWatch(w.phone);
                            TelegramSync.requestSyncDebounced(MainActivity.this);
                            Notify.scheduleNext(MainActivity.this);
                            toast(t("stopped_watching").replace("{phone}", w.phone));
                            showWatchPage(false);
                        }
                    });
            actions.addView(checkNow, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            stopLp.setMarginStart(dp(12));
            actions.addView(stop, stopLp);
            LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            actLp.topMargin = dp(14);
            row.addView(actions, actLp);
        } else {
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { haptic(v); showWatchPage(true); }
            });
        }
        return row;
    }

    private void checkWatchNow(final Store.WatchEntry w) {
        if (checking) return;
        if (!requireOnline()) return;
        checking = true;
        toast(t("checking_short"));
        net.execute(new Runnable() {
            @Override public void run() {
                final Notify.Outcome o = Notify.checkOne(
                        getApplicationContext(), store, w, true);
                ui.post(new Runnable() {
                    @Override public void run() {
                        checking = false;
                        updateGate();
                        if (o.error != null) {
                            toast(errorMessageWithDetail(o.error));
                            showWatchPage(false);
                        } else if (o.entry != null) {
                            showResult(o.entry, true);
                        } else {
                            toast(t("still_status").replace("{status}",
                                    statusLabelUi(w.status))
                                    + ": " + w.phone);
                            showWatchPage(false);
                        }
                    }
                });
            }
        });
    }

    private void addDetailRow(LinearLayout parent, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(0, dp(9), 0, dp(9));
        TextView l = wrapTwo(text(label, 14f, pal.sub, false));
        LinearLayout.LayoutParams labelLp =
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelLp.setMarginEnd(dp(12));
        row.addView(l, labelLp);
        TextView v = wrapTwo(text(value, 14.5f, pal.text, true));
        v.setGravity(Gravity.END);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));
        parent.addView(row);
        View divider = new View(this);
        divider.setBackgroundColor(Ui.alpha(pal.stroke, 130));
        parent.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));
    }

    /** Translated label for a known ban field, else the source label. */
    private String banLabel(String key, String fallback) {
        if ("banType".equals(key)) return t("ban_type");
        if ("violationType".equals(key)) return t("violation_type");
        if ("violationReason".equals(key)) return t("violation_reason");
        if ("banDate".equals(key)) return t("banned_on");
        if ("canAppeal".equals(key)) return t("can_appeal");
        if ("appealStatus".equals(key)) return t("appeal_status");
        if ("appealCreatedAt".equals(key)) return t("appeal_created");
        String extra = ShareFiles.extraLabelKey(key);
        if (extra != null) return t(extra);
        return fallback;
    }

    /**
     * Table row: royal-blue/grey alternating bands. Tap expands
     * the row (full wrapped value, larger) and collapses it back —
     * expand-on-touch for every result data row.
     */
    private void addTableRow(LinearLayout parent, String label,
                             String value, int idx) {
        addTableRow(parent, label, value, idx, false);
    }

    private void addTableRow(LinearLayout parent, String label,
                             String value, int idx,
                             final boolean compact) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(11), dp(compact ? 3 : 7), dp(11),
                dp(compact ? 3 : 7));
        row.setMinimumHeight(dp(compact ? 28 : 40));
        int band = idx % 2 == 0 ? Ui.alpha(pal.accent, pal.light ? 16 : 22)
                : Ui.alpha(pal.stroke, 40);
        row.setBackground(Ui.rounded(band, Ui.alpha(pal.accent, 46), dp(10)));
        TextView l = text(label, compact ? 12.5f : 13.5f,
                pal.sub, true);
        row.addView(l, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView v = oneLine(text(value,
                compact ? 13.5f : 14.5f, pal.text, true));
        v.setGravity(Gravity.END);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f);
        vlp.setMarginStart(dp(10));
        row.addView(v, vlp);
        final boolean[] expanded = {false};
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(label + ": " + value + " · "
                + t("expand"));
        pressable(row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                haptic(view);
                expanded[0] = !expanded[0];
                if (expanded[0]) {
                    v.setSingleLine(false);
                    v.setMaxLines(6);
                    v.setEllipsize(null);
                    v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f));
                } else {
                    oneLine(v);
                    v.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                            sp(compact ? 13.5f : 14.5f));
                }
                view.setContentDescription(label + ": " + value + " · "
                        + t(expanded[0] ? "collapse" : "expand"));
                if (animationsOn()) {
                    view.setScaleX(0.985f);
                    view.setScaleY(0.985f);
                    view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(260)
                            .setInterpolator(new android.view.animation
                                    .OvershootInterpolator(2f))
                            .start();
                }
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(compact ? 2 : 5);
        parent.addView(row, rlp);
        if (animationsOn()) {
            row.setAlpha(0f);
            row.setTranslationY(dp(10));
            row.animate().alpha(1f).translationY(0f)
                    .setStartDelay(Math.min(420, idx * 55)).setDuration(300).start();
        }
    }

    private void addBanRow(LinearLayout parent, Map<String, Object> info, String key, String label) {
        if (info == null || !info.containsKey(key)) return;
        String value = formatBanValue(key, info.get(key));
        if (value == null || value.isEmpty()) return;
        addDetailRow(parent, label, value);
    }

    static String formatBanValue(String key, Object value) {
        return BanData.formatValue(key, value);
    }

    static String humanize(String s) {
        String cleaned = s.replaceAll("[_-]+", " ").replaceAll("\\s+", " ").trim();
        if (cleaned.isEmpty()) return cleaned;
        StringBuilder b = new StringBuilder();
        for (String word : cleaned.split(" ")) {
            if (b.length() > 0) b.append(' ');
            b.append(Character.toUpperCase(word.charAt(0)));
            if (word.length() > 1) b.append(word.substring(1).toLowerCase(Locale.ENGLISH));
        }
        return b.toString();
    }

    /** The exact full result table, for Copy and Share alike. */
    private String resultTableText(Store.Entry e) {
        String countryLine = e.countryName == null ? "" : e.countryName;
        if (e.countryIso != null) {
            String flag = Countries.byIso(e.countryIso)[3];
            countryLine = (flag + "  " + countryLine).trim();
        }
        java.util.Map<String, String> known =
                new java.util.HashMap<>();
        known.put("banType", t("ban_type"));
        known.put("violationType", t("violation_type"));
        known.put("violationReason", t("violation_reason"));
        known.put("banDate", t("banned_on"));
        known.put("canAppeal", t("can_appeal"));
        known.put("appealStatus", t("appeal_status"));
        known.put("appealCreatedAt", t("appeal_created"));
        for (String k : new String[]{"valid", "callingCode", "type",
                "carrier", "region", "timezone", "lineType",
                "isWhatsApp", "registered", "profileName", "about",
                "lastSeen", "reviewState", "reviewStatus",
                "expiresAt", "until"}) {
            String labelKey = ShareFiles.extraLabelKey(k);
            if (labelKey != null) known.put(k, t(labelKey));
        }
        return ResultTable.build(BRAND, t("phone_number"), e.phone,
                t("country"), countryLine,
                t("ban_status"), e.status,
                t("official"), e.needOfficialWa,
                e.banInfo, t("checked_at"), e.checkedAt,
                statusLabelUi(e.status), t("required"),
                t("not_required"), t("status_unknown"), known,
                t("yes_label"), t("no_label"));
    }

    /**
     * Share Result opens one standard bottom sheet:
     * Save Image (gallery), Share Image (other apps, with the
     * full result caption) and Copy Number. No separate
     * buttons on the result page.
     */
    private void shareResult(final Store.Entry e) {
        final android.app.Dialog sheet =
                new android.app.Dialog(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogSurface(pal, dp(28)));
        box.setPaddingRelative(dp(20), dp(10), dp(20), dp(18));
        View handle = new View(this);
        handle.setBackground(Ui.rounded(
                Ui.alpha(pal.sub, 110), 0, dp(3)));
        LinearLayout.LayoutParams handleLp =
                new LinearLayout.LayoutParams(dp(44), dp(5));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(handle, handleLp);
        TextView title = text(t("share_result"), 19f,
                pal.text, true);
        title.setGravity(Gravity.CENTER);
        title.setPaddingRelative(0, dp(16), 0, dp(6));
        box.addView(title);
        TextView sub = fitOneLine(text(e.phone, 14f,
                pal.sub, false), 11, 14);
        sub.setGravity(Gravity.CENTER);
        sub.setPaddingRelative(0, 0, 0, dp(12));
        box.addView(sub);
        box.addView(shareSheetRow(Ui.IconView.SAVE,
                t("save_image_short"), semGreen(),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v); sheet.dismiss();
                        saveResultImageAsync(e);
                    }
                }));
        box.addView(shareSheetRow(Ui.IconView.IMAGE,
                t("share_image"), pal.accent,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v); sheet.dismiss();
                        shareResultImageAsync(e);
                    }
                }));
        box.addView(shareSheetRow(Ui.IconView.COPY,
                t("copy_number"), semViolet(),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v); sheet.dismiss();
                        copyNumber(e);
                    }
                }));
        LinearLayout cancel = actionButton(t("cancel"), -1,
                false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v); sheet.dismiss();
                    }
                });
        LinearLayout.LayoutParams cancelLp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelLp.topMargin = dp(12);
        box.addView(cancel, cancelLp);
        sheet.setContentView(box);
        sheet.setCanceledOnTouchOutside(true);
        if (sheet.getWindow() != null) {
            sheet.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(
                            android.graphics.Color.TRANSPARENT));
            sheet.getWindow().setGravity(Gravity.BOTTOM);
            sheet.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            noSquareFocus(sheet.getWindow().getDecorView());
        }
        sheet.show();
        if (animationsOn()) {
            box.setTranslationY(dp(56));
            box.setAlpha(0f);
            box.animate().translationY(0f).alpha(1f)
                    .setDuration(300)
                    .setInterpolator(new android.view.animation
                            .DecelerateInterpolator())
                    .start();
        }
    }

    private LinearLayout shareSheetRow(int icon, String label,
                                       int color,
                                       View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(58));
        row.setPaddingRelative(dp(12), dp(8), dp(10), dp(8));
        row.setBackground(Ui.ghostButton(pal, dp(16)));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(label);
        row.addView(iconBadge(icon, color, 40));
        TextView name = fitOneLine(text(label, 16f,
                pal.text, true), 12, 16);
        name.setPaddingRelative(dp(14), 0, dp(8), 0);
        row.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Ui.IconView chevron = new Ui.IconView(this,
                Ui.IconView.CHEVRON, pal.sub);
        chevron.setAnimatedIcons(animationsOn());
        row.addView(chevron, new LinearLayout.LayoutParams(
                dp(20), dp(20)));
        row.setOnClickListener(click);
        pressable(row);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    private void copyNumber(Store.Entry e) {
        ClipboardManager cm = (ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(
                    t("phone_number"), e.phone));
        }
        toast(t("number_copied"));
        announce(t("number_copied"));
    }

    private void appendShareLine(StringBuilder b, Map<String, Object> info, String key, String label) {
        if (info == null || !info.containsKey(key)) return;
        String v = formatBanValue(key, info.get(key));
        if (v != null && !v.isEmpty()) b.append(label).append(": ").append(v).append('\n');
    }

    // ---------- History ----------
    private String sourceLabel(String source) {
        if ("miniapp".equals(source)) return t("source_miniapp");
        if ("bot".equals(source) || "private".equals(source)) {
            return t("source_bot");
        }
        if ("website".equals(source)) return t("source_website");
        if ("group".equals(source)) return t("source_group");
        if ("guest".equals(source)) return t("source_guest");
        if ("inline".equals(source)) return t("source_inline");
        if (source == null || "app".equals(source)) return t("source_app");
        return t("source_other");
    }

    /** One colour per check source, matching the source stats. */
    private int sourceColor(String source) {
        if ("miniapp".equals(source)) return semViolet();
        if ("website".equals(source)) return Ui.chartColor(pal, 7);
        if ("group".equals(source)) return Ui.chartColor(pal, 6);
        if ("guest".equals(source)) return pal.sub;
        if ("inline".equals(source)) return Ui.chartColor(pal, 4);
        if ("bot".equals(source) || "private".equals(source)) {
            return semGreen();
        }
        if (source == null || "app".equals(source)) {
            return pal.accent;
        }
        return Ui.chartColor(pal, 9);
    }

    private LinearLayout historyRow(final Store.Entry e) {
        java.util.Set<String> favs = store.favorites();
        java.util.Set<String> watched = new java.util.HashSet<>();
        for (Store.WatchEntry w : store.watches()) {
            watched.add(w.phone.replaceAll("[^0-9]", ""));
        }
        return historyRow(e, favs, watched);
    }

    /** Row with fav/watch snapshots parsed once per render. */
    private LinearLayout historyRow(final Store.Entry e,
            final java.util.Set<String> favSnapshot,
            final java.util.Set<String> watchSnapshot) {
        LinearLayout outer = card();
        outer.setPaddingRelative(dp(12), dp(8), dp(4), dp(8));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setBackground(Ui.listRow(pal, dp(16)));
        row.setClickable(true);
        outer.addView(row);
        int sc = statusColorUi(e.status);
        FrameLayout badge = new FrameLayout(this);
        View bg = new View(this);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Ui.alpha(sc, 30));
        ring.setStroke(dp(1.5f), sc);
        bg.setBackground(ring);
        badge.addView(bg, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        int iconType = "banned".equals(e.status) ? Ui.IconView.CROSS
                : "active".equals(e.status) ? Ui.IconView.CHECK
                : Ui.IconView.ALERT; // blocked + unknown: never a tick
        badge.addView(new Ui.IconView(this, iconType, sc),
                new FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER));
        row.addView(badge);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPaddingRelative(dp(11), 0, 0, 0);
        titles.setMinimumWidth(0);
        titles.addView(fitOneLine(text(e.phone, 16f, pal.text, true),
                12, 16));
        String sub = statusLabelUi(e.status)
                + (e.countryName == null ? "" : " · " + e.countryName)
                + " · " + fmtDateTime(e.checkedAt);
        TextView subView = text(sub, 12.5f, pal.sub, false);
        subView.setMaxLines(2);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(subView);
        // Source badge: where this check came from, in that
        // source's colour.
        int sourceTint = sourceColor(e.source);
        TextView sourceBadge = fitOneLine(text(sourceLabel(e.source),
                11f, sourceTint, true), 9, 11);
        sourceBadge.setPaddingRelative(dp(8), dp(3), dp(8), dp(3));
        sourceBadge.setBackground(Ui.badge(pal, dp(999), sourceTint));
        LinearLayout badgeRow = new LinearLayout(this);
        badgeRow.setOrientation(LinearLayout.HORIZONTAL);
        badgeRow.setPaddingRelative(0, dp(5), 0, 0);
        badgeRow.addView(sourceBadge);
        titles.addView(badgeRow);
        LinearLayout.LayoutParams titlesLp =
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titlesLp.setMarginEnd(dp(2));
        row.addView(titles, titlesLp);
        if ("banned".equals(e.status)) {
            final boolean[] watching = {watchSnapshot.contains(
                    e.phone.replaceAll("[^0-9]", ""))};
            final LinearLayout bell = new LinearLayout(this);
            bell.setGravity(Gravity.CENTER);
            bell.setPaddingRelative(dp(6), dp(8), dp(6), dp(8));
            bell.setMinimumWidth(dp(44));
            bell.setMinimumHeight(dp(48));
            pressable(bell);
            if (watching[0]) bell.setBackground(Ui.rounded(
                    Ui.alpha(pal.accent, 36), Ui.alpha(pal.accent, 120), dp(12)));
            final Ui.IconView bellIcon = new Ui.IconView(this,
                    Ui.IconView.BELL,
                    watching[0] ? semViolet() : pal.sub);
            bell.addView(bellIcon,
                    new LinearLayout.LayoutParams(dp(20), dp(20)));
            bell.setContentDescription(watching[0] ? t("stop_watching") : t("watch_unban"));
            bell.setClickable(true);
            bell.setFocusable(true);
            bell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    haptic(v);
                    // In-place update: list scroll position stays.
                    if (watching[0]) {
                        store.removeWatch(e.phone);
                        TelegramSync.requestSyncDebounced(MainActivity.this);
                        watching[0] = false;
                        watchSnapshot.remove(
                                e.phone.replaceAll("[^0-9]", ""));
                        toast(t("stopped_watching")
                                .replace("{phone}", e.phone));
                    } else {
                        Store.WatchEntry w = store.addWatch(e);
                        TelegramSync.requestSyncDebounced(MainActivity.this);
                        if (w == null) {
                            maybeShowSaveError();
                            toast(t("watchlist_full").replace("{n}",
                                    String.valueOf(Watch.MAX_WATCHES)));
                            return;
                        }
                        watching[0] = true;
                        watchSnapshot.add(
                                e.phone.replaceAll("[^0-9]", ""));
                        Notify.ensureChannel(MainActivity.this);
                        toast(t("listening_unban"));
                        requestNotificationPermissionIfNeeded();
                    }
                    Notify.scheduleNext(MainActivity.this);
                    bell.setBackground(watching[0] ? Ui.rounded(
                            Ui.alpha(pal.accent, 36),
                            Ui.alpha(pal.accent, 120), dp(12)) : null);
                    bellIcon.setColor(watching[0] ? semViolet() : pal.sub);
                    bell.setContentDescription(watching[0]
                            ? t("stop_watching") : t("watch_unban"));
                    maybeShowSaveError();
                }
            });
            row.addView(bell);
        }
        final boolean[] favorite = {favSnapshot.contains(
                e.phone.replaceAll("[^0-9]", ""))};
        final LinearLayout star = new LinearLayout(this);
        star.setGravity(Gravity.CENTER);
        star.setPaddingRelative(dp(6), dp(8), dp(6), dp(8));
        star.setMinimumWidth(dp(44));
        star.setMinimumHeight(dp(48));
        pressable(star);
        if (favorite[0]) star.setBackground(Ui.rounded(
                Ui.alpha(pal.accent, 36), Ui.alpha(pal.accent, 130), dp(12)));
        final Ui.IconView starIcon = new Ui.IconView(this,
                Ui.IconView.STAR,
                favorite[0] ? semGold() : pal.sub);
        star.addView(starIcon,
                new LinearLayout.LayoutParams(dp(20), dp(20)));
        star.setContentDescription(favorite[0] ? t("remove_favorite") : t("add_favorite"));
        star.setClickable(true);
        star.setFocusable(true);
        star.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                boolean now = store.toggleFavorite(e.phone);
                TelegramSync.requestSyncDebounced(MainActivity.this);
                favorite[0] = now;
                if (now) {
                    favSnapshot.add(e.phone.replaceAll("[^0-9]", ""));
                } else {
                    favSnapshot.remove(e.phone.replaceAll("[^0-9]", ""));
                }
                toast(now ? t("added_favorites") : t("removed_favorites"));
                maybeShowSaveError();
                // In-place update, except the Favorites filter
                // where an unfavorited row must leave the list.
                if (page == PAGE_TABS && tab == TAB_HISTORY
                        && historyFilter == 4 && !now) {
                    showTab(tab, false);
                    return;
                }
                star.setBackground(now ? Ui.rounded(
                        Ui.alpha(pal.accent, 36),
                        Ui.alpha(pal.accent, 130), dp(12)) : null);
                starIcon.setColor(now ? semGold() : pal.sub);
                star.setContentDescription(now
                        ? t("remove_favorite") : t("add_favorite"));
            }
        });
        row.addView(star);
        final LinearLayout expandBtn = new LinearLayout(this);
        expandBtn.setGravity(Gravity.CENTER);
        expandBtn.setMinimumWidth(dp(40));
        expandBtn.setMinimumHeight(dp(48));
        final Ui.IconView chevron = new Ui.IconView(this,
                Ui.IconView.CHEVRON, pal.sub);
        expandBtn.addView(chevron,
                new LinearLayout.LayoutParams(dp(20), dp(20)));
        expandBtn.setContentDescription(t("expand") + " " + e.phone);
        expandBtn.setClickable(true);
        expandBtn.setFocusable(true);
        pressable(expandBtn);
        row.addView(expandBtn);
        // Expandable inline detail (history entries expand on touch;
        // tapping the row itself still opens the full result).
        final LinearLayout detail = new LinearLayout(this);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setPaddingRelative(dp(4), dp(6), dp(8), dp(8));
        detail.setVisibility(View.GONE);
        addDetailRow(detail, t("ban_status"), statusLabelUi(e.status));
        if (e.countryName != null) {
            addDetailRow(detail, t("country"), e.countryName);
        }
        addDetailRow(detail, t("source_label"), sourceLabel(e.source));
        outer.addView(detail);
        final boolean[] expanded = {false};
        expandBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                expanded[0] = !expanded[0];
                animateExpand(detail, expanded[0]);
                chevron.animate().rotation(expanded[0] ? 90f : 0f)
                        .setDuration(240).start();
                v.setContentDescription(
                        t(expanded[0] ? "collapse" : "expand")
                                + " " + e.phone);
            }
        });
        row.setContentDescription(e.phone + " · " + statusLabelUi(e.status));
        row.setFocusable(true);
        pressable(row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                showResult(e, true);
            }
        });
        noSquareFocus(outer);
        return outer;
    }

    private View buildHistoryPage() {
        LinearLayout pageCol = column(18);
        // The count here is the history on this page, so it
        // always matches the list under it -- not the lifetime
        // total, which can be larger than the saved history.
        final List<Store.Entry> allCached =
                TelegramSync.mergedHistory(this, store);
        addPageTitle(pageCol, t("search_history"),
                allCached.size() == 1
                ? t("history_count_one")
                : t("history_count_many").replace("{n}",
                        fmtCount(allCached.size())));
        if (!allCached.isEmpty()) {
            LinearLayout exportCard = card();
            exportCard.setPaddingRelative(dp(18), dp(4), dp(18), dp(4));
            exportCard.addView(navRow(Ui.IconView.DOWNLOAD,
                    t("export_history"), t("export_history_sub"),
                    Ui.chartColor(pal, 7),
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            shareHistoryCsvAsync();
                        }
                    }));
            addCard(pageCol, exportCard, 12);
        }

        final EditText search = input(t("search_by_number_or_date"),
                InputType.TYPE_CLASS_TEXT);
        search.setFilters(new InputFilter[]{new InputFilter() {
            @Override public CharSequence filter(CharSequence source,
                    int start, int end, android.text.Spanned dest,
                    int dstart, int dend) {
                String cleaned = Inputs.filterHistorySearchInsert(
                        source.subSequence(start, end), dest,
                        dstart, dend);
                return cleaned.contentEquals(
                        source.subSequence(start, end)) ? null : cleaned;
            }
        }});
        historyQuery = Inputs.filterHistorySearchInsert(
                historyQuery, "", 0, 0);
        search.setText(historyQuery);
        search.setSelection(search.getText().length());
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.topMargin = dp(16);
        pageCol.addView(search, searchLp);

        final String[] filters = {t("all"), t("banned"),
                t("not_banned"), t("official_required"),
                t("favorites")};
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        int[] filterColors = {pal.accent, semRed(), semGreen(),
                semAmber(), semGold()};
        for (int i = 0; i < filters.length; i++) {
            final int idx = i;
            boolean selected = historyFilter == i;
            int chipText = !selected ? pal.sub
                    : !pal.light && (i == 3 || i == 4)
                            ? 0xFF1C1C1E : pal.onAccent;
            TextView chip = fitOneLine(text(filters[i], 13f,
                    chipText, selected), 11, 13);
            chip.setGravity(Gravity.CENTER);
            chip.setPaddingRelative(dp(14), dp(12), dp(14), dp(12));
            chip.setMinimumHeight(dp(48));
            // Selected chip wears its filter's colour: blue All,
            // red Banned, green Not Banned, amber Official
            // WhatsApp Required, gold Favourites.
            chip.setBackground(selected
                    ? Ui.rounded(filterColors[i], 0, dp(20))
                    : Ui.chip(pal, false, dp(20)));
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setSelected(selected);
            chip.setContentDescription(filters[i]);
            pressable(chip);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    haptic(v);
                    historyFilter = idx;
                    showTab(TAB_HISTORY, false);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.setMarginStart(dp(8));
            chipRow.addView(chip, lp);
        }
        android.widget.HorizontalScrollView chipScroll = new android.widget.HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(chipRow);
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.topMargin = dp(12);
        pageCol.addView(chipScroll, chipLp);

        final TextView countLabel = text("", 12.5f, pal.sub, false);
        countLabel.setPaddingRelative(dp(2), dp(14), 0, dp(4));
        pageCol.addView(countLabel);

        // Recycling list: stays smooth with hundreds of saved checks.
        final List<Store.Entry> shown = new ArrayList<>();
        final ListView list = new ListView(this);
        list.setDivider(null);
        list.setVerticalScrollBarEnabled(false);
        list.setBackgroundColor(Color.TRANSPARENT);
        list.setCacheColorHint(Color.TRANSPARENT);
        list.setSelector(Ui.rounded(Ui.alpha(pal.accent, 36), 0, dp(16)));
        list.setDrawSelectorOnTop(false);
        final java.util.Set<String> favSnapshot = store.favorites();
        final java.util.Set<String> watchSnapshot =
                new java.util.HashSet<>();
        for (Store.WatchEntry w : store.watches()) {
            watchSnapshot.add(w.phone.replaceAll("[^0-9]", ""));
        }
        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View convert, ViewGroup parent) {
                LinearLayout wrap;
                if (convert instanceof LinearLayout) {
                    wrap = (LinearLayout) convert;
                    wrap.removeAllViews();
                } else {
                    wrap = new LinearLayout(MainActivity.this);
                    wrap.setOrientation(LinearLayout.VERTICAL);
                    wrap.setPaddingRelative(0, dp(5), 0, dp(5));
                }
                wrap.addView(historyRow(shown.get(i),
                        favSnapshot, watchSnapshot));
                return wrap;
            }
        };
        list.setAdapter(adapter);
        final TextView emptyView = text("", 14.5f, pal.sub, false);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPaddingRelative(dp(16), dp(36), dp(16), dp(16));
        pageCol.addView(emptyView);
        list.setEmptyView(emptyView);
        // Last row clears the bottom navigation.
        list.setPaddingRelative(0, 0, 0, dp(16));
        list.setClipToPadding(false);

        final Runnable render = new Runnable() {
            @Override public void run() {
                List<Store.Entry> all = allCached;
                String q = OnlineGate.normalizeSearchDigits(
                        historyQuery);
                java.util.Set<String> favs = favSnapshot;
                shown.clear();
                int matches = 0;
                for (Store.Entry e : all) {
                    if (historyFilter == 1 && !"banned".equals(e.status)) continue;
                    if (historyFilter == 2 && !"active".equals(e.status)) continue;
                    if (historyFilter == 3 && !"blocked".equals(e.status)) continue;
                    if (historyFilter == 4
                            && !favs.contains(e.phone.replaceAll("[^0-9]", ""))) continue;
                    if (!OnlineGate.searchMatches(e.phone, q)
                            && !Inputs.historyDateMatches(e.checkedAt,
                                    historyQuery, null)) continue;
                    matches++;
                    if (shown.size() < historyShownLimit) shown.add(e);
                }
                countLabel.setText(shown.isEmpty() ? ""
                        : t("showing_of")
                                .replace("{shown}",
                                        String.valueOf(shown.size()))
                                .replace("{total}",
                                        String.valueOf(matches))
                                + (shown.size() >= historyShownLimit
                                        ? " · " + t("scroll_more")
                                        : ""));
                emptyView.setText(all.isEmpty()
                        ? t("no_checks") + ". "
                                + t("checked_numbers_here")
                        : historyFilter == 4
                                ? t("no_favorites")
                                : t("no_search_results"));
                adapter.notifyDataSetChanged();
            }
        };
        render.run();
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(
                    android.widget.AbsListView v, int state) {}
            @Override public void onScroll(android.widget.AbsListView v,
                    int first, int visible, int total) {
                if (total > 0 && first + visible >= total - 5
                        && shown.size() >= historyShownLimit) {
                    historyShownLimit += 100;
                    render.run();
                }
            }
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                historyQuery = s.toString();
                historyShownLimit = 100;
                render.run();
            }
        });
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        pageCol.addView(list, listLp);
        return pullWrap(pageCol, list, "history");
    }

    // ---------- Country picker ----------
    private void showCountryPicker(boolean forDefault) {
        countryForDefault = forDefault;
        page = PAGE_COUNTRY;
        LinearLayout pageCol = column(18);
        LinearLayout backRow = new LinearLayout(this);
        backRow.setOrientation(LinearLayout.HORIZONTAL);
        backRow.setGravity(Gravity.CENTER_VERTICAL);
        backRow.setClickable(true);
        backRow.setFocusable(true);
        backRow.setMinimumHeight(dp(48));
        backRow.setContentDescription(t("back"));
        pressable(backRow);
        backRow.setPaddingRelative(0, dp(4), dp(12), dp(8));
        backRow.addView(new Ui.IconView(this, Ui.IconView.BACK, pal.accent),
                new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView backLabel = text(t("back"), 15f, pal.accent, true);
        backLabel.setPaddingRelative(dp(4), 0, 0, 0);
        backRow.addView(backLabel);
        backRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                showTab(countryForDefault ? TAB_SETTINGS : TAB_HOME, true);
            }
        });
        pageCol.addView(backRow);
        pageCol.addView(text(forDefault ? t("default_country") : t("choose_country"), 23f, pal.text, true));
        final EditText search = input(t("search_country"), InputType.TYPE_CLASS_TEXT);
        search.setFilters(new InputFilter[]{nameFilter()});
        if (savedCountryQuery != null && !savedCountryQuery.isEmpty()) {
            search.setText(savedCountryQuery);
            search.setSelection(search.getText().length());
        }
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.topMargin = dp(14);
        pageCol.addView(search, searchLp);

        final List<String[]> shown = new ArrayList<>();
        final ListView list = new ListView(this);
        list.setDivider(null);
        list.setVerticalScrollBarEnabled(false);
        list.setBackgroundColor(Color.TRANSPARENT);
        list.setCacheColorHint(Color.TRANSPARENT);
        list.setSelector(Ui.rounded(Ui.alpha(pal.accent, 36), 0, dp(16)));
        list.setDrawSelectorOnTop(false);
        final String currentIso = forDefault
                ? defaultCountryIso() : selectedIso;
        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View convert, ViewGroup parent) {
                final String[] c = shown.get(i);
                LinearLayout wrap;
                LinearLayout row;
                TextView nameView, codeView;
                if (convert instanceof LinearLayout && convert.getTag() instanceof Object[]) {
                    wrap = (LinearLayout) convert;
                    Object[] holder = (Object[]) wrap.getTag();
                    row = (LinearLayout) holder[0];
                    nameView = (TextView) holder[1];
                    codeView = (TextView) holder[2];
                } else {
                    wrap = new LinearLayout(MainActivity.this);
                    wrap.setOrientation(LinearLayout.VERTICAL);
                    wrap.setPaddingRelative(0, dp(4), 0, dp(4));
                    row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPaddingRelative(dp(16), dp(14), dp(16), dp(14));
                    nameView = text("", 15.5f, pal.text, false);
                    codeView = text("", 14.5f, pal.accent, true);
                    row.addView(nameView, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    row.addView(codeView);
                    wrap.addView(row);
                    wrap.setTag(new Object[]{row, nameView, codeView});
                }
                boolean selected = c[0].equals(currentIso);
                row.setBackground(selected
                        ? Ui.selectedRow(pal, dp(14))
                        : Ui.card(pal, dp(14)));
                noSquareFocus(wrap);
                oneLine(nameView);
                oneLine(codeView);
                nameView.setText(c[3] + "  " + c[1]);
                nameView.setTextColor(pal.text);
                nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(15.5f));
                codeView.setText("+" + c[2]);
                codeView.setTextColor(pal.accent);
                codeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14.5f));
                return wrap;
            }
        };
        list.setAdapter(adapter);
        final TextView countryEmpty = text(t("no_country_results"),
                14.5f, pal.sub, false);
        countryEmpty.setGravity(Gravity.CENTER);
        countryEmpty.setPaddingRelative(dp(16), dp(36), dp(16), dp(16));
        pageCol.addView(countryEmpty);
        list.setEmptyView(countryEmpty);
        final Runnable filter = new Runnable() {
            @Override public void run() {
                String q = search.getText().toString();
                savedCountryQuery = q;
                shown.clear();
                for (String[] c : Countries.ALL) {
                    if (Countries.matchesSearch(c, q)) shown.add(c);
                }
                adapter.notifyDataSetChanged();
            }
        };
        filter.run();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { filter.run(); }
        });
        list.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override public void onItemClick(android.widget.AdapterView<?> parent, View v, int pos, long id) {
                haptic(v);
                String[] c = shown.get(pos);
                hideKeyboard();
                if (countryForDefault) {
                    applyDefaultCountry(c[0]);
                } else {
                    applyPickedCountry(c[0]);
                }
                if (countryForDefault) {
                    toast(t("default_country_set").replace("{country}", c[1]));
                    showTab(TAB_SETTINGS, true);
                } else {
                    showTab(TAB_HOME, true);
                }
            }
        });
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listLp.topMargin = dp(10);
        pageCol.addView(list, listLp);
        setContentPage(pageCol, true);
    }

    // ---------- Bulk check ----------
    private void showBulk(boolean animate) {
        page = PAGE_BULK;
        LinearLayout pageCol = column(18);
        LinearLayout backRow = new LinearLayout(this);
        backRow.setOrientation(LinearLayout.HORIZONTAL);
        backRow.setGravity(Gravity.CENTER_VERTICAL);
        backRow.setClickable(true);
        backRow.setFocusable(true);
        backRow.setMinimumHeight(dp(48));
        backRow.setContentDescription(t("back"));
        pressable(backRow);
        backRow.setPaddingRelative(0, dp(4), dp(12), dp(8));
        backRow.addView(new Ui.IconView(this, Ui.IconView.BACK, pal.accent),
                new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView backLabel = text(t("back"), 15f, pal.accent, true);
        backLabel.setPaddingRelative(dp(4), 0, 0, 0);
        backRow.addView(backLabel);
        backRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { haptic(v); showTab(TAB_HOME, true); }
        });
        pageCol.addView(backRow);
        pageCol.addView(text(t("bulk_check"), 24f, pal.text, true));
        pageCol.addView(text(t("bulk_sub_long"),
                14f, pal.sub, false));

        LinearLayout inputCard = card();
        bulkInput = new EditText(this);
        bulkInput.setHint("+1234567890\n+233241234567\n+14155550123");
        bulkInput.setHintTextColor(Ui.alpha(pal.sub, 160));
        bulkInput.setTextColor(pal.text);
        bulkInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(15.5f));
        bulkInput.setInputType(InputType.TYPE_CLASS_PHONE | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        bulkInput.setSingleLine(false);
        bulkInput.setFilters(new InputFilter[]{bulkFilter()});
        bulkInput.setMinLines(5);
        bulkInput.setGravity(Gravity.TOP | Gravity.START);
        if (savedBulk != null && !savedBulk.isEmpty()) {
            bulkInput.setText(savedBulk);
        }
        bulkInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
            @Override public void onTextChanged(CharSequence s,int a,int b,int c) {}
            @Override public void afterTextChanged(Editable s) {
                savedBulk = s.toString();
            }
        });
        bulkInput.setBackground(Ui.inputFieldStateful(pal, dp(14)));
        bulkInput.setHighlightColor(Ui.alpha(pal.accent, 90));
        noSquareFocus(bulkInput);
        bulkInput.setPaddingRelative(dp(14), dp(13), dp(14), dp(13));
        inputCard.addView(bulkInput);
        LinearLayout pasteBtn = actionButton(t("paste_numbers"), Ui.IconView.PASTE, false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                            CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(MainActivity.this);
                            String cleaned = t == null ? ""
                                    : Inputs.cleanBulkPaste(t.toString());
                            if (!cleaned.trim().isEmpty()) {
                                bulkInput.setText(cleaned);
                                bulkInput.setSelection(bulkInput.getText().length());
                                toast(t("pasted"));
                                return;
                            }
                        }
                        toast(t("clipboard_empty"));
                    }
                });
        LinearLayout.LayoutParams pasteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pasteLp.topMargin = dp(12);
        inputCard.addView(pasteBtn, pasteLp);
        final LinearLayout checkAllBtn = actionButton(t("check_all"), Ui.IconView.SEARCH, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { haptic(v); startBulk(); }
                });
        LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        checkLp.topMargin = dp(12);
        inputCard.addView(checkAllBtn, checkLp);
        bulkStopBtn = actionButton(t("stop"), Ui.IconView.CROSS, false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        bulkStopRequested = true;
                        if (bulkProgress != null) {
                            bulkProgress.setText(t("bulk_stopped"));
                        }
                    }
                });
        bulkStopBtn.setVisibility(bulkRunning ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        stopLp.topMargin = dp(12);
        inputCard.addView(bulkStopBtn, stopLp);
        bulkBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bulkBar.setMax(100);
        bulkBar.setProgress(0);
        bulkBar.getProgressDrawable().setColorFilter(pal.accent,
                android.graphics.PorterDuff.Mode.SRC_IN);
        bulkBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(14);
        inputCard.addView(bulkBar, barLp);
        bulkProgress = text("", 13.5f, pal.sub, false);
        bulkProgress.setPaddingRelative(dp(2), dp(8), dp(2), 0);
        inputCard.addView(bulkProgress);
        addCard(pageCol, inputCard, 16);

        bulkWatchAllWrap = new LinearLayout(this);
        bulkWatchAllWrap.setOrientation(LinearLayout.VERTICAL);
        pageCol.addView(bulkWatchAllWrap);
        bulkResults = new LinearLayout(this);
        bulkResults.setOrientation(LinearLayout.VERTICAL);
        pageCol.addView(bulkResults);
        setContentPage(scroll(pageCol), animate);
    }

    private void startBulk() {
        if (bulkRunning || bulkInput == null || tapDeduped("bulk")) return;
        String raw = bulkInput.getText().toString();
        if (Inputs.bulkTruncated(raw)) {
            toast(t("bulk_too_long_paste"));
            return;
        }
        List<String> numbers = new ArrayList<>();
        final List<String> tokens = new ArrayList<>();
        final List<String> invalidReasons = new ArrayList<>();
        final List<String> remainder = new ArrayList<>();
        java.util.Set<String> seenDigits = new java.util.HashSet<>();
        for (String line : raw.split("[\\n,;]+")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            for (String token : Inputs.splitNumbers(t)) {
                PhoneRules.Result v = PhoneRules.validate(token, selectedIso);
                if (v.ok) {
                    if (!seenDigits.add(v.digits)) continue;
                    if (numbers.size() >= 20) { remainder.add(token); continue; }
                    numbers.add(v.digits);
                    tokens.add("+" + v.digits);
                    invalidReasons.add(null);
                } else {
                    if (numbers.size() >= 20) { remainder.add(token); continue; }
                    numbers.add("");
                    tokens.add(token);
                    invalidReasons.add(token + " — " + validationReason(v));
                }
            }
        }
        if (numbers.isEmpty()) {
            toast(t("paste_one_number"));
            return;
        }
        final String waitingRemainder;
        if (!remainder.isEmpty()) {
            StringBuilder kept = new StringBuilder();
            for (String r : remainder) {
                if (kept.length() > 0) kept.append('\n');
                kept.append(r);
            }
            waitingRemainder = kept.toString();
            savedBulk = waitingRemainder;
            bulkInput.setText(savedBulk);
            toast(t("bulk_limit_remainder").replace("{n}",
                    String.valueOf(remainder.size())));
        } else {
            waitingRemainder = "";
        }
        if (!requireOnline()) {
            // Nothing runs offline; the full list stays in the box.
            savedBulk = Inputs.bulkRemainder(tokens, 0, waitingRemainder);
            bulkInput.setText(savedBulk);
            return;
        }
        bulkEntries.clear();
        refreshBulkWatchAll();
        hideKeyboard();
        bulkRunning = true;
        bulkStopRequested = false;
        if (bulkStopBtn != null) bulkStopBtn.setVisibility(View.VISIBLE);
        bulkResults.removeAllViews();
        bulkBar.setVisibility(View.VISIBLE);
        bulkBar.setProgress(0);
        final List<String> queue = numbers;
        final int total = queue.size();
        bulkProgress.setText(t("checking_of").replace("{done}", "0")
                .replace("{total}", String.valueOf(total)));
        announce(t("checking"));
        bulkNet.execute(new Runnable() {
            @Override public void run() {
                int done = 0;
                int stopFrom = -1;
                boolean stoppedOffline = false;
                boolean stoppedRate = false;
                for (int qi = 0; qi < queue.size(); qi++) {
                    if (bulkStopRequested
                            || Thread.currentThread().isInterrupted()) {
                        stopFrom = qi;
                        break;
                    }
                    if (!Report.online(MainActivity.this)) {
                        stopFrom = qi;
                        stoppedOffline = true;
                        break;
                    }
                    final String digits = queue.get(qi);
                    final String invalidReason = qi < invalidReasons.size()
                            ? invalidReasons.get(qi) : null;
                    if (digits.isEmpty()) {
                        done++;
                        final int d = done;
                        ui.post(new Runnable() {
                            @Override public void run() {
                                addBulkRow(null, invalidReason == null
                                        ? t("invalid_number")
                                        : invalidReason);
                                bulkBar.setProgress(d * 100 / total);
                                bulkProgress.setText(t("checking_of")
                                        .replace("{done}", String.valueOf(d))
                                        .replace("{total}", String.valueOf(total)));
                            }
                        });
                        continue;
                    }
                    try {
                        Checker.Result r = Checker.check(digits);
                        final Store.Entry entry = store.addResult(r);
                        TelegramSync.requestSyncDebounced(
                                MainActivity.this);
                        reportCheck(entry, "bulk");
                        done++;
                        final int d = done;
                        ui.post(new Runnable() {
                            @Override public void run() {
                                addBulkRow(entry, null);
                                maybeShowSaveError();
                                bulkBar.setProgress(d * 100 / total);
                                bulkProgress.setText(t("checking_of")
                                        .replace("{done}", String.valueOf(d))
                                        .replace("{total}", String.valueOf(total)));
                            }
                        });
                    } catch (final Checker.CheckException e) {
                        boolean offline = e.code == Checker.ERR_NETWORK
                                || !Report.online(MainActivity.this);
                        boolean rate = e.code == Checker.ERR_RATE_LIMITED;
                        if (offline || rate) {
                            // Current + every remaining number
                            // (invalid included) stay in the box.
                            stopFrom = qi;
                            stoppedOffline = offline;
                            stoppedRate = rate;
                            break;
                        }
                        done++;
                        final int d = done;
                        ui.post(new Runnable() {
                            @Override public void run() {
                                addBulkRow(null, "+" + digits + " — "
                                        + errorMessageWithDetail(e));
                                bulkBar.setProgress(d * 100 / total);
                                bulkProgress.setText(t("checking_of")
                                        .replace("{done}", String.valueOf(d))
                                        .replace("{total}", String.valueOf(total)));
                            }
                        });
                    } catch (RuntimeException re) {
                        done++;
                        final int d = done;
                        ui.post(new Runnable() {
                            @Override public void run() {
                                addBulkRow(null, "+" + digits + " — "
                                        + t("check_failed"));
                                if (bulkBar != null) {
                                    bulkBar.setProgress(d * 100 / total);
                                }
                            }
                        });
                    }
                    try { Thread.sleep(350); }
                    catch (InterruptedException ie) {
                        stopFrom = Math.min(queue.size(), done);
                        break;
                    }
                }
                final int fStopFrom = stopFrom;
                final boolean fOffline = stoppedOffline;
                final boolean fRate = stoppedRate;
                ui.post(new Runnable() {
                    @Override public void run() {
                        bulkRunning = false;
                        bulkStopRequested = false;
                        if (bulkStopBtn != null) {
                            bulkStopBtn.setVisibility(View.GONE);
                        }
                        updateGate();
                        if (fStopFrom >= 0) {
                            String existing = bulkInput == null ? ""
                                    : bulkInput.getText().toString().trim();
                            // Existing box holds only the waiting
                            // remainder unless the user typed more.
                            String extra = existing.equals(waitingRemainder)
                                    ? waitingRemainder : existing;
                            savedBulk = Inputs.bulkRemainder(
                                    tokens, fStopFrom, extra);
                            if (bulkInput != null) {
                                bulkInput.setText(savedBulk);
                            }
                            if (bulkProgress != null) {
                                bulkProgress.setText(fRate
                                        ? t("bulk_stopped_rate")
                                        : t("bulk_stopped"));
                            }
                            toast(fOffline ? t("no_connection")
                                    : t("bulk_stopped"));
                            announce(t("bulk_stopped"));
                        } else {
                            // Full success: clear the box so a rerun
                            // never duplicates the same checks. Any
                            // waiting remainder stays for the next run.
                            savedBulk = waitingRemainder;
                            if (bulkInput != null) {
                                bulkInput.setText(savedBulk);
                            }
                            if (bulkProgress != null) {
                                bulkProgress.setText(t("bulk_done"));
                            }
                            toast(t("bulk_done"));
                            announce(t("bulk_done"));
                        }
                    }
                });
            }
        });
    }

    /** Watch-all-banned button for bulk results, when it can act. */
    private void refreshBulkWatchAll() {
        if (bulkWatchAllWrap == null) return;
        bulkWatchAllWrap.removeAllViews();
        List<String[]> rows = new ArrayList<>();
        for (Store.Entry e : bulkEntries) {
            rows.add(new String[]{e.phone, e.status});
        }
        java.util.Set<String> watched = new java.util.HashSet<>();
        for (Store.WatchEntry w : store.watches()) {
            watched.add(w.phone.replaceAll("[^0-9]", ""));
        }
        int slots = Watch.MAX_WATCHES - store.watches().size();
        final int count = OfflineCache.watchAllCount(rows, watched, slots);
        if (count <= 0) return;
        LinearLayout btn = actionButton(
                t("watch_all_banned") + " (" + count + ")",
                Ui.IconView.BELL, true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        List<String[]> r2 = new ArrayList<>();
                        for (Store.Entry e : bulkEntries) {
                            r2.add(new String[]{e.phone, e.status});
                        }
                        java.util.Set<String> w2 =
                                new java.util.HashSet<>();
                        for (Store.WatchEntry w : store.watches()) {
                            w2.add(w.phone.replaceAll("[^0-9]", ""));
                        }
                        List<String> selection =
                                OfflineCache.watchAllSelection(r2, w2,
                                        Watch.MAX_WATCHES
                                                - store.watches().size());
                        int added = 0;
                        for (String digits : selection) {
                            for (Store.Entry e : bulkEntries) {
                                if (digits.equals(e.phone
                                        .replaceAll("[^0-9]", ""))) {
                                    if (store.addWatch(e) != null) added++;
                                    TelegramSync.requestSyncDebounced(MainActivity.this);
                                    break;
                                }
                            }
                        }
                        if (added > 0) {
                            Notify.ensureChannel(MainActivity.this);
                            Notify.scheduleNext(MainActivity.this);
                            requestNotificationPermissionIfNeeded();
                        }
                        toast(t("watching_count")
                                .replace("{n}", String.valueOf(added)));
                        refreshBulkWatchAll();
                    }
                });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        bulkWatchAllWrap.addView(btn, lp);
    }

    private void addBulkRow(Store.Entry entry, String errorText) {
        if (bulkResults == null) return;
        if (entry != null) {
            bulkEntries.add(entry);
            addCard(bulkResults, historyRow(entry), 10);
            refreshBulkWatchAll();
        } else {
            LinearLayout row = card();
            row.setPaddingRelative(dp(16), dp(14), dp(16), dp(14));
            row.addView(text(errorText, 14f, semRed(), false));
            noSquareFocus(row);
            addCard(bulkResults, row, 10);
        }
    }

    // ---------- Telegram login / sync ----------

    /** Sync state changed: toast errors, rebuild with fresh data. */
    private void onTelegramSyncChangedUi(String errorKind) {
        if (store == null || root == null) return;
        long lastSynced = TelegramSync.lastSyncedAt(this);
        if ("sync_failed".equals(errorKind)
                || "rate_limited".equals(errorKind)) {
            syncFailedUi = true;
            syncFailedAtSynced = lastSynced;
        }
        if ("connected".equals(errorKind)
                || "disconnected".equals(errorKind)
                || lastSynced > syncFailedAtSynced) {
            syncFailedUi = false;
        }
        if (TelegramSync.isSyncing()) {
            noteSyncStarted();
        } else {
            syncUiStartedAt = 0L;
            ui.removeCallbacks(syncWatchdog);
            syncWatchdogPosted = false;
        }
        if ("connected".equals(errorKind)) {
            toast(t("telegram_connected"));
        } else if ("disconnected".equals(errorKind)) {
            toast(t("telegram_disconnected"));
        } else if ("login_expired".equals(errorKind)) {
            toast(t("telegram_login_expired"));
        } else if ("connect_failed".equals(errorKind)) {
            toast(t("telegram_connect_failed"));
        } else if ("session_expired".equals(errorKind)) {
            toast(t("telegram_session_expired"));
        } else if ("rate_limited".equals(errorKind)
                || "sync_failed".equals(errorKind)) {
            toast(t("sync_failed"));
        }
        lang = resolveLanguage();
        pal = Ui.theme(resolvedThemeIndex());
        CheckWidget.refreshAll(this);
        if (splash != null || updateOverlay != null
                || whatsNewOverlay != null || checking || bulkRunning
                || page == PAGE_BULK) {
            return;
        }
        // A sync merely starting changes no data yet: only the
        // Profile card shows it. Rebuilding every other page
        // here is what made Home/History/Settings jump, lose
        // scroll and drop the number being typed. The finish
        // event rebuilds with the landed data, scroll kept.
        boolean syncStartedOnly = errorKind == null
                && TelegramSync.isSyncing();
        if (syncStartedOnly && !(page == PAGE_TABS
                && tab == TAB_PROFILE)) {
            return;
        }
        if (page == PAGE_TABS && tab == TAB_HOME
                && phoneInput != null) {
            savedPhone = phoneInput.getText().toString();
        }
        rebuildAll();
    }

    /** Start the sync clock/watchdog once, whoever sees it first
     *  (listener, manual tap, or opening Profile mid-sync), so
     *  a Syncing label can never spin forever unnoticed. */
    private void noteSyncStarted() {
        if (syncUiStartedAt == 0L) {
            syncUiStartedAt = System.currentTimeMillis();
        }
        if (!syncWatchdogPosted) {
            syncWatchdogPosted = true;
            ui.postDelayed(syncWatchdog, 50000L);
        }
    }

    /** Syncing for so long it must be shown as retryable. */
    private boolean syncUiStale() {
        return TelegramSync.isSyncing() && syncUiStartedAt > 0L
                && System.currentTimeMillis() - syncUiStartedAt
                        > 45000L;
    }

    /** Round Telegram avatar photo, or an initial-letter disc. */
    private View telegramAvatar(int sizeDp,
                                TelegramSync.ProfileInfo info) {
        byte[] photo = info == null ? null
                : SyncCore.decodePhotoDataUri(info.photoDataUri,
                        16 * 1024);
        if (photo != null) {
            Bitmap bitmap = BitmapFactory.decodeByteArray(
                    photo, 0, photo.length);
            if (bitmap != null) {
                ImageView image = new ImageView(this);
                image.setImageBitmap(bitmap);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setClipToOutline(true);
                image.setOutlineProvider(
                        new android.view.ViewOutlineProvider() {
                            @Override public void getOutline(View view,
                                    android.graphics.Outline outline) {
                                outline.setOval(0, 0, view.getWidth(),
                                        view.getHeight());
                            }
                        });
                image.setContentDescription(info.name);
                return image;
            }
        }
        String name = info == null ? "" : info.name;
        if (name.isEmpty() && info != null) name = info.telegramName;
        TextView initial = text(name.isEmpty() ? "T"
                : name.substring(0, 1).toUpperCase(BanData.localeFor(lang)),
                sizeDp * 0.42f, pal.onAccent, true);
        initial.setGravity(Gravity.CENTER);
        GradientDrawable disc = new GradientDrawable();
        disc.setColor(pal.accent);
        disc.setShape(GradientDrawable.OVAL);
        initial.setBackground(disc);
        initial.setContentDescription(name);
        return initial;
    }

    private LinearLayout telegramButton(String label, int icon,
                                        boolean primary,
                                        View.OnClickListener onClick) {
        LinearLayout button = actionButton(label, icon, primary, onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        button.setLayoutParams(lp);
        return button;
    }

    /** Continue with Telegram / waiting / connected card (Profile). */
    private LinearLayout buildTelegramCard() {
        LinearLayout cardView = card();
        cardView.addView(sectionTitle(
                "Telegram".toUpperCase(BanData.localeFor(lang))));
        int state = TelegramSync.state(this);
        if (state == TelegramSync.CONNECTED) {
            // The profile itself is the card above; this card is
            // only the connection: status, last synced, retry.
            if (TelegramSync.isSyncing()) noteSyncStarted();
            boolean stale = syncUiStale();
            boolean syncingNow = TelegramSync.isSyncing() && !stale;
            long lastSynced = TelegramSync.lastSyncedAt(this);
            boolean persistedFailed =
                    TelegramSync.syncStatus(this)
                            == TelegramSync.SYNC_FAILED;
            boolean failedUi = syncFailedUi || persistedFailed;
            boolean syncDone = !syncingNow && !stale
                    && !failedUi && lastSynced > 0
                    && TelegramSync.syncStatus(this)
                            == TelegramSync.SYNC_FINISHED;
            LinearLayout statusRow = new LinearLayout(this);
            statusRow.setOrientation(LinearLayout.HORIZONTAL);
            statusRow.setGravity(Gravity.CENTER_VERTICAL);
            statusRow.setPaddingRelative(0, dp(12), 0, 0);
            if (syncingNow) {
                // A real spinner while syncing, not a still dot
                // that looks frozen.
                ProgressBar spinner = new ProgressBar(this);
                spinner.setIndeterminate(true);
                spinner.getIndeterminateDrawable().setColorFilter(
                        pal.accent,
                        android.graphics.PorterDuff.Mode.SRC_IN);
                statusRow.addView(spinner,
                        new LinearLayout.LayoutParams(dp(22), dp(22)));
            } else {
                View statusDot = new View(this);
                GradientDrawable statusBg = new GradientDrawable();
                statusBg.setShape(GradientDrawable.OVAL);
                // Amber = taking too long / needs attention,
                // red = failed, green = connected and synced.
                statusBg.setColor(stale ? semAmber()
                        : failedUi ? semRed() : semGreen());
                statusDot.setBackground(statusBg);
                LinearLayout.LayoutParams dotLp =
                        new LinearLayout.LayoutParams(dp(11), dp(11));
                dotLp.setMarginStart(dp(5));
                dotLp.setMarginEnd(dp(6));
                statusRow.addView(statusDot, dotLp);
            }
            LinearLayout statusTitles = new LinearLayout(this);
            statusTitles.setOrientation(LinearLayout.VERTICAL);
            statusTitles.setMinimumWidth(0);
            statusTitles.setPaddingRelative(dp(10), 0, 0, 0);
            statusTitles.addView(wrapTwo(text(
                    syncingNow || stale ? t("syncing")
                            : failedUi ? t("sync_failed")
                            : syncDone ? t("sync_done")
                            : t("telegram_connected"),
                    15f, pal.text, true)));
            statusTitles.addView(wrapTwo(text(lastSynced > 0
                    ? t("last_synced").replace("{time}",
                            fmtDateTime(lastSynced))
                    : t("not_synced_yet"),
                    12.5f, pal.sub, false)));
            statusRow.addView(statusTitles, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            cardView.addView(statusRow);
            LinearLayout syncBtn = telegramButton(
                    syncingNow ? t("syncing")
                            : stale || failedUi ? t("retry")
                            : t("sync_now"),
                    Ui.IconView.REFRESH, true,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            if (!requireOnline()) return;
                            syncFailedUi = false;
                            syncUiStartedAt =
                                    System.currentTimeMillis();
                            noteSyncStarted();
                            TelegramSync.requestSync(
                                    MainActivity.this, true, true);
                            captureScrollState();
                            showTab(TAB_PROFILE, false);
                        }
                    });
            if (syncingNow) {
                syncBtn.setAlpha(0.6f);
                syncBtn.setClickable(false);
                syncBtn.setFocusable(false);
                syncBtn.setEnabled(false);
            }
            cardView.addView(syncBtn);
            cardView.addView(telegramButton(t("disconnect"),
                    Ui.IconView.CROSS, false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            confirmDisconnectTelegram();
                        }
                    }));
        } else if (state == TelegramSync.PENDING) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPaddingRelative(0, dp(14), 0, 0);
            ProgressBar spinner = new ProgressBar(this);
            spinner.setIndeterminate(true);
            spinner.getIndeterminateDrawable().setColorFilter(
                    pal.accent, android.graphics.PorterDuff.Mode.SRC_IN);
            row.addView(spinner,
                    new LinearLayout.LayoutParams(dp(28), dp(28)));
            LinearLayout titles = new LinearLayout(this);
            titles.setOrientation(LinearLayout.VERTICAL);
            titles.setPaddingRelative(dp(14), 0, 0, 0);
            titles.addView(text(t("telegram_waiting"),
                    16f, pal.text, true));
            titles.addView(text(t("telegram_waiting_sub"),
                    13.5f, pal.sub, false));
            row.addView(titles, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            cardView.addView(row);
            cardView.addView(telegramButton(t("cancel"),
                    Ui.IconView.CROSS, false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            TelegramSync.cancelLogin(
                                    MainActivity.this);
                            rebuildAll();
                        }
                    }));
        } else {
            TextView sub = text(t("telegram_sync_sub"),
                    14f, pal.sub, false);
            sub.setPaddingRelative(0, dp(10), 0, 0);
            cardView.addView(sub);
            cardView.addView(telegramButton(t("continue_telegram"),
                    Ui.IconView.PLANE, true,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            if (!requireOnline()) return;
                            showTelegramLogin();
                        }
                    }));
        }
        return cardView;
    }

    /**
     * Continue with Telegram: the login widget runs in an in-app
     * WebView on a blank page at the trusted check origin (the
     * check website itself never loads in the app) and only its
     * id_token reaches TelegramSync, which sends app_widget_login
     * and polls for the synced snapshot. No bot chat is opened.
     */
    private void showTelegramLogin() {
        if (telegramLoginDialog != null
                && telegramLoginDialog.isShowing()) {
            return;
        }
        telegramLoginDialog = new TelegramLoginDialog(this, pal,
                t("continue_telegram"), t("telegram_waiting"),
                t("cancel"), t("retry"), lang,
                new TelegramLoginDialog.Callback() {
                    @Override public void onIdToken(String idToken) {
                        if (TelegramSync.startWidgetLogin(
                                MainActivity.this, idToken)) {
                            // Pending card (spinner + Cancel) in the
                            // same tap; the listener rebuilds again
                            // when the snapshot lands.
                            rebuildAll();
                        } else {
                            toast(t("telegram_connect_failed"));
                        }
                    }

                    @Override public void onError() {
                        toast(t("telegram_connect_failed"));
                    }
                });
        telegramLoginDialog.show();
    }

    private void confirmDisconnectTelegram() {
        showRoundedDialog(new android.app.AlertDialog.Builder(this)
                .setTitle(t("disconnect"))
                .setMessage(t("disconnect_confirm"))
                .setNegativeButton(t("cancel"), null)
                .setPositiveButton(t("disconnect"),
                        new android.content.DialogInterface
                                .OnClickListener() {
                            @Override public void onClick(
                                    android.content.DialogInterface d,
                                    int which) {
                                // Clears synced data and restores
                                // local data immediately; rebuild
                                // in the same tap, no refresh.
                                TelegramSync.disconnect(
                                        MainActivity.this);
                                syncFailedUi = false;
                                syncUiStartedAt = 0L;
                                ui.removeCallbacks(syncWatchdog);
                                syncWatchdogPosted = false;
                                lang = resolveLanguage();
                                pal = Ui.theme(resolvedThemeIndex());
                                CheckWidget.refreshAll(
                                        MainActivity.this);
                                rebuildAll();
                            }
                        }));
    }

    // ---------- Profile ----------
    /** Edit the in-app Name (not the Telegram username). While
     *  Telegram is connected its name overrides this for display. */
    private void showEditNameDialog() {
        final EditText nameInput = input(t("enter_name"),
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        nameInput.setFilters(new InputFilter[]{nameFilter()});
        nameInput.setText(store.username());
        nameInput.setSelection(nameInput.getText().length());
        nameInput.setContentDescription(t("name_label"));
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPaddingRelative(dp(20), dp(8), dp(20), 0);
        TextView label = text(t("name_label"), 13f, pal.sub, true);
        label.setPaddingRelative(dp(2), 0, dp(2), dp(8));
        wrap.addView(label);
        wrap.addView(nameInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView range = text(t("enter_name_range")
                .replace("{n}", "75"), 12f, pal.sub, false);
        range.setPaddingRelative(dp(2), dp(8), dp(2), 0);
        wrap.addView(range);
        showRoundedDialog(new android.app.AlertDialog.Builder(this)
                .setTitle(t("name_label"))
                .setView(wrap)
                .setNegativeButton(t("cancel"), null)
                .setPositiveButton(t("save_profile"),
                        new android.content.DialogInterface
                                .OnClickListener() {
                            @Override public void onClick(
                                    android.content.DialogInterface d,
                                    int which) {
                                String cleaned = Inputs.cleanName(
                                        nameInput.getText()
                                                .toString());
                                if (cleaned.isEmpty()
                                        || cleaned.length() > 75) {
                                    toast(t("enter_name_range")
                                            .replace("{n}", "75"));
                                    return;
                                }
                                store.setUsername(cleaned);
                                toast(t("profile_saved"));
                                captureScrollState();
                                showTab(TAB_PROFILE, false);
                            }
                        }));
        nameInput.requestFocus();
    }

    private View buildProfilePage() {
        LinearLayout pageCol = column(18);
        addPageTitle(pageCol, t("profile"), t("profile_sub"));

        // The one profile: Telegram photo/name/handle/ID when
        // connected, otherwise the brand logo and saved name.
        // Tapping it edits the in-app Name; the Telegram name
        // overrides it for display while connected.
        TelegramSync.ProfileInfo telegramInfo =
                TelegramSync.profile(this);
        LinearLayout profileCard = card();
        profileCard.setBackground(Ui.heroCard(pal, dp(22)));
        LinearLayout profileRow = new LinearLayout(this);
        profileRow.setOrientation(LinearLayout.HORIZONTAL);
        profileRow.setGravity(Gravity.CENTER_VERTICAL);
        if (telegramInfo != null) {
            profileRow.addView(telegramAvatar(64, telegramInfo),
                    new LinearLayout.LayoutParams(dp(64), dp(64)));
        } else {
            Ui.LogoView profileImg = brandLogoView();
            profileImg.setContentDescription(PLAIN_NAME);
            profileRow.addView(profileImg,
                    new LinearLayout.LayoutParams(dp(64), dp(64)));
        }
        LinearLayout profileTitles = new LinearLayout(this);
        profileTitles.setOrientation(LinearLayout.VERTICAL);
        profileTitles.setPaddingRelative(dp(14), 0, 0, 0);
        String displayName = telegramInfo != null
                && !telegramInfo.telegramName.isEmpty()
                ? telegramInfo.telegramName
                : telegramInfo != null
                        && !telegramInfo.name.isEmpty()
                        ? telegramInfo.name
                        : Inputs.displayName(store.username());
        profileTitles.setMinimumWidth(0);
        profileTitles.addView(wrapTwo(text(
                displayName.isEmpty() ? t("your_name") : displayName,
                18f, pal.text, true)));
        if (telegramInfo != null
                && !telegramInfo.username.isEmpty()) {
            profileTitles.addView(oneLine(text(
                    "@" + telegramInfo.username,
                    13.5f, pal.accent, true)));
        }
        if (telegramInfo != null
                && !telegramInfo.telegramId.isEmpty()) {
            profileTitles.addView(oneLine(text(t("telegram_id") + " "
                    + telegramInfo.telegramId, 12.5f, pal.sub, false)));
        }
        profileTitles.addView(wrapTwo(text(t("member_since") + " "
                + fmtDate(store.memberSince()), 12.5f, pal.sub, false)));
        String inAppName = Inputs.displayName(store.username());
        profileTitles.addView(oneLine(text(t("name_label") + ": "
                + (inAppName.isEmpty() ? t("your_name") : inAppName),
                12.5f, pal.sub, false)));
        profileRow.addView(profileTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Ui.IconView editIcon = new Ui.IconView(this,
                Ui.IconView.CHEVRON, pal.sub);
        editIcon.setAnimatedIcons(animationsOn());
        profileRow.addView(editIcon,
                new LinearLayout.LayoutParams(dp(22), dp(22)));
        profileCard.addView(profileRow);
        profileCard.setClickable(true);
        profileCard.setFocusable(true);
        profileCard.setContentDescription(t("name_label"));
        pressable(profileCard);
        profileCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v); showEditNameDialog();
            }
        });
        addCard(pageCol, profileCard, 14);
        addCard(pageCol, buildTelegramCard(), 12);

        int[] counts = TelegramSync.mergedCounts(this, store);
        addStatRow(pageCol, counts, true);

        // Exact stats: donut + bars
        LinearLayout statsCard = card();
        statsCard.addView(sectionTitle(t("your_stats").toUpperCase(BanData.localeFor(lang))));
        addBreakdown(statsCard, counts);
        makeCollapsible(statsCard, t("stats_label"));
        addCard(pageCol, statsCard, 14);

        LinearLayout infoCard = card();
        infoCard.addView(sectionTitle(t("your_activity").toUpperCase(BanData.localeFor(lang))));
        addDetailRow(infoCard, t("checks_today"), fmtCount(counts[4]));
        addDetailRow(infoCard, t("checks_this_week"), fmtCount(counts[5]));
        addDetailRow(infoCard, t("watching"),
                fmtCount(store.watches().size()));
        addDetailRow(infoCard, t("favorites"), fmtCount(store.favorites().size()));
        // The Default country setting itself, never the country
        // of the last number checked.
        String[] def = Countries.byIso(defaultCountryIso());
        addDetailRow(infoCard, t("default_country"), def[3] + "  " + def[1] + " (+" + def[2] + ")");
        makeCollapsible(infoCard, t("your_activity"));
        addCard(pageCol, infoCard, 14);
        LinearLayout watchBtn = actionButton(t("open_watchlist"), Ui.IconView.EYE, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { haptic(v); showWatchPage(true); }
                });
        LinearLayout.LayoutParams watchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        watchLp.topMargin = dp(14);
        pageCol.addView(watchBtn, watchLp);
        return scrollRefresh(pageCol, "profile");
    }

    private LinearLayout legendRow(String label, int value, int total, int color) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPaddingRelative(0, dp(6), 0, dp(6));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(color);
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dotLp.topMargin = dp(5);
        dotLp.setMarginEnd(dp(8));
        top.addView(dot, dotLp);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView legendLabel = wrapTwo(text(label, 13.5f,
                pal.sub, false));
        LinearLayout.LayoutParams labelLp =
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelLp.setMarginEnd(dp(10));
        top.addView(legendLabel, labelLp);
        TextView legendValue = fitOneLine(text(
                String.valueOf(value), 14.5f, color, true), 11, 15);
        top.addView(legendValue);
        countUp(legendValue, value);
        col.addView(top);
        LinearLayout barBg = new LinearLayout(this);
        barBg.setOrientation(LinearLayout.HORIZONTAL);
        barBg.setBackground(Ui.progressTrack(pal, dp(5)));
        float frac = total <= 0 ? 0f : Math.min(1f, value / (float) total);
        View fill = new View(this);
        fill.setBackground(Ui.progressFill(color, dp(5)));
        barBg.addView(fill, new LinearLayout.LayoutParams(0, dp(7), Math.max(0.001f, frac)));
        View rest = new View(this);
        barBg.addView(rest, new LinearLayout.LayoutParams(0, dp(7), Math.max(0.001f, 1f - frac)));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(6);
        col.addView(barBg, barLp);
        return col;
    }

    // ---------- Settings ----------
    private View buildSettingsPage() {
        LinearLayout pageCol = column(18);
        addPageTitle(pageCol, t("settings"),
                t("customize_sub").replace("{brand}", BRAND));

        // Appearance: one small Auto / Light / Dark row, then
        // language, Telegram-style in a single list card.
        LinearLayout appearanceCard = card();
        appearanceCard.addView(sectionTitle(
                t("app_theme").toUpperCase(BanData.localeFor(lang))));
        LinearLayout themeSeg = new LinearLayout(this);
        themeSeg.setOrientation(LinearLayout.HORIZONTAL);
        themeSeg.setBackground(Ui.segmentedTrack(pal, dp(14)));
        themeSeg.setPaddingRelative(dp(3), dp(3), dp(3), dp(3));
        int[] themeValues = {Ui.THEME_AUTO, Ui.THEME_LIGHT,
                Ui.THEME_DARK};
        String[] themeLabels = {t("auto_theme"), t("theme_light"),
                t("theme_dark")};
        for (int i = 0; i < themeValues.length; i++) {
            final int value = themeValues[i];
            boolean selected = store.theme() == value;
            LinearLayout seg = new LinearLayout(this);
            seg.setOrientation(LinearLayout.HORIZONTAL);
            seg.setGravity(Gravity.CENTER);
            seg.setPaddingRelative(dp(4), dp(9), dp(4), dp(9));
            seg.setMinimumHeight(dp(48));
            seg.setBackground(Ui.segmentedItem(pal, selected, dp(11)));
            // Standard icons: half-circle Auto, sun Light,
            // moon Dark.
            Ui.IconView themeIcon = new Ui.IconView(this,
                    value == Ui.THEME_AUTO ? Ui.IconView.AUTO
                            : value == Ui.THEME_LIGHT
                                    ? Ui.IconView.SUN
                                    : Ui.IconView.MOON,
                    selected ? pal.onAccent : pal.sub);
            themeIcon.setAnimatedIcons(animationsOn());
            LinearLayout.LayoutParams iconLp =
                    new LinearLayout.LayoutParams(dp(19), dp(19));
            iconLp.setMarginEnd(dp(6));
            seg.addView(themeIcon, iconLp);
            TextView segLabel = fitOneLine(text(themeLabels[i],
                    13.5f, selected ? pal.onAccent : pal.sub,
                    selected), 10, 14);
            segLabel.setGravity(Gravity.CENTER);
            seg.addView(segLabel, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            seg.setClickable(true);
            seg.setFocusable(true);
            seg.setSelected(selected);
            seg.setContentDescription(t("app_theme") + " · "
                    + themeLabels[i]
                    + (selected ? " · " + t("selected_label") : ""));
            pressable(seg);
            seg.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    haptic(v);
                    store.setTheme(value);
                    TelegramSync.requestSyncDebounced(
                            MainActivity.this);
                    CheckWidget.refreshAll(MainActivity.this);
                    rebuildAll();
                }
            });
            themeSeg.addView(seg, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        LinearLayout.LayoutParams themeSegLp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        themeSegLp.topMargin = dp(12);
        appearanceCard.addView(themeSeg, themeSegLp);
        if (store.theme() == Ui.THEME_AUTO) {
            TextView autoDesc = text(t("auto_theme_desc"),
                    12.5f, pal.sub, false);
            autoDesc.setPaddingRelative(dp(2), dp(8), dp(2), 0);
            appearanceCard.addView(autoDesc);
        }
        LinearLayout.LayoutParams langDividerLp = dividerLp();
        langDividerLp.topMargin = dp(10);
        appearanceCard.addView(rowDivider(), langDividerLp);
        appearanceCard.addView(navRow(Ui.IconView.GLOBE,
                t("language"), I18n.name(lang),
                Ui.chartColor(pal, 9),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        showLanguagePicker();
                    }
                }));
        addCard(pageCol, appearanceCard, 14);

        // Preferences
        LinearLayout prefCard = card();
        prefCard.addView(sectionTitle(t("preferences").toUpperCase(BanData.localeFor(lang))));
        prefCard.addView(toggleRow(Ui.IconView.EYE, semViolet(),
                t("animations"), t("animations_sub"),
                store.animations(), new ToggleListener() {
                    @Override public void onToggle(boolean on) {
                        store.setAnimations(on);
                    }
                }));
        prefCard.addView(rowDivider(), dividerLp());
        prefCard.addView(toggleRow(Ui.IconView.SPARKLE,
                Ui.chartColor(pal, 4), t("sound"), t("sound_sub"),
                store.sound(), new ToggleListener() {
                    @Override public void onToggle(boolean on) { store.setSound(on); }
                }));
        prefCard.addView(rowDivider(), dividerLp());
        prefCard.addView(toggleRow(Ui.IconView.STAR, semGold(),
                t("haptic_feedback"), t("haptics_sub"),
                store.haptics(), new ToggleListener() {
                    @Override public void onToggle(boolean on) { store.setHaptics(on); }
                }));
        prefCard.addView(rowDivider(), dividerLp());
        prefCard.addView(toggleRow(Ui.IconView.BELL, semGreen(),
                t("unban_notifications"),
                notificationsReady() ? t("unban_alerts_sub")
                        : t("allow_notifications_sub"),
                notificationsReady(), new ToggleListener() {
                    @Override public void onToggle(boolean on) {
                        store.setNotifications(on);
                        TelegramSync.requestSyncDebounced(MainActivity.this);
                        if (on) {
                            Notify.ensureChannel(MainActivity.this);
                            requestNotificationPermissionIfNeeded();
                            runDueWatchesOnOpen();
                        }
                        Notify.scheduleNext(MainActivity.this);
                    }
                }));
        prefCard.addView(rowDivider(), dividerLp());
        prefCard.addView(toggleRow(Ui.IconView.PHONE,
                Ui.chartColor(pal, 7),
                t("notification_vibration"),
                notificationsReady()
                        ? t("vibration_sub")
                        : t("allow_notifications_sub"),
                store.notifVibration(),
                new ToggleListener() {
                    @Override public void onToggle(boolean on) {
                        store.setNotifVibration(on);
                        Notify.ensureChannel(MainActivity.this);
                    }
                }));
        prefCard.addView(rowDivider(), dividerLp());
        prefCard.addView(toggleRow(Ui.IconView.SAVE, pal.accent,
                t("save_results"),
                t("save_results_sub"),
                store.saveResults(), new ToggleListener() {
                    @Override public void onToggle(boolean on) {
                        store.setSaveResults(on);
                        TelegramSync.requestSyncDebounced(
                                MainActivity.this);
                    }
                }));
        int pendingAlerts = 0;
        for (Store.WatchEntry w : store.allWatches()) {
            if (w.pendingAlert) pendingAlerts++;
        }
        if (pendingAlerts > 0) {
            TextView pending = text(t("pending_alerts")
                    .replace("{n}", String.valueOf(pendingAlerts)),
                    13.5f, pal.accent, true);
            pending.setPaddingRelative(dp(2), dp(10), dp(2), 0);
            pending.setTextColor(semAmber());
            prefCard.addView(pending);
        }
        int wc = store.watches().size();
        prefCard.addView(rowDivider(), dividerLp());
        prefCard.addView(navRow(Ui.IconView.EYE, t("watchlist"),
                wc == 0 ? t("no_numbers_watched")
                        : t("numbers_being_watched").replace("{n}",
                                wc == 1 ? t("number_count_one")
                                        : t("numbers_count").replace(
                                                "{n}",
                                                String.valueOf(wc))),
                semViolet(),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        showWatchPage(true);
                    }
                }));
        if (!TelegramSync.mergedHistory(this, store).isEmpty()) {
            prefCard.addView(rowDivider(), dividerLp());
            prefCard.addView(navRow(Ui.IconView.DOWNLOAD,
                    t("export_history"), t("export_history_sub"),
                    Ui.chartColor(pal, 7),
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            shareHistoryCsvAsync();
                        }
                    }));
        }
        prefCard.addView(rowDivider(), dividerLp());
        // The Default country setting itself; checking foreign
        // numbers never changes what is shown here.
        String[] def = Countries.byIso(defaultCountryIso());
        prefCard.addView(navRow(Ui.IconView.GLOBE,
                t("default_country"),
                def[3] + "  " + def[1] + " (+" + def[2] + ")",
                semGreen(),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        showCountryPicker(true);
                    }
                }));
        TextView bgTip = text(t("background_tip")
                .replace("{brand}", BRAND),
                12.5f, pal.sub, false);
        bgTip.setPaddingRelative(0, dp(10), 0, dp(2));
        prefCard.addView(bgTip);
        addCard(pageCol, prefCard, 12);

        // Links: Website, Mini App, bot, channel, Privacy Policy.
        LinearLayout linksCard = card();
        linksCard.setPaddingRelative(dp(18), dp(14), dp(18), dp(6));
        linksCard.addView(sectionTitle(
                t("links").toUpperCase(BanData.localeFor(lang))));
        linksCard.addView(linkRow(Ui.IconView.GLOBE,
                t("website_label"), "check.venomtechwrld.name.ng",
                Ui.chartColor(pal, 7), WEBSITE_URL));
        linksCard.addView(rowDivider(), dividerLp());
        linksCard.addView(linkRow(Ui.IconView.PLANE,
                t("miniapp_label"), "t.me/venom_mod_bot/check",
                semViolet(), MINI_APP_URL));
        linksCard.addView(rowDivider(), dividerLp());
        linksCard.addView(linkRow(Ui.IconView.PLANE,
                t("telegram_bot"), "@venom_mod_bot",
                pal.accent, Secrets.botUrl()));
        linksCard.addView(rowDivider(), dividerLp());
        linksCard.addView(linkRow(Ui.IconView.USERS,
                t("telegram_channel"), "@number_venom",
                semAmber(), Secrets.channelUrl()));
        linksCard.addView(rowDivider(), dividerLp());
        linksCard.addView(navRow(Ui.IconView.SHIELD,
                t("privacy_policy"), PLAIN_NAME,
                Ui.chartColor(pal, 9),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        showPrivacyPage(true);
                    }
                }));
        addCard(pageCol, linksCard, 12);

        // About
        LinearLayout aboutCard = card();
        aboutCard.addView(sectionTitle(t("about").toUpperCase(BanData.localeFor(lang))));
        LinearLayout aboutHead = new LinearLayout(this);
        aboutHead.setOrientation(LinearLayout.HORIZONTAL);
        aboutHead.setGravity(Gravity.CENTER_VERTICAL);
        aboutHead.setPaddingRelative(0, dp(12), 0, dp(4));
        Ui.LogoView aboutLogo = brandLogoView();
        aboutLogo.setContentDescription(PLAIN_NAME);
        aboutHead.addView(aboutLogo,
                new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout aboutTitles = new LinearLayout(this);
        aboutTitles.setOrientation(LinearLayout.VERTICAL);
        aboutTitles.setPaddingRelative(dp(12), 0, 0, 0);
        aboutTitles.setMinimumWidth(0);
        aboutTitles.addView(fitOneLine(text(BRAND, 15f, pal.text,
                true), 11, 15));
        aboutTitles.addView(wrapTwo(text(t("version_main")
                .replace("{version}", currentVersionName()),
                12.5f, pal.sub, false)));
        aboutHead.addView(aboutTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        aboutCard.addView(aboutHead);
        TextView aboutText = text(t("about_text"), 14f, pal.sub, false);
        aboutText.setPaddingRelative(0, dp(8), 0, dp(4));
        aboutCard.addView(aboutText);
        aboutCard.addView(updateRow());
        aboutCard.addView(rowDivider(), dividerLp());
        aboutCard.addView(whatsNewRow());
        addCard(pageCol, aboutCard, 12);

        TextView footer = text(BRAND + " · " + t("version_label").replace("{version}", currentVersionName()), 12f, pal.sub, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPaddingRelative(dp(8), dp(16), dp(8), dp(6));
        pageCol.addView(footer);
        return scroll(pageCol);
    }

    /** Privacy Policy: a normal in-app page from Settings. */
    private void showPrivacyPage(boolean animate) {
        page = PAGE_PRIVACY;
        LinearLayout pageCol = column(18);
        LinearLayout backRow = new LinearLayout(this);
        backRow.setOrientation(LinearLayout.HORIZONTAL);
        backRow.setGravity(Gravity.CENTER_VERTICAL);
        backRow.setClickable(true);
        backRow.setFocusable(true);
        backRow.setMinimumHeight(dp(48));
        backRow.setContentDescription(t("back"));
        pressable(backRow);
        backRow.setPaddingRelative(0, dp(2), dp(12), dp(6));
        backRow.addView(new Ui.IconView(this, Ui.IconView.BACK,
                pal.accent),
                new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView backLabel = text(t("back"), 15f, pal.accent, true);
        backLabel.setPaddingRelative(dp(4), 0, 0, 0);
        backRow.addView(backLabel);
        backRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                showTab(TAB_SETTINGS, true);
            }
        });
        pageCol.addView(backRow);
        addPageTitle(pageCol, t("privacy_policy"), BRAND);
        LinearLayout privacyCard = card();
        String[] paragraphs = {t("privacy_text"),
                t("privacy_body_sync"),
                t("privacy_body_disconnect"),
                t("privacy_body_control")};
        for (int i = 0; i < paragraphs.length; i++) {
            TextView paragraph = text(paragraphs[i], 14.5f,
                    pal.text, false);
            paragraph.setLineSpacing(dp(3), 1f);
            if (i > 0) {
                paragraph.setPaddingRelative(0, dp(14), 0, 0);
            }
            privacyCard.addView(paragraph);
        }
        addCard(pageCol, privacyCard, 14);
        LinearLayout linksCard = card();
        linksCard.setPaddingRelative(dp(18), dp(14), dp(18), dp(6));
        linksCard.addView(sectionTitle(
                t("links").toUpperCase(BanData.localeFor(lang))));
        linksCard.addView(linkRow(Ui.IconView.GLOBE,
                t("website_label"), "check.venomtechwrld.name.ng",
                Ui.chartColor(pal, 7), WEBSITE_URL));
        linksCard.addView(rowDivider(), dividerLp());
        linksCard.addView(linkRow(Ui.IconView.PLANE,
                t("miniapp_label"), "t.me/venom_mod_bot/check",
                semViolet(), MINI_APP_URL));
        addCard(pageCol, linksCard, 12);
        setContentPage(scroll(pageCol), animate);
        announce(t("privacy_policy"));
    }

    interface ToggleListener { void onToggle(boolean on); }

    private LinearLayout toggleRow(int icon, int color, String label,
                                   String subLabel, boolean initial,
                                   final ToggleListener listener) {
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(2), dp(10), dp(2), dp(10));
        row.setBackground(Ui.listRow(pal, dp(14)));
        LinearLayout.LayoutParams badgeLp =
                new LinearLayout.LayoutParams(dp(36), dp(36));
        badgeLp.setMarginEnd(dp(12));
        row.addView(iconBadge(icon, color, 36), badgeLp);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setMinimumWidth(0);
        titles.addView(wrapTwo(text(label, 15.5f, pal.text, false)));
        titles.addView(wrapTwo(text(subLabel, 13f, pal.sub, false)));
        LinearLayout.LayoutParams titlesLp =
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titlesLp.setMarginEnd(dp(12));
        row.addView(titles, titlesLp);
        final Switch sw = new Switch(this);
        sw.setChecked(initial);
        Ui.styleSwitch(sw, pal);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                haptic(b);
                row.setSelected(on);
                listener.onToggle(on);
            }
        });
        sw.setContentDescription(label);
        sw.setMinimumHeight(dp(48));
        sw.setMinimumWidth(dp(56));
        noSquareFocus(sw);
        row.addView(sw);
        row.setClickable(true);
        row.setFocusable(true);
        row.setSelected(initial);
        row.setMinimumHeight(dp(64));
        row.setContentDescription(label + " · " + subLabel);
        pressable(row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.setChecked(!sw.isChecked()); }
        });
        return row;
    }

    // ---------- In-app updater ----------

    int currentVersionCode() {
        try {
            android.content.pm.PackageInfo info =
                    getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28
                    ? (int) info.getLongVersionCode() : info.versionCode;
        } catch (Exception e) {
            return 19;
        }
    }

    String currentVersionName() {
        try {
            String name = getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
            return name == null ? "5.5.2" : name;
        } catch (Exception e) {
            return "5.5.2";
        }
    }

    private LinearLayout updateRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(2), dp(10), dp(2), dp(10));
        row.setBackground(Ui.listRow(pal, dp(14)));
        row.setClickable(true);
        LinearLayout.LayoutParams badgeLp =
                new LinearLayout.LayoutParams(dp(36), dp(36));
        badgeLp.setMarginEnd(dp(12));
        row.addView(iconBadge(Ui.IconView.REFRESH, pal.accent, 36),
                badgeLp);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setMinimumWidth(0);
        boolean pending = store.pendingUpdateVersion() > currentVersionCode();
        boolean ready = store.readyUpdateVersion() > currentVersionCode();
        titles.addView(wrapTwo(text(t("check_updates"), 15f, pal.text, false)));
        String sub;
        if (updateAutoDownloading) {
            sub = t("downloading_update").replace("{percent}", String.valueOf(updateAutoPercent));
        } else if (ready) {
            sub = t("update_ready_version").replace("{version}", store.readyUpdateName());
        } else if (pending) {
            sub = t("update_available_version").replace("{version}", store.pendingUpdateName());
        } else {
            sub = t("version_label").replace("{version}", currentVersionName());
        }
        updateRowSubtitle = wrapTwo(text(sub, 13f,
                (pending || ready || updateAutoDownloading) ? pal.accent : pal.sub,
                pending || ready));
        titles.addView(updateRowSubtitle);
        row.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (pending) {
            View dot = new View(this);
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(semRed());
            dot.setBackground(dotBg);
            LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
            dotLp.setMarginEnd(dp(10));
            row.addView(dot, dotLp);
        }
        row.addView(new Ui.IconView(this, Ui.IconView.CHEVRON, pal.sub),
                new LinearLayout.LayoutParams(dp(18), dp(18)));
        row.setContentDescription(t("check_updates"));
        row.setFocusable(true);
        row.setMinimumHeight(dp(52));
        pressable(row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                manualCheckForUpdate();
            }
        });
        return row;
    }


    private LinearLayout whatsNewRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(2), dp(10), dp(2), dp(10));
        row.setBackground(Ui.listRow(pal, dp(14)));
        row.setClickable(true);
        LinearLayout.LayoutParams badgeLp =
                new LinearLayout.LayoutParams(dp(36), dp(36));
        badgeLp.setMarginEnd(dp(12));
        row.addView(iconBadge(Ui.IconView.STAR, semGold(), 36),
                badgeLp);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setMinimumWidth(0);
        titles.addView(wrapTwo(text(t("whats_new"), 15f, pal.text, false)));
        titles.addView(wrapTwo(text(t("whats_new_sub")
                .replace("{version}", currentVersionName()),
                13f, pal.sub, false)));
        row.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(new Ui.IconView(this, Ui.IconView.CHEVRON, pal.sub),
                new LinearLayout.LayoutParams(dp(18), dp(18)));
        row.setContentDescription(t("whats_new"));
        row.setFocusable(true);
        row.setMinimumHeight(dp(52));
        pressable(row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                showWhatsNew();
            }
        });
        return row;
    }

    private java.util.List<File> updateDirs() {
        java.util.List<File> dirs = new ArrayList<>();
        File ext = getExternalFilesDir(null);
        if (ext != null) dirs.add(new File(ext, "updates"));
        dirs.add(new File(getCacheDir(), "updates"));
        return dirs;
    }

    /** Delete stale update downloads off the main thread. */
    private void cleanupStaleUpdateFilesAsync(final int keepVersionCode) {
        new Thread(new Runnable() {
            @Override public void run() {
                int current = currentVersionCode();
                int active = store.readyUpdateVersion();
                if (updateManifest != null) {
                    active = Math.max(active,
                            updateManifest.latestVersionCode);
                }
                if (pendingInstallFile != null) {
                    active = Math.max(active, Updater
                            .updateFileVersionCode(
                                    pendingInstallFile.getName()));
                }
                if (updateDownloading && updateManifest != null) {
                    active = Math.max(active,
                            updateManifest.latestVersionCode);
                }
                for (File dir : updateDirs()) {
                    File[] files = dir.listFiles();
                    if (files == null) continue;
                    for (File f : files) {
                        if (Updater.isStaleUpdateFile(f.getName(), current,
                                keepVersionCode, active)) {
                            f.delete();
                        }
                    }
                }
            }
        }, "update-cleanup").start();
    }

    // ---------- What's New (once per version) ----------

    private boolean isExistingUser() {
        return !store.username().isEmpty()
                || !store.history().isEmpty()
                || !store.watches().isEmpty()
                || store.memberSince() < System.currentTimeMillis() - 120000L;
    }

    /** Returns true when the What's New screen was shown. */
    private boolean showWhatsNewIfNeeded() {
        int current = currentVersionCode();
        int action = Updater.whatsNewAction(store.lastSeenVersionCode(),
                current, isExistingUser());
        if (action == Updater.WHATS_NEW_SKIP_MARK) {
            // Fresh install: no What's New over first-run setup.
            store.setLastSeenVersionCode(current);
            return false;
        }
        if (action != Updater.WHATS_NEW_SHOW) return false;
        showWhatsNew();
        return true;
    }

    private void showWhatsNew() {
        int current = currentVersionCode();
        java.util.List<String> stored = store.whatsNewVersion() == current
                ? store.whatsNewItems() : null;
        java.util.List<String> items = Updater.resolveWhatsNew(stored, current);
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xB3000000);
        overlay.setPadding(dp(22) + insetLeft, dp(22) + insetTop,
                dp(22) + insetRight, dp(22) + insetBottom);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        whatsNewOverlay = overlay;
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout card = updateCard(overlay);
        noSquareFocus(overlay);
        addUpdateHeader(card, t("whats_new_title")
                        .replace("{version}", currentVersionName()),
                t("whats_new_desc").replace("{brand}", BRAND));
        int[] icons = {Ui.IconView.STAR, Ui.IconView.DOWNLOAD, Ui.IconView.CHECK,
                Ui.IconView.BELL, Ui.IconView.SHIELD, Ui.IconView.EYE};
        for (int i = 0; i < items.size(); i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPaddingRelative(dp(4), dp(13), dp(4), 0);
            row.addView(new Ui.IconView(this, icons[i % icons.length], pal.accent),
                    new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView item = text(I18n.has(items.get(i)) ? t(items.get(i)) : items.get(i), 14.5f, pal.text, false);
            item.setPaddingRelative(dp(12), 0, 0, 0);
            row.addView(item, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        addUpdateButton(card, actionButton(t("got_it"), Ui.IconView.CHECK, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        dismissWhatsNew();
                    }
                }), 22);
    }

    private void dismissWhatsNew() {
        store.setLastSeenVersionCode(currentVersionCode());
        whatsNewDeferred = false;
        if (whatsNewOverlay != null) {
            root.removeView(whatsNewOverlay);
            whatsNewOverlay = null;
        }
    }

    /** Ready update file already on device, or null. */
    private File readyUpdateFile() {
        int ready = store.readyUpdateVersion();
        if (ready <= currentVersionCode()) return null;
        for (File dir : updateDirs()) {
            File f = new File(dir,
                    "venom-ban-checker-" + ready + ".apk");
            if (f.isFile()) return f;
        }
        return null;
    }

    private void manualCheckForUpdate() {
        if (!Report.online(this)) {
            File readyFile = readyUpdateFile();
            if (readyFile != null) {
                // Offline install: verify package/version/signer
                // directly, no network needed.
                pendingInstallFile = readyFile;
                showRoundedDialog(
                        new android.app.AlertDialog.Builder(this)
                        .setTitle(t("update_ready"))
                        .setMessage(t("update_install_when_ready")
                                .replace("{version}",
                                        store.readyUpdateName()))
                        .setNegativeButton(t("later"), null)
                        .setPositiveButton(t("install_now"),
                                new android.content.DialogInterface
                                        .OnClickListener() {
                                    @Override public void onClick(
                                            android.content.DialogInterface d,
                                            int which) {
                                        proceedToInstall();
                                    }
                                }));
                return;
            }
        }
        if (!requireOnline()) return;
        if (updateChecking) { toast(t("checking_updates")); return; }
        toast(t("checking_updates"));
        fetchUpdateManifest(true);
    }

    private void fetchUpdateManifest(final boolean manual) {
        onlineNow = Report.online(this);
        if (!onlineNow) {
            if (manual) { updateGate(); toast(t("no_connection")); }
            return;
        }
        if (updateChecking) {
            if (manual) toast(t("checking_updates"));
            return;
        }
        if (manual && updateDownloading && updateManifest != null) {
            // Manual check during download works: show progress.
            toast(t("downloading_update").replace("{percent}", String.valueOf(updateAutoPercent)));
            return;
        }
        updateChecking = true;
        lastUpdateCheckAt = System.currentTimeMillis();
        new Thread(new Runnable() {
            @Override public void run() {
                Updater.Manifest manifest = null;
                Exception error = null;
                boolean alreadyDownloaded = false;
                try {
                    manifest = Updater.fetchManifest();
                    if (Updater.decision(currentVersionCode(), manifest)
                            != Updater.DECISION_NONE) {
                        alreadyDownloaded = Updater.isDownloadedVerified(
                                updateDestFile(manifest), manifest);
                    }
                } catch (Exception e) {
                    error = e;
                }
                final Updater.Manifest result = manifest;
                final Exception failure = error;
                final boolean downloaded = alreadyDownloaded;
                ui.post(new Runnable() {
                    @Override public void run() {
                        updateChecking = false;
                        onUpdateManifest(result, failure, manual, downloaded);
                    }
                });
            }
        }, "update-check").start();
    }

    private void onUpdateManifest(Updater.Manifest manifest, Exception failure,
                                  boolean manual, boolean alreadyDownloaded) {
        if (isFinishing() || isDestroyed()) return;
        if (failure != null || manifest == null) {
            if (manual) {
                toast(t("update_check_failed"));
            }
            return;
        }
        int decision = Updater.decision(currentVersionCode(), manifest);
        if (decision == Updater.DECISION_NONE) {
            store.clearPendingUpdate();
            if (Updater.readyIsStale(store.readyUpdateVersion(),
                    currentVersionCode(),
                    store.readyUpdateVersion() > 0
                            && updateManifest != null
                            && updateDestFile(updateManifest).exists())) {
                store.clearReadyUpdate();
            }
            if (manifest.latestVersionCode == currentVersionCode()) {
                java.util.List<String> highlights =
                        Updater.highlightsFor(manifest);
                if (!highlights.isEmpty()) {
                    store.setWhatsNew(manifest.latestVersionCode,
                            highlights);
                }
            }
            cleanupStaleUpdateFilesAsync(0);
            buildNav();
            if (page == PAGE_TABS && tab == TAB_SETTINGS) {
                showTab(tab, false);
            }
            if (manual) {
                toast(t("latest_version").replace("{version}",
                        currentVersionName()));
            }
            return;
        }
        store.setPendingUpdate(manifest.latestVersionCode,
                manifest.latestVersionName);
        store.setWhatsNew(manifest.latestVersionCode,
                Updater.highlightsFor(manifest));
        cleanupStaleUpdateFilesAsync(manifest.latestVersionCode);
        buildNav();
        boolean forced = decision == Updater.DECISION_FORCED;
        if (!Updater.shouldPopup(decision, manual,
                sessionDismissedUpdateVersion,
                manifest.latestVersionCode)) {
            // Later was tapped this session: stay quiet until the
            // next open (or an even newer version / manual check).
            if (page == PAGE_TABS && tab == TAB_SETTINGS) {
                showTab(tab, false);
            }
            return;
        }
        if (!introDone) {
            // Checked in parallel with the intro: popup the moment
            // the intro ends, never over it.
            pendingPopupManifest = manifest;
            pendingPopupForced = forced;
            pendingPopupManual = manual;
            pendingPopupReady = alreadyDownloaded;
            return;
        }
        presentUpdate(manifest, forced, manual, alreadyDownloaded);
    }

    /**
     * Show the update now: ready popup when already downloaded,
     * otherwise the downloading popup (auto-download on Wi-Fi or
     * mobile data) -> progress -> install permission -> installer.
     * What's New never blocks this: it is deferred behind it.
     */
    private void presentUpdate(Updater.Manifest manifest, boolean forced,
                               boolean manual, boolean alreadyDownloaded) {
        if (whatsNewOverlay != null) {
            root.removeView(whatsNewOverlay);
            whatsNewOverlay = null;
            whatsNewDeferred = true;
        }
        updateManifest = manifest;
        updateForced = forced;
        int action = Updater.autoAction(
                forced ? Updater.DECISION_FORCED
                        : Updater.DECISION_OPTIONAL,
                alreadyDownloaded);
        if (action == Updater.ACTION_READY) {
            pendingInstallFile = updateDestFile(manifest);
            store.setReadyUpdate(manifest.latestVersionCode,
                    manifest.latestVersionName);
            showReadyPopup(manifest, forced);
        } else {
            startUpdateDownload();
        }
    }

    /** Verified update on device: one tap to install. */
    private void showReadyPopup(final Updater.Manifest manifest, final boolean forced) {
        updateManifest = manifest;
        updateForced = forced;
        FrameLayout overlay = updateOverlayShell();
        LinearLayout card = updateCard(overlay);
        addUpdateHeader(card,
                forced ? t("update_required") : t("update_ready"),
                forced ? t("update_ready_desc")
                        : t("update_install_when_ready")
                                .replace("{version}",
                                        manifest.latestVersionName));
        TextView versions = text(t("version_label")
                        .replace("{version}", currentVersionName())
                + "  ·  " + t("version_label")
                        .replace("{version}", manifest.latestVersionName)
                + "  ·  " + Updater.fmtSize(manifest.apkSize),
                14.5f, pal.accent, true);
        versions.setGravity(Gravity.CENTER);
        versions.setPaddingRelative(0, dp(14), 0, 0);
        card.addView(versions);
        java.util.List<String> highlights = Updater.highlightsFor(manifest);
        for (String item : highlights) {
            TextView line = text("•  " + (I18n.has(item) ? t(item) : item), 14f, pal.sub, false);
            line.setPaddingRelative(dp(6), dp(8), dp(6), 0);
            card.addView(line);
        }
        addUpdateButton(card, actionButton(t("install_now"), Ui.IconView.DOWNLOAD, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        if (pendingInstallFile == null
                                || !pendingInstallFile.exists()) {
                            pendingInstallFile = updateDestFile(manifest);
                        }
                        proceedToInstall();
                    }
                }), 20);
        if (!forced) {
            addUpdateButton(card, actionButton(t("later"), -1, false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            dismissUpdatePopup(true);
                        }
                    }), 10);
        }
    }

    private FrameLayout updateOverlayShell() {
        dismissUpdateOverlayOnly();
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xB3000000);
        overlay.setPadding(dp(22) + insetLeft, dp(22) + insetTop,
                dp(22) + insetRight, dp(22) + insetBottom);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        updateOverlay = overlay;
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        noSquareFocus(overlay);
        return overlay;
    }

    private LinearLayout updateCard(FrameLayout overlay) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Ui.dialogSurface(pal, dp(24)));
        card.setPaddingRelative(dp(22), dp(24), dp(22), dp(22));
        card.setClickable(true);
        // Scrollable so Install is always reachable: small screens,
        // extra-large font and landscape included.
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(false);
        sv.addView(card, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        overlay.addView(sv, lp);
        noSquareFocus(overlay);
        if (animationsOn()) {
            card.setAlpha(0f);
            card.setScaleX(0.94f);
            card.setScaleY(0.94f);
            card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240).start();
        }
        return card;
    }

    private void addUpdateHeader(LinearLayout card, String title, String subtitle) {
        card.addView(new Ui.LogoView(this, pal.accent),
                new LinearLayout.LayoutParams(dp(54), dp(54)));
        TextView brand = oneLine(text(BRAND, 15f, pal.text, true));
        brand.setGravity(Gravity.CENTER);
        brand.setPaddingRelative(0, dp(12), 0, 0);
        card.addView(brand);
        TextView titleView = text(title, 21f, pal.text, true);
        titleView.setGravity(Gravity.CENTER);
        titleView.setPaddingRelative(0, dp(8), 0, 0);
        card.addView(titleView);
        TextView sub = text(subtitle, 14f, pal.sub, false);
        sub.setGravity(Gravity.CENTER);
        sub.setPaddingRelative(0, dp(7), 0, 0);
        card.addView(sub);
    }

    private void addUpdateButton(LinearLayout card, View button, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMargin);
        card.addView(button, lp);
    }

    private void showUpdatePopup(final Updater.Manifest manifest, final boolean forced) {
        updateManifest = manifest;
        updateForced = forced;
        FrameLayout overlay = updateOverlayShell();
        LinearLayout card = updateCard(overlay);
        addUpdateHeader(card,
                forced ? t("update_required") : t("update_available"),
                forced
                        ? t("update_continue_desc")
                        : t("update_available_desc"));
        TextView versions = text(t("version_label")
                        .replace("{version}", currentVersionName())
                + "  ·  " + t("version_label")
                        .replace("{version}", manifest.latestVersionName)
                + "  ·  " + Updater.fmtSize(manifest.apkSize),
                14.5f, pal.accent, true);
        versions.setGravity(Gravity.CENTER);
        versions.setPaddingRelative(0, dp(14), 0, 0);
        card.addView(versions);
        if (manifest.releaseNotes != null && !manifest.releaseNotes.isEmpty()) {
            TextView notes = text(manifest.releaseNotes, 14f, pal.sub, false);
            notes.setGravity(Gravity.CENTER);
            notes.setPaddingRelative(dp(4), dp(9), dp(4), 0);
            card.addView(notes);
        }
        addUpdateButton(card, actionButton(t("download_update"), Ui.IconView.DOWNLOAD, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        startUpdateDownload();
                    }
                }), 20);
        if (!forced) {
            addUpdateButton(card, actionButton(t("later"), -1, false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            dismissUpdatePopup(true);
                        }
                    }), 10);
        }
    }

    private void dismissUpdateOverlayOnly() {
        if (updateOverlay != null) {
            root.removeView(updateOverlay);
            updateOverlay = null;
        }
    }

    private void dismissUpdatePopup(boolean remember) {
        if (remember && updateManifest != null) {
            // Later lasts only for this session — the next open
            // popups again. Nothing is persisted.
            sessionDismissedUpdateVersion =
                    updateManifest.latestVersionCode;
        }
        updateForced = false;
        dismissUpdateOverlayOnly();
        buildNav();
        if (whatsNewDeferred) {
            whatsNewDeferred = false;
            showWhatsNewIfNeeded();
        }
    }

    private File updateDestFile(Updater.Manifest manifest) {
        File ext = getExternalFilesDir(null);
        File dir = ext != null ? new File(ext, "updates")
                : new File(getCacheDir(), "updates");
        return new File(dir, "venom-ban-checker-" + manifest.latestVersionCode + ".apk");
    }

    private void startUpdateDownload() {
        if (updateManifest == null || updateDownloading) return;
        if (!Report.online(this)
                && !Updater.isDownloadedVerified(
                        updateDestFile(updateManifest), updateManifest)) {
            onlineNow = false;
            updateGate();
            toast(t("no_connection"));
            return;
        }
        final Updater.Manifest manifest = updateManifest;
        File destDir = updateDestFile(manifest).getParentFile();
        if (destDir != null && !destDir.exists()) destDir.mkdirs();
        if (destDir != null && destDir.getUsableSpace() > 0
                && destDir.getUsableSpace() < manifest.apkSize * 2
                && !Updater.isDownloadedVerified(
                        updateDestFile(manifest), manifest)) {
            showUpdateError(t("update_no_space"));
            return;
        }
        updateDownloading = true;
        updateAutoDownloading = true;
        updateAutoPercent = 0;

        FrameLayout overlay = updateOverlayShell();
        LinearLayout card = updateCard(overlay);
        addUpdateHeader(card, t("downloading_your_update"),
                t("version_label").replace("{version}",
                        manifest.latestVersionName) + " · "
                        + Updater.fmtSize(manifest.apkSize));
        final ProgressBar bar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        bar.getProgressDrawable().setColorFilter(pal.accent,
                android.graphics.PorterDuff.Mode.SRC_IN);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        barLp.topMargin = dp(20);
        card.addView(bar, barLp);
        final TextView percent = text("0%", 15f, pal.accent, true);
        percent.setGravity(Gravity.CENTER);
        percent.setPaddingRelative(0, dp(10), 0, 0);
        card.addView(percent);
        if (!updateForced) {
            addUpdateButton(card, actionButton(t("later"), -1, false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            dismissUpdatePopup(true);
                        }
                    }), 16);
        }

        final File dest = updateDestFile(manifest);
        new Thread(new Runnable() {
            @Override public void run() {
                Exception failure = null;
                try {
                    if (Updater.isDownloadedVerified(dest, manifest)) {
                        // Already downloaded: no re-download.
                        ui.post(new Runnable() {
                            @Override public void run() {
                                bar.setProgress(100);
                                percent.setText("100%");
                            }
                        });
                    } else {
                    Updater.downloadApk(manifest, dest, new Updater.ProgressListener() {
                        private int lastPercent = -1;
                        @Override public void onProgress(long downloaded, long total) {
                            final int pct = total > 0
                                    ? (int) Math.min(100, downloaded * 100 / total) : 0;
                            if (pct == lastPercent) return;
                            lastPercent = pct;
                            ui.post(new Runnable() {
                                @Override public void run() {
                                    bar.setProgress(pct);
                                    percent.setText(pct + "%");
                                    updateAutoPercent = pct;
                                    if (updateRowSubtitle != null) {
                                        updateRowSubtitle.setText(
                                                t("downloading_update")
                                                        .replace("{percent}",
                                                                String.valueOf(pct)));
                                    }
                                }
                            });
                        }
                    });
                    }
                } catch (Exception e) {
                    failure = e;
                }
                final Exception error = failure;
                ui.post(new Runnable() {
                    @Override public void run() {
                        updateDownloading = false;
                        updateAutoDownloading = false;
                        if (isFinishing() || isDestroyed()) return;
                        boolean dismissed = sessionDismissedUpdateVersion
                                == manifest.latestVersionCode;
                        if (error != null) {
                            if (!dismissed) {
                                String msg = String.valueOf(
                                        error.getMessage());
                                showUpdateError(t(msg.contains(
                                        "verification")
                                        ? "update_not_verified"
                                        : "download_failed"));
                            }
                        } else {
                            pendingInstallFile = dest;
                            store.setReadyUpdate(manifest.latestVersionCode,
                                    manifest.latestVersionName);
                            if (!dismissed) {
                                showReadyPopup(manifest, updateForced);
                            } else {
                                buildNav();
                            }
                        }
                    }
                });
            }
        }, "update-download").start();
    }

    private void showUpdateError(String message) {
        FrameLayout overlay = updateOverlayShell();
        LinearLayout card = updateCard(overlay);
        addUpdateHeader(card, t("update_not_completed"), message);
        addUpdateButton(card, actionButton(t("retry"), Ui.IconView.REFRESH, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        if (pendingInstallFile != null && pendingInstallFile.exists()) {
                            proceedToInstall();
                        } else {
                            startUpdateDownload();
                        }
                    }
                }), 20);
        // Escape even when forced: a failed update must never trap
        // the user. Later is session-only; next open asks again.
        addUpdateButton(card, actionButton(t("later"), -1, false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        dismissUpdatePopup(true);
                    }
                }), 10);
    }

    private boolean canInstallPackages() {
        return Build.VERSION.SDK_INT < 26
                || getPackageManager().canRequestPackageInstalls();
    }

    /** Download is verified; now permission, then Android's installer. */
    private void proceedToInstall() {
        if (canInstallPackages()) {
            launchInstaller();
        } else {
            showInstallPermissionHelp();
        }
    }

    private void showInstallPermissionHelp() {
        FrameLayout overlay = updateOverlayShell();
        LinearLayout card = updateCard(overlay);
        addUpdateHeader(card, t("allow_installation"),
                t("allow_install_desc"));
        addUpdateButton(card, actionButton(t("open_settings_btn"), Ui.IconView.GEAR, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        openInstallPermissionSettings();
                    }
                }), 20);
        if (true) { // escape: permission refusal must not trap
            addUpdateButton(card, actionButton(t("later"), -1, false,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            dismissUpdatePopup(true);
                        }
                    }), 10);
        }
    }

    private void openInstallPermissionSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
            intent.setData(Uri.parse("package:" + getPackageName()));
            awaitingInstallPermission = true;
            startActivity(intent);
        } catch (Exception e) {
            awaitingInstallPermission = false;
            toast(t("allow_install_desc"));
        }
    }

    private void launchInstaller() {
        if (tapDeduped("install")) return;
        if (pendingInstallFile == null || !pendingInstallFile.exists()) {
            store.clearReadyUpdate();
            showUpdateError(t("update_not_found"));
            return;
        }
        int pkgReason = verifyDownloadedPackage(pendingInstallFile);
        if (pkgReason != Updater.PKG_OK) {
            // Wrong package/version/signer: never hand to installer.
            pendingInstallFile.delete();
            store.clearReadyUpdate();
            pendingInstallFile = null;
            showUpdateError(t(pkgReason == Updater.PKG_UNREADABLE
                    ? "update_not_found" : "update_not_verified"));
            return;
        }
        try {
            Uri uri = UpdateProvider.uriFor(pendingInstallFile.getName());
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            // Android's installer now asks the user to confirm. Keep
            // the popup behind it only when the update is forced.
            if (!updateForced) dismissUpdatePopup(false);
        } catch (Exception e) {
            showUpdateError(t("update_not_opened"));
        }
    }

    private java.util.Set<String> signerSha256s(
            android.content.pm.PackageInfo info) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (info == null) return out;
        try {
            android.content.pm.Signature[] sigs = null;
            if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
                sigs = info.signingInfo.getApkContentsSigners();
                if (sigs == null || sigs.length == 0) {
                    sigs = info.signingInfo.getSigningCertificateHistory();
                }
            }
            if (sigs == null || sigs.length == 0) {
                // Archives: signingInfo is null on some devices;
                // the legacy signatures array is populated when
                // GET_SIGNATURES was requested instead.
                sigs = info.signatures;
            }
            if (sigs != null) {
                for (android.content.pm.Signature s : sigs) {
                    if (s != null) out.add(Updater.sha256Hex(s.toByteArray()));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private int verifyDownloadedPackage(File file) {
        try {
            PackageManager pm = getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            android.content.pm.PackageInfo archive =
                    pm.getPackageArchiveInfo(file.getAbsolutePath(), flags);
            if (archive == null) return Updater.PKG_UNREADABLE;
            java.util.Set<String> archiveSigners = signerSha256s(archive);
            if (archiveSigners.isEmpty()) {
                // Retry the archive with the legacy flag: several
                // Android builds only fill signatures that way.
                android.content.pm.PackageInfo legacy =
                        pm.getPackageArchiveInfo(file.getAbsolutePath(),
                                PackageManager.GET_SIGNATURES);
                archiveSigners = signerSha256s(legacy);
            }
            android.content.pm.PackageInfo installed =
                    pm.getPackageInfo(getPackageName(), flags);
            java.util.Set<String> installedSigners =
                    signerSha256s(installed);
            if (installedSigners.isEmpty()) {
                installedSigners = signerSha256s(pm.getPackageInfo(
                        getPackageName(), PackageManager.GET_SIGNATURES));
            }
            long archiveCode = Build.VERSION.SDK_INT >= 28
                    ? archive.getLongVersionCode() : archive.versionCode;
            long expected = updateManifest != null
                    ? updateManifest.latestVersionCode
                    : store.readyUpdateVersion();
            boolean hashVerified = updateManifest != null
                    && Updater.isDownloadedVerified(file, updateManifest);
            return Updater.verifyPackageReason(archive.packageName,
                    archiveCode, archiveSigners, getPackageName(),
                    expected, installedSigners, hashVerified);
        } catch (Exception e) {
            return Updater.PKG_UNREADABLE;
        }
    }

    private LinearLayout linkRow(int icon, String label, String value,
                                 int color, final String url) {
        return navRow(icon, label, value, color,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        openExternalUrl(url);
                    }
                });
    }

    /**
     * Open a link outside the app. The Website host is also an
     * App Link for this app, so a plain VIEW intent could reopen
     * the app itself; those hosts go to the browser instead.
     * Telegram links open normally (Telegram app when present).
     */
    private void openExternalUrl(String url) {
        try {
            Uri uri = Uri.parse(url);
            Intent intent;
            if (AppLinks.isAppLink(uri.getScheme(), uri.getHost())) {
                intent = Intent.makeMainSelectorActivity(
                        Intent.ACTION_MAIN,
                        Intent.CATEGORY_APP_BROWSER);
                intent.setData(uri);
            } else {
                intent = new Intent(Intent.ACTION_VIEW, uri);
            }
            startActivity(intent);
        } catch (Exception e) {
            toast(t("link_failed"));
        }
    }

    // ---------- Language picker ----------
    private void showLanguagePicker() {
        page = PAGE_LANGUAGE;
        LinearLayout pageCol = column(18);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPaddingRelative(0, dp(20), 0, 0);
        Ui.IconView globe = new Ui.IconView(this, Ui.IconView.GLOBE, pal.accent);
        globe.setAnimatedIcons(animationsOn());
        titleRow.addView(globe, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView title = text(t("language"), 24f, pal.text, true);
        title.setPaddingRelative(dp(10), 0, 0, 0);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pageCol.addView(titleRow);
        pageCol.addView(text(t("languages_count").replace("{n}",
                        String.valueOf(I18n.CODES.length)),
                13.5f, pal.sub, false));
        final String[] englishNames = {"English", "Russian", "Ukrainian",
                "Spanish", "Uzbek", "Portuguese", "German", "Italian",
                "French", "Turkish", "Arabic", "Persian", "Chinese",
                "Indonesian", "Swedish", "Malay", "Dutch", "Vietnamese",
                "Urdu", "Hindi", "Tamil"};
        // Search + recent languages
        final EditText search = input(t("search_language"),
                InputType.TYPE_CLASS_TEXT);
        search.setMinimumHeight(dp(52));
        search.setContentDescription(t("search_language"));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.topMargin = dp(14);
        pageCol.addView(search, searchLp);
        final LinearLayout listWrap = new LinearLayout(this);
        listWrap.setOrientation(LinearLayout.VERTICAL);
        pageCol.addView(listWrap);

        final Runnable render = new Runnable() {
            @Override public void run() {
                listWrap.removeAllViews();
                String q = search.getText().toString().trim()
                        .toLowerCase(Locale.ENGLISH);
                java.util.List<Integer> order = new ArrayList<>();
                if (q.isEmpty()) {
                    // Recent first, then the full list.
                    java.util.List<String> recent =
                            store.recentLanguages();
                    if (!recent.isEmpty()) {
                        TextView recentTitle = sectionTitle(
                                t("recent_languages")
                                        .toUpperCase(BanData.localeFor(lang)));
                        recentTitle.setPaddingRelative(dp(2), dp(16), 0, 0);
                        listWrap.addView(recentTitle);
                        for (String code : recent) {
                            int idx = I18n.indexOf(code);
                            if (I18n.CODES[idx].equals(code)
                                    && !order.contains(idx)) {
                                order.add(idx);
                            }
                        }
                    }
                    for (int i = 0; i < I18n.CODES.length; i++) {
                        if (!order.contains(i)) order.add(i);
                    }
                } else {
                    for (int i = 0; i < I18n.CODES.length; i++) {
                        if (englishNames[i].toLowerCase(Locale.ENGLISH)
                                        .contains(q)
                                || I18n.NAMES[i].toLowerCase(Locale.ENGLISH)
                                        .contains(q)
                                || I18n.CODES[i].equals(q)) {
                            order.add(i);
                        }
                    }
                }
                if (order.isEmpty()) {
                    TextView empty = text(t("no_language_results"),
                            14.5f, pal.sub, false);
                    empty.setGravity(Gravity.CENTER);
                    empty.setPaddingRelative(dp(16), dp(36), dp(16), dp(16));
                    listWrap.addView(empty);
                }
                int pos = 0;
                for (int i : order) {
                    final String code = I18n.CODES[i];
                    final boolean selected = code.equals(lang);
                    LinearLayout row = card();
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setClickable(true);
                    row.setFocusable(true);
                    row.setSelected(selected);
                    row.setMinimumHeight(dp(64));
                    row.setPaddingRelative(dp(16), dp(13), dp(16), dp(13));
                    if (selected) {
                        row.setBackground(Ui.themePreview(pal, dp(20),
                                true, pal.accent));
                    }
                    LinearLayout flagChip = new LinearLayout(MainActivity.this);
                    flagChip.setGravity(Gravity.CENTER);
                    flagChip.setBackground(Ui.rounded(
                            Ui.alpha(pal.accent, 30),
                            Ui.alpha(pal.accent, 110), dp(14)));
                    TextView flag = text(langFlag(code), 24f, pal.text,
                            false);
                    flag.setGravity(Gravity.CENTER);
                    flagChip.addView(flag);
                    row.addView(flagChip,
                            new LinearLayout.LayoutParams(dp(54), dp(48)));
                    LinearLayout titles = new LinearLayout(MainActivity.this);
                    titles.setOrientation(LinearLayout.VERTICAL);
                    titles.setPaddingRelative(dp(14), 0, 0, 0);
                    titles.addView(oneLine(text(I18n.NAMES[i], 16.5f,
                            pal.text, true)));
                    titles.addView(oneLine(text(englishNames[i] + "  ·  "
                            + code.toUpperCase(BanData.localeFor(lang)), 12.5f, pal.sub,
                            false)));
                    row.addView(titles, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    if (selected) {
                        Ui.IconView tick = new Ui.IconView(MainActivity.this,
                                Ui.IconView.CHECK, pal.accent);
                        tick.setAnimatedIcons(animationsOn());
                        row.addView(tick,
                                new LinearLayout.LayoutParams(dp(26), dp(26)));
                    } else {
                        row.addView(new Ui.IconView(MainActivity.this,
                                Ui.IconView.CHEVRON, pal.sub),
                                new LinearLayout.LayoutParams(dp(18), dp(18)));
                    }
                    row.setContentDescription(I18n.NAMES[i] + " · "
                            + englishNames[i]
                            + (selected ? " · " + t("selected_label")
                                    : ""));
                    pressable(row);
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            haptic(v);
                            lang = code;
                            store.setLanguage(code);
                            TelegramSync.requestSyncDebounced(MainActivity.this);
                            CheckWidget.refreshAll(MainActivity.this);
                            store.rememberLanguage(code);
                            applyLayoutDirection();
                            showTab(languageReturnTab, true);
                        }
                    });
                    addCard(listWrap, row, pos == 0 ? 14 : 10);
                    if (animationsOn()) {
                        row.setAlpha(0f);
                        row.setTranslationY(dp(14));
                        row.animate().alpha(1f).translationY(0f)
                                .setStartDelay(Math.min(500, pos * 35))
                                .setDuration(320).start();
                    }
                    pos++;
                }
            }
        };
        render.run();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a,
                    int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a,
                    int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                render.run();
            }
        });
        setContentPage(scroll(pageCol), true);
    }

    // ---------- Full live stats (same data as the Mini App) ----------
    // Categorical series colours (languages, countries, sources):
    // royal blue leads, then distinct hues from Ui.chartColor so
    // neighbouring segments/bars are told apart by colour in
    // both themes -- beautiful and varied, never blue-on-blue.
    private static final int STAT_COLOR_COUNT = 10;

    private int statColor(int idx) {
        return Ui.chartColor(pal, idx);
    }

    private Stats.Model statsModel() {
        // Live in-memory data only: cached stats are never shown.
        return Stats.parse(liveStats);
    }

    /** Data time when the server provides it, else fetch time. */
    private long statsDataTime(Stats.Model m) {
        if (m != null && m.updatedAt > 0) return m.updatedAt;
        return liveStatsFetchedAt;
    }

    private String fmtCount(long v) {
        return v < 0 ? "—" : fmtNumLocale(v);
    }

    /** Exact numbers only: never count up through wrong totals. */
    private void countUp(final TextView view, final long target) {
        view.setText(target < 0 ? "—" : fmtCount(target));
    }

    private LinearLayout bigStatBox(long value, String label, int color, int icon) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(Ui.card(pal, dp(16)));
        box.setPaddingRelative(dp(8), dp(14), dp(8), dp(14));
        box.setMinimumHeight(dp(112));
        box.setContentDescription(label + ": " + fmtCount(value));
        Ui.IconView iv = new Ui.IconView(this, icon, color);
        iv.setAnimatedIcons(animationsOn());
        box.addView(iv, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView v = fitOneLine(text(fmtCount(value), 21f, color,
                true), 12, 21);
        v.setGravity(Gravity.CENTER);
        v.setPaddingRelative(0, dp(6), 0, 0);
        box.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        countUp(v, value);
        TextView l = wrapTwo(text(label, 11.5f, pal.sub, false));
        l.setGravity(Gravity.CENTER);
        box.addView(l, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    private LinearLayout statsTableHead(String left, String right) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPaddingRelative(dp(12), dp(10), dp(12), dp(8));
        TextView l = text(left.toUpperCase(BanData.localeFor(lang)), 11.5f, pal.accent, true);
        l.setLetterSpacing(0.07f);
        row.addView(l, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView r = text(right.toUpperCase(BanData.localeFor(lang)), 11.5f, pal.accent, true);
        r.setLetterSpacing(0.07f);
        r.setGravity(Gravity.END);
        row.addView(r);
        return row;
    }

    private void addFullLiveStats(LinearLayout pageCol) {
        final Stats.Model m = statsModel();
        LinearLayout head = card();
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        Ui.IconView chart = new Ui.IconView(this, Ui.IconView.CHART, pal.accent);
        chart.setAnimatedIcons(animationsOn());
        titleRow.addView(chart, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView title = text(t("live_stats"), 18f, pal.text, true);
        title.setPaddingRelative(dp(10), 0, 0, 0);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(titleRow);
        if (statsDataTime(m) > 0) {
            TextView updated = text(t("stats_data_updated")
                    .replace("{time}", fmtDateTime(statsDataTime(m))),
                    12f, pal.sub, false);
            updated.setPaddingRelative(0, dp(6), 0, 0);
            head.addView(updated);
        }
        if (m.totalChecks < 0 && m.totalUsers < 0) {
            if (liveStatsError && !statsFetching) {
                TextView failed = text(t("stats_load_failed"),
                        13.5f, semRed(), false);
                failed.setPaddingRelative(0, dp(12), 0, dp(2));
                head.addView(failed);
                LinearLayout retryBtn = actionButton(t("retry"),
                        Ui.IconView.REFRESH, true,
                        new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                haptic(v);
                                liveStatsError = false;
                                fetchLiveStats(true, new Runnable() {
                                    @Override public void run() {
                                        if (page == PAGE_OVERVIEW) {
                                            showOverviewPage(false);
                                        }
                                    }
                                });
                                showOverviewPage(false);
                            }
                        });
                LinearLayout.LayoutParams retryLp =
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                retryLp.topMargin = dp(12);
                head.addView(retryBtn, retryLp);
            } else {
                TextView loading = text(t("loading_stats"), 13.5f, pal.sub, false);
                loading.setPaddingRelative(0, dp(12), 0, dp(2));
                head.addView(loading);
                fetchLiveStats();
            }
            addCard(pageCol, head, 14);
            return;
        }
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPaddingRelative(0, dp(14), 0, 0);
        row1.addView(bigStatBox(m.totalUsers, t("total_users"),
                semViolet(), Ui.IconView.USERS),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout.LayoutParams r1b = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        r1b.setMarginStart(dp(10));
        row1.addView(bigStatBox(m.totalChecks, t("total_checks"), pal.accent,
                Ui.IconView.SEARCH), r1b);
        LinearLayout.LayoutParams r1c = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        r1c.setMarginStart(dp(10));
        row1.addView(bigStatBox(Stats.checksTodayLocal(m, Stats.localToday()), t("checks_today"),
                Ui.chartColor(pal, 7), Ui.IconView.CHART), r1c);
        head.addView(row1);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPaddingRelative(0, dp(10), 0, 0);
        row2.addView(bigStatBox(m.banned, t("banned"), semRed(), Ui.IconView.CROSS),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout.LayoutParams r2b = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        r2b.setMarginStart(dp(10));
        row2.addView(bigStatBox(m.notBanned, t("not_banned"), semGreen(),
                Ui.IconView.CHECK), r2b);
        LinearLayout.LayoutParams r2c = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        r2c.setMarginStart(dp(10));
        // Official WhatsApp Required completes the status row;
        // without it Banned + Not Banned never matched the total.
        row2.addView(bigStatBox(m.blocked, t("official_required"),
                semAmber(), Ui.IconView.ALERT), r2c);
        head.addView(row2);
        // App usage is its own class, apart from check statuses.
        if (m.appDevices >= 0 || m.appChecks >= 0) {
            LinearLayout row3 = new LinearLayout(this);
            row3.setOrientation(LinearLayout.HORIZONTAL);
            row3.setPaddingRelative(0, dp(10), 0, 0);
            row3.addView(bigStatBox(m.appDevices,
                    t("apk_devices"), Ui.chartColor(pal, 5),
                    Ui.IconView.PHONE),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            LinearLayout.LayoutParams r3b =
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            r3b.setMarginStart(dp(10));
            row3.addView(bigStatBox(m.appChecks, t("app_checks"),
                    Ui.chartColor(pal, 9), Ui.IconView.SEARCH), r3b);
            head.addView(row3);
        }
        addCard(pageCol, head, 14);

        // Saved records table
        if (m.savedChecks >= 0 || m.savedBlocked >= 0
                || m.savedFailed >= 0) {
            LinearLayout saved = card();
            saved.addView(sectionTitle(t("saved_records").toUpperCase(BanData.localeFor(lang))));
            saved.addView(statsTableHead(t("name_label"), t("count_label")));
            int i = 0;
            if (m.savedChecks >= 0) addTableRow(saved, t("saved_records"),
                    fmtCount(m.savedChecks), i++);
            if (m.savedBanned >= 0) addTableRow(saved, t("banned"),
                    fmtCount(m.savedBanned), i++);
            if (m.savedNotBanned >= 0) addTableRow(saved, t("not_banned"),
                    fmtCount(m.savedNotBanned), i++);
            if (m.savedBlocked >= 0) addTableRow(saved,
                    t("official_required"),
                    fmtCount(m.savedBlocked), i++);
            if (m.savedFailed >= 0) addTableRow(saved,
                    t("failed_label"), fmtCount(m.savedFailed), i);
            makeCollapsible(saved, t("saved_records"));
            addCard(pageCol, saved, 14);
        }

        addSourceStats(pageCol, m);
        if (!m.hasAnalytics()) {
            fetchLiveStats();
            return;
        }
        if (!m.ranges.containsKey(statsRange)) {
            statsRange = m.ranges.keySet().iterator().next();
        }
        // Range selector 7 / 30 / 90 days
        LinearLayout rangeCard = card();
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        for (final int days : new int[]{7, 30, 90}) {
            boolean available = m.ranges.containsKey(days);
            boolean selected = days == statsRange;
            TextView chip = fitOneLine(text(t("days_label")
                    .replace("{n}", String.valueOf(days)), 14.5f,
                    selected ? pal.onAccent : pal.sub, true),
                    11, 15);
            chip.setGravity(Gravity.CENTER);
            chip.setPaddingRelative(dp(10), dp(11), dp(10), dp(11));
            chip.setBackground(Ui.chip(pal, selected, dp(14)));
            chip.setAlpha(available ? 1f : 0.4f);
            chip.setMinimumHeight(dp(48));
            chip.setContentDescription(t("days_label")
                    .replace("{n}", String.valueOf(days)));
            chip.setSelected(selected);
            chip.setFocusable(available);
            if (available) {
                chip.setClickable(true);
                pressable(chip);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        haptic(v);
                        statsRange = days;
                        showOverviewPage(false);
                    }
                });
            }
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (days != 7) clp.setMarginStart(dp(10));
            chips.addView(chip, clp);
        }
        rangeCard.addView(chips);
        final Stats.Range r = m.ranges.get(statsRange);
        if (r != null && (r.dailyAverage >= 0 || r.mostCountryCode != null)) {
            int i = 0;
            if (r.dailyAverageExact >= 0) {
                addTableRow(rangeCard, t("daily_average"),
                        Stats.fmtDailyAverage(r.dailyAverageExact, lang), i++);
            }
            if (r.mostCountryCode != null) {
                String label = Countries.isKnown(r.mostCountryCode)
                        ? (Countries.byIso(r.mostCountryCode)[3] + "  "
                                + Countries.byIso(r.mostCountryCode)[1]).trim()
                        : r.mostCountryCode;
                String value = r.mostCountryCount >= 0
                        ? fmtCount(r.mostCountryCount) : r.mostCountryCode;
                addTableRow(rangeCard, t("most_checked_country") + " · " + label,
                        value, i);
            }
        }
        addCard(pageCol, rangeCard, 14);
        if (r == null) return;

        // Top checkers podium + table
        if (!r.topCheckers.isEmpty()) {
            LinearLayout podiumCard = card();
            LinearLayout ph = new LinearLayout(this);
            ph.setOrientation(LinearLayout.HORIZONTAL);
            ph.setGravity(Gravity.CENTER_VERTICAL);
            Ui.IconView trophy = new Ui.IconView(this, Ui.IconView.TROPHY, semGold());
            trophy.setAnimatedIcons(animationsOn());
            ph.addView(trophy, new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView pt = text(t("top_checkers"), 17f, pal.text, true);
            pt.setPaddingRelative(dp(10), 0, 0, 0);
            ph.addView(pt);
            podiumCard.addView(ph);
            podiumCard.addView(buildPodium(r.topCheckers));
            TextView podiumNote = text(r.topCheckersOverall
                    ? t("overall_label")
                    : t("podium_range_note").replace("{n}",
                            String.valueOf(statsRange)),
                    12f, pal.sub, false);
            podiumNote.setGravity(Gravity.CENTER);
            podiumNote.setPaddingRelative(0, dp(2), 0, dp(4));
            podiumCard.addView(podiumNote);
            podiumCard.addView(statsTableHead(t("rank") + " · " + t("name_label"),
                    t("total_checks")));
            for (int i = 0; i < r.topCheckers.size(); i++) {
                String[] row = r.topCheckers.get(i);
                addTableRow(podiumCard, (i + 1) + ".  " + row[0],
                        fmtCount(parseLong(row[1])), i);
            }
            makeCollapsible(podiumCard, t("top_checkers"));
            addCard(pageCol, podiumCard, 14);
        }

        // Languages donut + legend table
        if (!r.topLanguages.isEmpty()) {
            LinearLayout langCard = card();
            langCard.addView(sectionTitle(
                    t("language_stats").toUpperCase(BanData.localeFor(lang))));
            int n = Math.min(r.topLanguages.size(), STAT_COLOR_COUNT);
            long total = Stats.donutTotal(r.topLanguages);
            long shown = 0;
            for (int i = 0; i < n; i++) {
                shown += parseLong(r.topLanguages.get(i)[1]);
            }
            long other = Math.max(0L, total - shown);
            int segments = n + (other > 0 ? 1 : 0);
            int[] values = new int[segments];
            int[] colors = new int[segments];
            for (int i = 0; i < n; i++) {
                values[i] = (int) Math.min(Integer.MAX_VALUE,
                        parseLong(r.topLanguages.get(i)[1]));
                colors[i] = statColor(i);
            }
            if (other > 0) {
                values[n] = (int) Math.min(Integer.MAX_VALUE, other);
                colors[n] = pal.sub;
            }
            boolean narrowLang = getResources().getConfiguration()
                    .screenWidthDp < 400;
            LinearLayout langRow = new LinearLayout(this);
            langRow.setOrientation(narrowLang
                    ? LinearLayout.VERTICAL
                    : LinearLayout.HORIZONTAL);
            langRow.setGravity(Gravity.CENTER);
            langRow.setPaddingRelative(0, dp(12), 0, 0);
            Ui.DonutView donut = new Ui.DonutView(this, values, colors,
                    pal.text, Ui.alpha(pal.stroke, 120),
                    fmtCount(total), t("total_checks"));
            LinearLayout.LayoutParams langDonutLp =
                    new LinearLayout.LayoutParams(dp(128), dp(128));
            if (narrowLang) {
                langDonutLp.gravity = Gravity.CENTER_HORIZONTAL;
            }
            langRow.addView(donut, langDonutLp);
            if (animationsOn()) donut.animateIn();
            LinearLayout legend = new LinearLayout(this);
            legend.setOrientation(LinearLayout.VERTICAL);
            legend.setPaddingRelative(narrowLang ? 0 : dp(16),
                    narrowLang ? dp(8) : 0, 0, 0);
            for (int i = 0; i < n; i++) {
                String code = r.topLanguages.get(i)[0];
                legend.addView(legendRow(langFlag(code) + "  " + I18n.name(code),
                        values[i], (int) Math.min(Integer.MAX_VALUE, total),
                        colors[i]));
            }
            if (other > 0) {
                legend.addView(legendRow(t("other_label"),
                        (int) Math.min(Integer.MAX_VALUE, other),
                        (int) Math.min(Integer.MAX_VALUE, total),
                        pal.sub));
            }
            langRow.addView(legend, narrowLang
                    ? new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT)
                    : new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            langCard.addView(langRow);
            makeCollapsible(langCard, t("language_stats"));
            addCard(pageCol, langCard, 14);
        }

        // Countries table with bars
        if (!r.topCountries.isEmpty()) {
            LinearLayout countryCard = card();
            LinearLayout ch = new LinearLayout(this);
            ch.setOrientation(LinearLayout.HORIZONTAL);
            ch.setGravity(Gravity.CENTER_VERTICAL);
            Ui.IconView globe = new Ui.IconView(this, Ui.IconView.GLOBE, pal.accent);
            globe.setAnimatedIcons(animationsOn());
            ch.addView(globe, new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView ct = text(t("top_countries"), 17f, pal.text, true);
            ct.setPaddingRelative(dp(10), 0, 0, 0);
            ch.addView(ct);
            countryCard.addView(ch);
            countryCard.addView(statsTableHead(t("country"), t("count_label")));
            long max = 1;
            for (String[] row : r.topCountries) {
                max = Math.max(max, parseLong(row[1]));
            }
            for (int i = 0; i < r.topCountries.size(); i++) {
                String[] row = r.topCountries.get(i);
                String countryLabel = Countries.isKnown(row[0])
                        ? (Countries.byIso(row[0])[3] + "  "
                                + Countries.byIso(row[0])[1]).trim()
                        : row[0];
                long count = parseLong(row[1]);
                countryCard.addView(countryStatRow(
                        countryLabel, count, max,
                        statColor(i), i));
            }
            makeCollapsible(countryCard, t("top_countries"));
            addCard(pageCol, countryCard, 14);
        }

        // Daily activity bars
        if (!r.daily.isEmpty()) {
            LinearLayout dailyCard = card();
            dailyCard.addView(sectionTitle(
                    t("daily_activity").toUpperCase(BanData.localeFor(lang))));
            dailyCard.addView(buildDailyBars(r));
            makeCollapsible(dailyCard, t("daily_activity"));
            addCard(pageCol, dailyCard, 14);
        }
    }


    /** Overall combined + breakdown by source, exact numbers only. */
    private void addSourceStats(LinearLayout pageCol, Stats.Model m) {
        if (m.sources.isEmpty() && m.totalChecks < 0) return;
        LinearLayout card = card();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        Ui.IconView icon = new Ui.IconView(this, Ui.IconView.TABLE, pal.accent);
        icon.setAnimatedIcons(animationsOn());
        head.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView title = text(t("stats_by_source"), 17f, pal.text, true);
        title.setPaddingRelative(dp(10), 0, 0, 0);
        head.addView(title);
        card.addView(head);
        card.addView(statsTableHead(t("source_label"), t("total_checks")));
        String[][] defs = {
                {"overall", t("overall_label"), "CHART"},
                {"website", t("website_label"), "GLOBE"},
                {"app", t("app_label"), "PHONE"},
                {"miniapp", t("miniapp_label"), "EYE"},
                {"private", t("bot_private_label"), "USER"},
                {"group", t("group_label"), "USERS"},
                {"guest", t("guest_label"), "SHIELD"},
                {"inline", t("inline_label"), "SEARCH"},
                {"other_bot", t("other_bot_label"), "REFRESH"}};
        long max = 1;
        for (String[] def : defs) {
            Long v = m.sources.get(def[0]);
            if (v != null) max = Math.max(max, v);
        }
        int idx = 0;
        for (String[] def : defs) {
            Long v = m.sources.get(def[0]);
            if (v == null && !"website".equals(def[0])) continue;
            int color = "overall".equals(def[0]) ? pal.accent
                    : statColor(idx);
            card.addView(sourceStatRow(def[1], v, max, color,
                    sourceIcon(def[2]), idx));
            idx++;
        }
        if (m.sourcesSince > 0) {
            TextView since = text(t("tracked_since") + " "
                    + fmtDate(m.sourcesSince), 12f, pal.sub, false);
            since.setPaddingRelative(dp(2), dp(10), dp(2), 0);
            card.addView(since);
        }
        makeCollapsible(card, t("stats_by_source"));
        addCard(pageCol, card, 14);
    }

    private int sourceIcon(String name) {
        if ("GLOBE".equals(name)) return Ui.IconView.GLOBE;
        if ("PHONE".equals(name)) return Ui.IconView.PHONE;
        if ("EYE".equals(name)) return Ui.IconView.EYE;
        if ("USER".equals(name)) return Ui.IconView.USER;
        if ("USERS".equals(name)) return Ui.IconView.USERS;
        if ("SHIELD".equals(name)) return Ui.IconView.SHIELD;
        if ("SEARCH".equals(name)) return Ui.IconView.SEARCH;
        if ("REFRESH".equals(name)) return Ui.IconView.REFRESH;
        return Ui.IconView.CHART;
    }

    private LinearLayout sourceStatRow(String label, Long count, long max,
                                       int color, int iconType, int idx) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPaddingRelative(dp(12), dp(9), dp(12), dp(9));
        int band = Ui.alpha(color, pal.light ? 14 : 20);
        col.setBackground(Ui.rounded(band, Ui.alpha(color, 46), dp(10)));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Ui.IconView icon = new Ui.IconView(this, iconType, color);
        icon.setAnimatedIcons(animationsOn());
        top.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView name = oneLine(text(label, 14f, pal.text, true));
        name.setPaddingRelative(dp(9), 0, 0, 0);
        top.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView sourceValue = fitOneLine(text(
                count == null ? "—" : fmtCount(count),
                14.5f, color, true), 11, 15);
        LinearLayout.LayoutParams sourceValueLp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        sourceValueLp.setMarginStart(dp(10));
        top.addView(sourceValue, sourceValueLp);
        col.addView(top);
        if (count != null) {
            LinearLayout barBg = new LinearLayout(this);
            barBg.setOrientation(LinearLayout.HORIZONTAL);
            barBg.setBackground(Ui.progressTrack(pal, dp(5)));
            float frac = max <= 0 ? 0f : Math.min(1f, count / (float) max);
            View fill = new View(this);
            fill.setBackground(Ui.progressFill(color, dp(5)));
            barBg.addView(fill, new LinearLayout.LayoutParams(
                    0, dp(7), Math.max(0.001f, frac)));
            View rest = new View(this);
            barBg.addView(rest, new LinearLayout.LayoutParams(
                    0, dp(7), Math.max(0.001f, 1f - frac)));
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            barLp.topMargin = dp(7);
            col.addView(barBg, barLp);
        }
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(7);
        col.setLayoutParams(clp);
        if (animationsOn()) {
            col.setAlpha(0f);
            col.animate().alpha(1f).setStartDelay(Math.min(420, idx * 55))
                    .setDuration(300).start();
        }
        return col;
    }

    private long parseLong(String v) {
        try { return Long.parseLong(v); } catch (Exception e) { return 0; }
    }

    private String langFlag(String code) {
        if ("en".equals(code)) return Countries.byIso("GB")[3];
        if ("uk".equals(code)) return Countries.byIso("UA")[3];
        if ("zh".equals(code)) return Countries.byIso("CN")[3];
        if ("ar".equals(code)) return Countries.byIso("SA")[3];
        if ("fa".equals(code)) return Countries.byIso("IR")[3];
        if ("ur".equals(code)) return Countries.byIso("PK")[3];
        if ("hi".equals(code)) return Countries.byIso("IN")[3];
        if ("ta".equals(code)) return Countries.byIso("IN")[3];
        if ("sv".equals(code)) return Countries.byIso("SE")[3];
        if ("ms".equals(code)) return Countries.byIso("MY")[3];
        if ("vi".equals(code)) return Countries.byIso("VN")[3];
        if ("pt".equals(code)) return Countries.byIso("PT")[3];
        String iso = code == null ? "" : code.toUpperCase(BanData.localeFor(lang));
        return Countries.byIso(iso)[3];
    }

    private LinearLayout buildPodium(java.util.List<String[]> top) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);
        row.setPaddingRelative(0, dp(18), 0, dp(6));
        // Visual order 2nd | 1st | 3rd; 1st centre and tallest,
        // then 2nd, then 3rd lowest (Mini App podium parity).
        int[] order = top.size() >= 3 ? new int[]{1, 0, 2}
                : top.size() == 2 ? new int[]{1, 0} : new int[]{0};
        int[] heights = {118, 86, 62}; // by rank: 1st, 2nd, 3rd
        // Rank colours: gold, silver, bronze.
        int[] medals = {Ui.medalColor(pal, 0),
                Ui.medalColor(pal, 1), Ui.medalColor(pal, 2)};
        int[] rankText = {0xFF1E3A8A, 0xFF1C1C1E, 0xFF3A3A3C};
        for (int slot = 0; slot < order.length; slot++) {
            int rank = order[slot];
            String[] entry = top.get(rank);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            // Fixed-height header so trophy, name and count align
            // across all three columns whatever the name length.
            LinearLayout trophyBox = new LinearLayout(this);
            trophyBox.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            Ui.IconView trophy = new Ui.IconView(this, Ui.IconView.TROPHY,
                    medals[rank]);
            trophy.setAnimatedIcons(animationsOn());
            int trophySize = rank == 0 ? 38 : rank == 1 ? 30 : 27;
            trophyBox.addView(trophy, new LinearLayout.LayoutParams(
                    dp(trophySize), dp(trophySize)));
            col.addView(trophyBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
            TextView name = oneLine(text(entry[0], rank == 0 ? 15f : 13.5f,
                    pal.text, true));
            name.setGravity(Gravity.CENTER);
            name.setPaddingRelative(dp(3), 0, dp(3), 0);
            col.addView(name, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(24)));
            TextView count = oneLine(text(fmtCount(parseLong(entry[1]))
                    + " " + t("total_checks"), rank == 0 ? 12.5f : 11.5f,
                    medals[rank], true));
            count.setGravity(Gravity.CENTER);
            count.setPaddingRelative(dp(2), 0, dp(2), 0);
            if (Build.VERSION.SDK_INT >= 26) {
                count.setAutoSizeTextTypeUniformWithConfiguration(
                        9, rank == 0 ? 13 : 12, 1,
                        android.util.TypedValue.COMPLEX_UNIT_SP);
            }
            col.addView(count, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(20)));
            // Flat podium block: solid tint, hairline stroke.
            LinearLayout block = new LinearLayout(this);
            block.setGravity(Gravity.CENTER);
            float[] radii = {dp(14), dp(14), dp(14), dp(14), 0, 0, 0, 0};
            GradientDrawable blockBg = new GradientDrawable();
            blockBg.setColor(Ui.medalStops(rank)[0]);
            blockBg.setCornerRadii(radii);
            blockBg.setStroke(Math.max(1, dp(1)), pal.stroke);
            block.setBackground(blockBg);
            TextView rankView = text(String.valueOf(rank + 1),
                    rank == 0 ? 28f : 22f, rankText[rank], true);
            block.addView(rankView);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(heights[rank]));
            blp.topMargin = dp(8);
            blp.setMarginStart(dp(4));
            blp.setMarginEnd(dp(4));
            col.addView(block, blp);
            col.setContentDescription((rank + 1) + ". " + entry[0] + ", "
                    + fmtCount(parseLong(entry[1])) + " "
                    + t("total_checks"));
            if (animationsOn()) {
                col.setAlpha(0f);
                col.setTranslationY(dp(18));
                col.animate().alpha(1f).translationY(0f)
                        .setStartDelay(slot * 130).setDuration(420).start();
            }
            row.addView(col, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return row;
    }

    private LinearLayout countryStatRow(String label, long count, long max,
                                        int color, int idx) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPaddingRelative(dp(12), dp(9), dp(12), dp(9));
        int band = Ui.alpha(color, pal.light ? 14 : 20);
        col.setBackground(Ui.rounded(band, Ui.alpha(color, 46), dp(10)));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams countryLabelLp =
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        countryLabelLp.setMarginEnd(dp(10));
        top.addView(fitOneLine(text(label, 14f, pal.text, true),
                11, 14), countryLabelLp);
        top.addView(fitOneLine(text(fmtCount(count), 14.5f, color,
                true), 11, 15));
        col.addView(top);
        LinearLayout barBg = new LinearLayout(this);
        barBg.setOrientation(LinearLayout.HORIZONTAL);
        barBg.setBackground(Ui.progressTrack(pal, dp(5)));
        float frac = max <= 0 ? 0f : Math.min(1f, count / (float) max);
        View fill = new View(this);
        fill.setBackground(Ui.progressFill(color, dp(5)));
        barBg.addView(fill, new LinearLayout.LayoutParams(
                0, dp(7), Math.max(0.001f, frac)));
        View rest = new View(this);
        barBg.addView(rest, new LinearLayout.LayoutParams(
                0, dp(7), Math.max(0.001f, 1f - frac)));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(7);
        col.addView(barBg, barLp);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(7);
        col.setLayoutParams(clp);
        if (animationsOn()) {
            col.setAlpha(0f);
            col.animate().alpha(1f).setStartDelay(Math.min(420, idx * 55))
                    .setDuration(300).start();
        }
        return col;
    }

    private LinearLayout buildDailyBars(Stats.Range range) {
        java.util.List<Long> daily = range.daily;
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPaddingRelative(0, dp(14), 0, dp(2));
        long max = 1;
        for (Long v : daily) max = Math.max(max, v);
        LinearLayout bars = new LinearLayout(this);
        bars.setOrientation(LinearLayout.HORIZONTAL);
        bars.setGravity(Gravity.BOTTOM);
        int show = Math.min(daily.size(), 30);
        for (int i = daily.size() - show; i < daily.size(); i++) {
            long v = daily.get(i);
            int h = Math.max(4, Math.round(84f * v / max));
            View bar = new View(this);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(i == daily.size() - 1
                    ? Ui.chartColor(pal, 7) : pal.accent);
            bg.setCornerRadii(new float[]{dp(4), dp(4), dp(4), dp(4), 0, 0, 0, 0});
            bar.setBackground(bg);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    0, dp(h), 1f);
            blp.setMarginStart(dp(1.5f));
            blp.setMarginEnd(dp(1.5f));
            bars.addView(bar, blp);
            if (animationsOn()) {
                bar.setScaleY(0.1f);
                bar.setPivotY(dp(h));
                bar.animate().scaleY(1f)
                        .setStartDelay(Math.min(600, (i - (daily.size() - show)) * 24))
                        .setDuration(420).start();
            }
        }
        wrap.addView(bars, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(92)));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.HORIZONTAL);
        labels.setPaddingRelative(0, dp(8), 0, 0);
        TextView first = fitOneLine(text(
                fmtCount(daily.get(daily.size() - show)),
                12f, pal.sub, false), 10, 12);
        labels.addView(first, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView peak = fitOneLine(text(fmtCount(max), 12.5f,
                pal.accent, true), 10, 13);
        peak.setGravity(Gravity.CENTER);
        labels.addView(peak, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String lastDate = range.dailyDates.isEmpty() ? null
                : range.dailyDates.get(range.dailyDates.size() - 1);
        boolean lastIsToday = lastDate == null
                || Stats.localToday().equals(lastDate);
        TextView last = fitOneLine(text(fmtCount(daily.get(daily.size() - 1))
                + (lastIsToday ? " · " + t("checks_today")
                        : lastDate != null ? " · " + lastDate : ""),
                12f, pal.sub, true), 9, 12);
        last.setGravity(Gravity.END);
        labels.addView(last, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wrap.addView(labels);
        return wrap;
    }

    private void addLiveStatsCard(LinearLayout pageCol) {
        LinearLayout card = card();
        card.setClickable(true);
        card.setFocusable(true);
        card.setContentDescription(t("live_stats"));
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                haptic(v);
                showOverviewPage(true);
            }
        });
        card.addView(sectionTitle(t("online_stats").toUpperCase(BanData.localeFor(lang))));
        pressable(card);
        Stats.Model model = statsModel();
        if (statsDataTime(model) > 0) {
            TextView updated = text(t("stats_data_updated")
                    .replace("{time}",
                            fmtDateTime(statsDataTime(model))),
                    12f, pal.sub, false);
            updated.setPaddingRelative(0, dp(6), 0, 0);
            card.addView(updated);
        }
        java.util.Map<String, Object> st = liveStats;
        if (st == null) {
            TextView loading = text(liveStatsError && !statsFetching
                    ? t("stats_load_failed") : t("loading_stats"),
                    13.5f, liveStatsError && !statsFetching
                            ? semRed() : pal.sub, false);
            loading.setPaddingRelative(0, dp(10), 0, dp(2));
            card.addView(loading);
        } else {
            // Same classification as the full Live Stats page:
            // totals row, then Banned / Not Banned / Official
            // WhatsApp Required. App checks belong with app
            // usage on the full page, not in the status row.
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPaddingRelative(0, dp(12), 0, 0);
            row.addView(statBox(fmtCount(model.totalChecks),
                    t("total_checks"), pal.accent),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            LinearLayout.LayoutParams liveB =
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            liveB.setMarginStart(dp(10));
            row.addView(statBox(fmtCount(model.totalUsers),
                    t("total_users"), semViolet()), liveB);
            LinearLayout.LayoutParams liveC =
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            liveC.setMarginStart(dp(10));
            row.addView(statBox(fmtCount(model.appDevices),
                    t("apk_devices"), Ui.chartColor(pal, 5)), liveC);
            card.addView(row);
            LinearLayout row2 = new LinearLayout(this);
            row2.setOrientation(LinearLayout.HORIZONTAL);
            row2.setPaddingRelative(0, dp(10), 0, 0);
            row2.addView(statBox(fmtCount(model.banned),
                    t("banned"), semRed()),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            LinearLayout.LayoutParams liveE =
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            liveE.setMarginStart(dp(10));
            row2.addView(statBox(fmtCount(model.notBanned),
                    t("not_banned"), semGreen()), liveE);
            LinearLayout.LayoutParams liveF =
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            liveF.setMarginStart(dp(10));
            row2.addView(statBox(fmtCount(model.blocked),
                    t("official_required"), semAmber()), liveF);
            card.addView(row2);
        }
        int queued = store.checkQueue().size();
        if (queued > 0) {
            TextView q = text(t("earlier_checks_pending")
                    .replace("{n}", String.valueOf(queued)),
                    13f, pal.accent, true);
            q.setPaddingRelative(0, dp(10), 0, 0);
            card.addView(q);
        }
        addCard(pageCol, card, 14);
    }

    private void fetchLiveStats() {
        fetchLiveStats(false, null);
    }

    private void fetchLiveStats(boolean force,
                                final Runnable onDone) {
        onlineNow = Report.online(this);
        if (!onlineNow) {
            if (onDone != null) onDone.run();
            return;
        }
        long now = System.currentTimeMillis();
        if (statsFetching || (!force
                && now - lastStatsFetchAt < 60000L)) {
            if (onDone != null) onDone.run();
            return;
        }
        statsFetching = true;
        lastStatsFetchAt = now;
        new Thread(new Runnable() {
            @Override public void run() {
                final java.util.Map<String, Object> st =
                        Report.fetchStats();
                ui.post(new Runnable() {
                    @Override public void run() {
                        statsFetching = false;
                        liveStatsError = st == null;
                        captureScrollState();
                        if (st != null) {
                            liveStats = st;
                            liveStatsFetchedAt =
                                    System.currentTimeMillis();
                            if (page == PAGE_TABS && tab == TAB_HOME
                                    && !checking && !bulkRunning) {
                                showTab(TAB_HOME, false);
                            } else if (page == PAGE_OVERVIEW
                                    && !checking && !bulkRunning) {
                                showOverviewPage(false);
                            }
                        } else if (page == PAGE_OVERVIEW
                                && !checking && !bulkRunning) {
                            showOverviewPage(false);
                        } else if (page == PAGE_TABS
                                && tab == TAB_HOME && !checking
                                && !bulkRunning) {
                            showTab(TAB_HOME, false);
                        } else {
                            pendingScrollY = -1;
                            pendingListIndex = -1;
                        }
                        if (onDone != null) onDone.run();
                    }
                });
            }
        }, "live-stats").start();
    }

    private void reportInstallOnce() {
        if (store.installReported()) return;
        new Thread(new Runnable() {
            @Override public void run() {
                java.util.Map<String, Object> m = Report.base(
                        MainActivity.this, store, lang, currentVersionName(), "install");
                if (Report.send(m)) store.setInstallReported();
            }
        }, "report-install").start();
    }

    private void reportCheck(final Store.Entry entry, final String source) {
        new Thread(new Runnable() {
            @Override public void run() {
                java.util.Map<String, Object> m = Report.base(
                        MainActivity.this, store, lang, currentVersionName(), "check");
                m.put("checkedNumber", entry.phone);
                m.put("result", entry.status);
                m.put("checkedCountry", entry.countryName);
                m.put("checkedAt", entry.checkedAt);
                m.put("checkSource", source);
                m.put("needOfficialWa", entry.needOfficialWa);
                m.put("favorite", store.isFavorite(entry.phone));
                if (entry.banInfo != null && !entry.banInfo.isEmpty()) {
                    m.put("banInfo", new java.util.LinkedHashMap<>(entry.banInfo));
                }
                Report.send(m);
            }
        }, "report-check").start();
    }

    /**
     * Legacy migration only: checks queued by older builds run
     * once when validated online. Failures keep the remaining
     * items stored and surfaced — never dropped silently.
     */
    private void processLegacyQueue() {
        final java.util.List<String> queue = store.checkQueue();
        if (!OnlineGate.runLegacyQueue(Report.online(this),
                queue.size()) || legacyQueueRunning) return;
        legacyQueueRunning = true;
        new Thread(new Runnable() {
            @Override public void run() {
                int completed = 0;
                for (String digits : queue) {
                    if (!Report.online(MainActivity.this)) break;
                    try {
                        Checker.Result r =
                                Checker.checkWithRetry(digits);
                        Store.Entry entry = store.addResult(r);
                        TelegramSync.requestSyncDebounced(
                                MainActivity.this);
                        reportCheck(entry, "legacy_queue");
                        store.setCheckQueue(
                                OfflineCache.legacyDequeue(
                                        store.checkQueue(), digits));
                        completed++;
                    } catch (Exception e) {
                        break;
                    }
                }
                final int doneCount = completed;
                ui.post(new Runnable() {
                    @Override public void run() {
                        legacyQueueRunning = false;
                        if (doneCount > 0) {
                            Notify.postQueueDone(MainActivity.this,
                                    doneCount);
                            toast(t("earlier_checks_done")
                                    .replace("{n}",
                                            String.valueOf(doneCount)));
                        }
                        updateGate();
                        if (doneCount > 0 && page == PAGE_TABS
                                && !checking && !bulkRunning) {
                            showTab(tab, false);
                        }
                    }
                });
            }
        }, "legacy-checks").start();
    }

    private void playResultSound(Store.Entry entry) {
        if (!store.sound()) return;
        try {
            android.media.ToneGenerator tg = new android.media.ToneGenerator(
                    android.media.AudioManager.STREAM_NOTIFICATION, 55);
            if (entry == null || "unknown".equals(entry.status)) {
                tg.release();
                return;
            }
            boolean banned = "banned".equals(entry.status)
                    || "blocked".equals(entry.status);
            tg.startTone(banned
                    ? android.media.ToneGenerator.TONE_PROP_NACK
                    : android.media.ToneGenerator.TONE_PROP_ACK, 180);
            ui.postDelayed(new Runnable() {
                @Override public void run() { tg.release(); }
            }, 400);
        } catch (Exception ignored) {}
    }
}
