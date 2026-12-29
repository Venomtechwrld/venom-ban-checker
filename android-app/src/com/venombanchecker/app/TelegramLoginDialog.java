package com.venombanchecker.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * In-app Telegram Login: a full-screen dialog whose WebView is a
 * blank page hosted at the trusted check origin
 * (loadDataWithBaseURL — the check website itself is never
 * fetched, loaded or shown), injects the Telegram Login widget
 * the same way the website runs it, and captures the resulting
 * id_token alone through a one-shot JS bridge. The decoded user
 * object never crosses the bridge, no website session is
 * created, and no bot chat is opened. The widget's own popup
 * (Telegram's oauth host) is hosted as a child WebView in the
 * same dialog; every other navigation is refused, except the
 * oauth page's own "Open Telegram" deep link (tg://, intent://
 * wrapping one, or https://t.me/…), which is handed to the
 * Telegram app while this dialog and its popup stay alive
 * underneath, so confirming there and coming back lets the
 * oauth page finish and deliver the token. The token is taken
 * from the widget callback, from Telegram's auth_result
 * postMessage (caught by origin, not event.source), or from a
 * callback redirect to the check host, which is intercepted
 * before it can load; on success the dialog closes at once and
 * the app syncs — the website is never the landing page.
 */
final class TelegramLoginDialog {
    interface Callback {
        /** A shape-valid id_token from the trusted page. */
        void onIdToken(String idToken);
        /** Login could not run/finish; show the standard failure. */
        void onError();
    }

    private final Activity activity;
    private final Ui.Palette pal;
    private final String title;
    private final String waiting;
    private final String cancelLabel;
    private final String retryLabel;
    private final String lang;
    private final Callback callback;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private Dialog dialog;
    private FrameLayout container;
    private WebView webView;
    private WebView popupView;
    private View overlay;
    private View overlaySpinner;
    private TextView retryButton;
    private ProgressBar progress;
    private boolean finished;
    private boolean injected;
    // Set when the blank login page finished loading on the
    // trusted check origin and the widget script was injected.
    // Token acceptance trusts this recorded state, not a fresh
    // webView.getUrl() on a data-loaded page (version-dependent:
    // about:blank/null/base URL), which could terminally reject
    // every captured token.
    private boolean trustedPage;
    private boolean widgetReady;

    TelegramLoginDialog(Activity activity, Ui.Palette pal,
                        String title, String waiting,
                        String cancelLabel, String retryLabel,
                        String lang, Callback callback) {
        this.activity = activity;
        this.pal = pal;
        this.title = title;
        this.waiting = waiting;
        this.cancelLabel = cancelLabel;
        this.retryLabel = retryLabel;
        this.lang = lang;
        this.callback = callback;
    }

    private int dp(int value) {
        return Math.round(value
                * activity.getResources().getDisplayMetrics().density);
    }

    void show() {
        if (dialog != null && dialog.isShowing()) return;
        finished = false;
        injected = false;
        trustedPage = false;
        widgetReady = false;

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(pal.bgMid);

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPaddingRelative(dp(20), dp(14), dp(8), dp(10));
        TextView titleView = new TextView(activity);
        titleView.setText(title);
        titleView.setTextSize(17f);
        titleView.setTextColor(pal.text);
        titleView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        header.addView(titleView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(activity);
        close.setText("×");
        close.setTextSize(26f);
        close.setTextColor(pal.sub);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription(cancelLabel);
        close.setFocusable(true);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dismiss(); }
        });
        header.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(header);

        progress = new ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        root.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        container = new FrameLayout(activity);
        webView = new WebView(activity);
        configure(webView, true);
        webView.addJavascriptInterface(new Bridge(), "VenomTelegramLogin");
        webView.setWebViewClient(new MainClient());
        webView.setWebChromeClient(new MainChromeClient());
        container.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // The login page underneath is blank; this cover is the
        // waiting state, and becomes the Try again path if the
        // popup was blocked or closed without a token. The check
        // website is never revealed as a fallback.
        LinearLayout cover = new LinearLayout(activity);
        cover.setOrientation(LinearLayout.VERTICAL);
        cover.setGravity(Gravity.CENTER);
        cover.setBackgroundColor(pal.bgMid);
        cover.setClickable(true);
        ProgressBar spinner = new ProgressBar(activity);
        spinner.setIndeterminate(true);
        overlaySpinner = spinner;
        cover.addView(spinner,
                new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView waitingView = new TextView(activity);
        waitingView.setText(waiting);
        waitingView.setTextSize(15f);
        waitingView.setTextColor(pal.sub);
        waitingView.setGravity(Gravity.CENTER);
        waitingView.setPadding(dp(24), dp(16), dp(24), 0);
        cover.addView(waitingView);
        retryButton = new TextView(activity);
        retryButton.setText(retryLabel);
        retryButton.setTextSize(16f);
        retryButton.setTextColor(pal.text);
        retryButton.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        retryButton.setGravity(Gravity.CENTER);
        retryButton.setPadding(dp(28), dp(14), dp(28), dp(14));
        retryButton.setVisibility(View.GONE);
        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { retryLogin(); }
        });
        LinearLayout.LayoutParams retryParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        retryParams.topMargin = dp(20);
        cover.addView(retryButton, retryParams);
        overlay = cover;
        container.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        root.addView(container, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnKeyListener(new android.content.DialogInterface
                .OnKeyListener() {
            @Override public boolean onKey(
                    android.content.DialogInterface d, int keyCode,
                    KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_BACK
                        && event.getAction() == KeyEvent.ACTION_UP) {
                    if (popupView != null) {
                        if (popupView.canGoBack()) popupView.goBack();
                        else {
                            closePopup();
                            showRetry();
                        }
                    } else {
                        dismiss();
                    }
                    return true;
                }
                return false;
            }
        });
        dialog.setOnDismissListener(new android.content.DialogInterface
                .OnDismissListener() {
            @Override public void onDismiss(
                    android.content.DialogInterface d) {
                destroyViews();
            }
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dialog.show();
        // Blank page at the trusted check origin: the widget
        // registers that origin/path as its redirect URI, but the
        // check website itself is never fetched or shown.
        webView.loadDataWithBaseURL(Secrets.checkLoginUrl(),
                SyncCore.loginPageHtml(), "text/html", "UTF-8", null);
    }

    boolean isShowing() {
        return dialog != null && dialog.isShowing();
    }

    void dismiss() {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }

    /**
     * Host activity resumed (e.g. back from confirming in the
     * Telegram app): wake the WebViews so the oauth page's own
     * polling/focus handling can complete the login and fire the
     * widget callback. The pages are never reloaded — that would
     * restart the auth request the user just confirmed.
     */
    void onHostResume() {
        if (!isShowing() || finished) return;
        if (webView != null) webView.onResume();
        if (popupView != null) {
            popupView.onResume();
            popupView.requestFocus();
        }
    }

    /**
     * Hand a Telegram deep link to the Telegram app. Returns true
     * when the link was a Telegram deep link (handled here, never
     * loaded in a WebView). If no Telegram app accepts it, the
     * dialog stays open on the oauth page so its QR option and
     * retry remain available instead of a dead end.
     */
    private boolean openTelegramDeepLink(String url) {
        if (!SyncCore.telegramDeepLink(url)) return false;
        String target = url.trim();
        try {
            if (target.regionMatches(true, 0, "intent:", 0, 7)) {
                Intent intent = Intent.parseUri(
                        target, Intent.URI_INTENT_SCHEME);
                // Classifier already vetted scheme/package; never
                // honour an explicit component from the page.
                intent.setComponent(null);
                intent.setSelector(null);
                intent.setAction(Intent.ACTION_VIEW);
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
                try {
                    activity.startActivity(intent);
                    return true;
                } catch (ActivityNotFoundException e) {
                    String fallback = intent.getStringExtra(
                            "browser_fallback_url");
                    if (fallback != null
                            && SyncCore.telegramDeepLink(fallback)
                            && !fallback.equals(target)) {
                        return openTelegramDeepLink(fallback);
                    }
                    Uri data = intent.getData();
                    if (data != null) {
                        return openTelegramDeepLink(data.toString());
                    }
                    return true;
                }
            }
            Uri uri = Uri.parse(target);
            String[] packages = {null, "org.telegram.messenger",
                    "org.telegram.messenger.web"};
            for (String pkg : packages) {
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                    intent.addCategory(Intent.CATEGORY_BROWSABLE);
                    if (pkg != null) intent.setPackage(pkg);
                    activity.startActivity(intent);
                    return true;
                } catch (ActivityNotFoundException e) {
                    // Try the next Telegram package / generic handler.
                }
            }
            // No Telegram app: tg://resolve?domain=<name> still has
            // a web form a browser can open (and app-link back).
            if ("tg".equalsIgnoreCase(uri.getScheme())
                    && "resolve".equalsIgnoreCase(uri.getHost())) {
                String domain = uri.getQueryParameter("domain");
                if (domain != null
                        && domain.matches("[A-Za-z0-9_]{3,64}")) {
                    try {
                        activity.startActivity(new Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://t.me/" + domain)));
                    } catch (ActivityNotFoundException ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
            // Malformed deep link: stay on the oauth page (QR/retry).
        }
        return true;
    }

    private void destroyViews() {
        ui.removeCallbacksAndMessages(null);
        closePopup();
        if (webView != null) {
            webView.stopLoading();
            webView.removeJavascriptInterface("VenomTelegramLogin");
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            if (container != null) container.removeView(webView);
            webView.destroy();
            webView = null;
        }
        popupView = null;
        overlay = null;
        overlaySpinner = null;
        retryButton = null;
        progress = null;
        container = null;
        dialog = null;
    }

    private void configure(WebView view, boolean multipleWindows) {
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setSupportMultipleWindows(multipleWindows);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(
                WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        if (Build.VERSION.SDK_INT >= 26) {
            settings.setSafeBrowsingEnabled(true);
        }
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        // The oauth popup is top-level in its child WebView, so
        // its cookies are first-party; no third-party cookies.
        cookies.setAcceptThirdPartyCookies(view, false);
    }

    private boolean trustedCheck(String url) {
        return SyncCore.trustedHttpsUrl(url, Secrets.checkLoginHost());
    }

    private boolean trustedPopup(String url) {
        return trustedCheck(url)
                || SyncCore.trustedHttpsUrl(
                        url, Secrets.telegramOauthHost());
    }

    /**
     * Popup blocked/closed with no token yet: waiting cover with
     * Try again (reopens the widget on the blank login page).
     * The check website is never shown as the retry surface.
     */
    private void showRetry() {
        if (finished) return;
        if (overlay != null) overlay.setVisibility(View.VISIBLE);
        if (overlaySpinner != null) {
            overlaySpinner.setVisibility(View.GONE);
        }
        if (retryButton != null) {
            retryButton.setVisibility(View.VISIBLE);
        }
        if (progress != null) progress.setVisibility(View.GONE);
    }

    private void showWaiting() {
        if (overlay != null) overlay.setVisibility(View.VISIBLE);
        if (overlaySpinner != null) {
            overlaySpinner.setVisibility(View.VISIBLE);
        }
        if (retryButton != null) {
            retryButton.setVisibility(View.GONE);
        }
    }

    private void retryLogin() {
        if (finished || webView == null) return;
        widgetReady = false;
        showWaiting();
        webView.evaluateJavascript(
                "window.__venomAppLoginRetry"
                        + "&&window.__venomAppLoginRetry()", null);
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (!finished && !widgetReady && popupView == null) {
                    showRetry();
                }
            }
        }, 40000L);
    }

    /**
     * A navigation/request to the check host is the login
     * callback leg (Telegram redirecting instead of answering by
     * postMessage): take any id_token it carries, close and sync,
     * and never let the check website load in either WebView.
     * Returns true when the URL was on the check host (handled).
     * Safe to call off the UI thread (shouldInterceptRequest).
     */
    private boolean interceptCheckCallback(final String url) {
        if (!trustedCheck(url)) return false;
        final String idToken = SyncCore.callbackIdToken(
                url, Secrets.checkLoginHost());
        ui.post(new Runnable() {
            @Override public void run() {
                if (finished) return;
                if (idToken != null) {
                    succeed(idToken);
                } else {
                    closePopup();
                    showRetry();
                }
            }
        });
        return true;
    }

    private static WebResourceResponse emptyResponse() {
        return new WebResourceResponse("text/html", "UTF-8",
                new java.io.ByteArrayInputStream(new byte[0]));
    }

    /** Terminal failure: close and report once. */
    private void fail() {
        if (finished) return;
        finished = true;
        dismiss();
        callback.onError();
    }

    private void succeed(final String idToken) {
        if (finished) return;
        finished = true;
        dismiss();
        callback.onIdToken(idToken);
    }

    /**
     * The only bridge surface. It receives the id_token alone, or
     * a short widget error string; user/profile data from the
     * widget callback is never read or passed across.
     */
    private final class Bridge {
        @JavascriptInterface
        public void onIdToken(final String idToken) {
            ui.post(new Runnable() {
                @Override public void run() {
                    // Accept only from the trusted page, in the
                    // exact JWT shape, once.
                    if (finished || webView == null || !trustedPage
                            || !SyncCore.validIdToken(idToken)) {
                        // Not terminal: a token may still arrive
                        // via the callback intercept; offer retry
                        // instead of closing with a failure toast.
                        showRetry();
                        return;
                    }
                    succeed(idToken);
                }
            });
        }

        /** Widget initialized with our callback and opened. */
        @JavascriptInterface
        public void onWidgetReady() {
            ui.post(new Runnable() {
                @Override public void run() {
                    if (finished) return;
                    widgetReady = true;
                    // No popup shortly after open = it was blocked:
                    // offer Try again on the waiting cover instead
                    // of revealing any web page.
                    ui.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (!finished && popupView == null) {
                                showRetry();
                            }
                        }
                    }, 800L);
                }
            });
        }

        @JavascriptInterface
        public void onError(final String error) {
            ui.post(new Runnable() {
                @Override public void run() {
                    if (finished) return;
                    // No widget error is terminal: popup_closed,
                    // no_id_token and friends can race a token
                    // that is still on its way, and Try again
                    // reopens the widget. A late token still wins
                    // via succeed(), which sets finished first.
                    closePopup();
                    showRetry();
                }
            });
        }
    }

    private final class MainClient extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(
                WebView view, WebResourceRequest request) {
            String url = request.getUrl() == null ? null
                    : request.getUrl().toString();
            // Main frame never navigates: it is the blank login
            // page. A check-host URL is the callback leg —
            // intercept its id_token, never load the website. A
            // Telegram deep link opens the Telegram app while this
            // dialog stays alive for the callback.
            if (openTelegramDeepLink(url)) return true;
            interceptCheckCallback(url);
            return true;
        }

        @Override public WebResourceResponse shouldInterceptRequest(
                WebView view, WebResourceRequest request) {
            String url = request.getUrl() == null ? null
                    : request.getUrl().toString();
            // Server redirects skip shouldOverrideUrlLoading, so
            // also stop any check-host document request here: the
            // check website never loads in the app.
            if (request.isForMainFrame()
                    && interceptCheckCallback(url)) {
                return emptyResponse();
            }
            return null;
        }

        @Override public void onPageFinished(WebView view, String url) {
            if (finished || !trustedCheck(url)) return;
            trustedPage = true;
            if (!injected) {
                injected = true;
                String script = SyncCore.widgetInjectionScript(
                        Secrets.telegramLoginClientId(),
                        Secrets.telegramLoginScriptUrl(), lang);
                if (script == null) {
                    fail();
                    return;
                }
                view.evaluateJavascript(script, null);
                // The cover stays until the widget reports ready
                // (its callback is ours by then); a page whose
                // widget never arrives fails instead of hanging.
                // Once ready there is no timeout: the user may
                // take as long as they need in the popup.
                ui.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (!finished && !widgetReady
                                && popupView == null) {
                            fail();
                        }
                    }
                }, 40000L);
            }
        }

        @Override public void onReceivedError(WebView view,
                WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame()) fail();
        }

        @Override public void onReceivedSslError(WebView view,
                SslErrorHandler handler,
                android.net.http.SslError error) {
            handler.cancel();
            fail();
        }
    }

    private final class MainChromeClient extends WebChromeClient {
        @Override public boolean onCreateWindow(WebView view,
                boolean isDialog, boolean isUserGesture,
                Message resultMsg) {
            if (finished || container == null) return false;
            closePopup();
            popupView = new WebView(activity);
            configure(popupView, false);
            // No JS bridge in the popup: only the trusted page's
            // widget callback may hand the token to the app.
            popupView.setWebViewClient(new PopupClient());
            popupView.setWebChromeClient(new PopupChromeClient());
            container.addView(popupView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            if (progress != null) {
                progress.setVisibility(View.VISIBLE);
            }
            WebView.WebViewTransport transport =
                    (WebView.WebViewTransport) resultMsg.obj;
            transport.setWebView(popupView);
            resultMsg.sendToTarget();
            return true;
        }

        @Override public void onProgressChanged(WebView view,
                int newProgress) {
            if (progress != null && popupView == null) {
                progress.setVisibility(newProgress >= 100
                        ? View.GONE : View.VISIBLE);
            }
        }
    }

    private final class PopupClient extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(
                WebView view, WebResourceRequest request) {
            String url = request.getUrl() == null ? null
                    : request.getUrl().toString();
            // Telegram's oauth host only. The return leg to the
            // check host is intercepted for its id_token and
            // never loaded — the website is not the landing
            // page. The "Open Telegram" button's tg:// /
            // intent:// / t.me link opens the Telegram app; this
            // popup stays alive underneath so its polling
            // completes the login when the user returns.
            if (openTelegramDeepLink(url)) return true;
            if (interceptCheckCallback(url)) return true;
            return !trustedPopup(url);
        }

        @Override public WebResourceResponse shouldInterceptRequest(
                WebView view, WebResourceRequest request) {
            String url = request.getUrl() == null ? null
                    : request.getUrl().toString();
            // A server redirect back to the check host skips
            // shouldOverrideUrlLoading; stop the document request
            // itself so the check website never loads here.
            if (request.isForMainFrame()
                    && interceptCheckCallback(url)) {
                return emptyResponse();
            }
            return null;
        }

        @Override public void onPageFinished(WebView view, String url) {
            if (progress != null) progress.setVisibility(View.GONE);
        }

        @Override public void onReceivedError(WebView view,
                WebResourceRequest request, WebResourceError error) {
            String url = request.getUrl() == null ? null
                    : request.getUrl().toString();
            if (SyncCore.telegramDeepLink(url)) return;
            if (request.isForMainFrame() && !finished) {
                // Try again on the waiting cover, not a dead end.
                closePopup();
                showRetry();
            }
        }

        @Override public void onReceivedSslError(WebView view,
                SslErrorHandler handler,
                android.net.http.SslError error) {
            handler.cancel();
            fail();
        }
    }

    private final class PopupChromeClient extends WebChromeClient {
        @Override public void onCloseWindow(WebView window) {
            closePopup();
            // Telegram closes the popup right after answering;
            // give the auth_result message/callback a moment to
            // land (succeed() dismisses) before offering retry.
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    if (!finished && popupView == null) showRetry();
                }
            }, 1200L);
        }
    }

    private void closePopup() {
        if (popupView == null) return;
        WebView popup = popupView;
        popupView = null;
        popup.stopLoading();
        popup.setWebChromeClient(null);
        popup.setWebViewClient(null);
        if (container != null) container.removeView(popup);
        popup.destroy();
    }
}
