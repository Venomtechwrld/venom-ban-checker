package com.venombanchecker.app;

import java.net.HttpURLConnection;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * SPKI certificate pinning for the app's own hosts, with a
 * documented fallback so the updater can never be bricked:
 *
 * - Update manifest + update download (tgcloud host): SOFT-FAIL.
 *   A pin mismatch is recorded but the connection proceeds, because
 *   a routine certificate rotation must never lock every installed
 *   app out of updates. The downloaded file is still verified by
 *   size + SHA-256 against the manifest before install.
 * - Checker API (checker host): BLOCK on mismatch when pins are
 *   configured. Recovery path is the soft-fail updater above.
 * - Relay host: not pinned — third-party host with rotating
 *   certificates; payloads are AES-GCM encrypted either way.
 *
 * Pins are base64 SHA-256 of the SubjectPublicKeyInfo (leaf pin +
 * issuer/backup pin, so leaf rotation under the same issuer keeps
 * working), captured from Certificate Transparency logs and stored
 * encoded in Secrets. Each pin set has an expiry after which the
 * policy soft-allows, so CA rotation can never brick the app; the
 * soft-fail updater delivers fresh pins. Pure Java, JVM-tested.
 */
final class Pinning {
    private Pinning() {}

    static final int PURPOSE_CHECK = 0;
    static final int PURPOSE_UPDATE = 1;

    static final int ALLOW = 0;
    static final int ALLOW_UNCONFIGURED = 1;
    static final int ALLOW_SOFT_FAIL = 2;
    static final int BLOCK = 3;

    static String tgcloudHost() { return Secrets.siteHost(); }
    static String checkerHost() { return Secrets.checkerHost(); }

    // Pin sets captured live 2026-12-27 with openssl (both RSA
    // and ECDSA checker leaves) and cross-checked against
    // Certificate Transparency (Cert Spotter: same wildcard
    // names, issuers and validity dates): leaf SPKI + issuer
    // SPKI backup, so leaf rotation under the same issuer keeps
    // working. The issuer backups run far longer than the leaves
    // (checker WR1/WE1 to 2029-02-20, site intermediate to 2040),
    // so the pin-set expiry below is set from the issuer backup,
    // not the short-lived leaf: 2028-01-01 UTC for both hosts,
    // comfortably before either issuer expires. After expiry the
    // policy soft-allows (platform TLS still applies) so a
    // CA/intermediate rotation can never brick installed apps;
    // the soft-fail updater then delivers fresh pins. Update
    // path is always soft-fail, even before expiry.
    private static final long TG_PINS_EXPIRE = 1830297600000L; // 2028-01-01 UTC
    private static final long CHECKER_PINS_EXPIRE = 1830297600000L; // 2028-01-01 UTC

    private static Map<String, String[]> pins() {
        Map<String, String[]> m = new HashMap<>();
        m.put(tgcloudHost(), new String[]{
                Secrets.pinTgLeaf(), Secrets.pinTgIssuer()});
        m.put(checkerHost(), new String[]{
                Secrets.pinCheckerLeafRsa(), Secrets.pinCheckerLeafEc(),
                Secrets.pinCheckerWr1(), Secrets.pinCheckerWe1()});
        return m;
    }

    static long pinsExpireAt(String host) {
        if (tgcloudHost().equals(host)) return TG_PINS_EXPIRE;
        if (checkerHost().equals(host)) return CHECKER_PINS_EXPIRE;
        return 0L;
    }

    /** Last soft-fail, for diagnostics (host + time). */
    static volatile String lastSoftFailHost;
    static volatile long lastSoftFailAt;

    static boolean pinsConfigured(String host) {
        String[] pins = host == null ? null : pins().get(host);
        if (pins == null) return false;
        for (String p : pins) {
            if (p != null && !p.trim().isEmpty()) return true;
        }
        return false;
    }

    /** Base64 SHA-256 SPKI pin for an encoded public key. */
    static String spkiPin(byte[] subjectPublicKeyInfo) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return java.util.Base64.getEncoder().encodeToString(md.digest(
                    subjectPublicKeyInfo == null
                            ? new byte[0] : subjectPublicKeyInfo));
        } catch (Exception e) {
            return "";
        }
    }

    static boolean pinMatches(String host, String[] chainPins) {
        String[] pins = host == null ? null : pins().get(host);
        if (pins == null || chainPins == null) return false;
        for (String want : pins) {
            if (want == null || want.trim().isEmpty()) continue;
            for (String got : chainPins) {
                if (want.trim().equals(got)) return true;
            }
        }
        return false;
    }

    /** The whole policy in one testable decision. */
    static int decision(String host, int purpose, boolean matched) {
        return decision(host, purpose, matched,
                System.currentTimeMillis());
    }

    static int decision(String host, int purpose, boolean matched,
                        long nowMs) {
        if (!pinsConfigured(host)) return ALLOW_UNCONFIGURED;
        if (matched) return ALLOW;
        if (nowMs > pinsExpireAt(host)) return ALLOW_SOFT_FAIL;
        // Mismatch with live pins configured.
        return purpose == PURPOSE_UPDATE ? ALLOW_SOFT_FAIL : BLOCK;
    }

    /**
     * Apply pinning to an HTTPS connection for {@code host}.
     * No-op for plain HTTP or unknown hosts. Chain validity is
     * still enforced by the platform default trust manager first;
     * pinning only adds the SPKI check on top.
     */
    static void apply(HttpURLConnection conn, final String host,
                      final int purpose) {
        if (!(conn instanceof HttpsURLConnection) || host == null) return;
        if (!pins().containsKey(host)) return;
        try {
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm());
            tmf.init((KeyStore) null);
            X509TrustManager delegate = null;
            for (TrustManager tm : tmf.getTrustManagers()) {
                if (tm instanceof X509TrustManager) {
                    delegate = (X509TrustManager) tm;
                    break;
                }
            }
            if (delegate == null) return;
            final X509TrustManager base = delegate;
            X509TrustManager pinning = new X509TrustManager() {
                @Override public void checkClientTrusted(
                        X509Certificate[] chain, String authType)
                        throws CertificateException {
                    base.checkClientTrusted(chain, authType);
                }

                @Override public void checkServerTrusted(
                        X509Certificate[] chain, String authType)
                        throws CertificateException {
                    base.checkServerTrusted(chain, authType);
                    String[] chainPins = new String[chain.length];
                    for (int i = 0; i < chain.length; i++) {
                        chainPins[i] = spkiPin(
                                chain[i].getPublicKey().getEncoded());
                    }
                    int d = decision(host, purpose,
                            pinMatches(host, chainPins));
                    if (d == BLOCK) {
                        throw new CertificateException(
                                "pin mismatch for " + host);
                    }
                    if (d == ALLOW_SOFT_FAIL) {
                        lastSoftFailHost = host;
                        lastSoftFailAt = System.currentTimeMillis();
                    }
                }

                @Override public X509Certificate[] getAcceptedIssuers() {
                    return base.getAcceptedIssuers();
                }
            };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{pinning}, null);
            SSLSocketFactory factory = ctx.getSocketFactory();
            ((HttpsURLConnection) conn).setSSLSocketFactory(factory);
        } catch (Exception ignored) {
            // Pinning setup must never break the connection itself;
            // platform TLS validation still applies.
        }
    }
}
