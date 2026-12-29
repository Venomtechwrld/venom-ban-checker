package com.venombanchecker.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * In-app updater (v3.2+). The app reads a small version manifest from
 * the owner's own domain; when a newer build exists it offers the
 * update on open (forced when the installed build is too old), in
 * Settings via "Check for Updates", downloads the update inside the app,
 * verifies size + SHA-256 against the manifest, then hands it to
 * Android's installer (which still asks the user to confirm).
 *
 * Pure Java (no Android imports) so manifest parsing, the
 * forced/optional decision, remind throttling and hash verification
 * are unit-tested on a plain JVM.
 */
final class Updater {
    static final String MANIFEST_URL =
            Secrets.manifestUrl();
    static final String USER_AGENT = "VenomBanChecker-Android/5.5.2";

    // v5.2.0 immediacy: check on EVERY launch (no 6h throttle),
    // popup the moment the intro ends, Later lasts only for this
    // session (no 24h dismissal — next open popups again), and an
    // hourly recheck runs while the app stays open.
    static final long HOURLY_RECHECK_MS = 60L * 60L * 1000L;
    /** Total download deadline: a slow drip can never hang forever. */
    static final long DOWNLOAD_DEADLINE_MS = 10L * 60L * 1000L;
    static final long MANIFEST_DEADLINE_MS = 30L * 1000L;

    static final int DECISION_NONE = 0;
    static final int DECISION_OPTIONAL = 1;
    static final int DECISION_FORCED = 2;

    // What to do when an update is found (v3.4 auto-download).
    static final int ACTION_MANUAL_POPUP = 0;   // classic Download Update popup
    static final int ACTION_AUTO_DOWNLOAD = 1;  // download quietly on Wi-Fi
    static final int ACTION_READY = 2;          // verified file already on device

    // What's New first-open behaviour (v3.4).
    static final int WHATS_NEW_NONE = 0;       // already seen this version
    static final int WHATS_NEW_SHOW = 1;       // updated: show once
    static final int WHATS_NEW_SKIP_MARK = 2;  // fresh install: mark seen, skip

    private Updater() {}

    static final class Manifest {
        int latestVersionCode;
        String latestVersionName;
        int minSupportedVersionCode;
        String apkUrl;
        long apkSize;
        String apkSha256;
        String releaseNotes;
        boolean mandatory;
        /** Optional highlight bullets for the What's New screen. */
        List<String> whatsNew = new ArrayList<>();
    }

    interface ProgressListener {
        void onProgress(long downloaded, long total);
    }

    // ---------- manifest parsing (defensive: null on anything odd) ----------

    static Manifest parseManifest(String text) {
        if (text == null || text.length() > 65536) return null;
        Map<String, Object> m;
        try {
            m = Json.obj(Json.parse(text));
        } catch (Exception e) {
            return null;
        }
        if (m == null) return null;
        Manifest out = new Manifest();
        out.latestVersionCode = intField(m, "latestVersionCode", -1);
        out.latestVersionName = cleanText(Json.str(m, "latestVersionName"), 32);
        out.minSupportedVersionCode = intField(m, "minSupportedVersionCode", 0);
        out.apkUrl = Json.str(m, "apkUrl");
        out.apkSize = longField(m, "apkSize", -1);
        String sha = Json.str(m, "apkSha256");
        out.apkSha256 = sha == null ? null : sha.trim().toLowerCase(java.util.Locale.ENGLISH);
        out.releaseNotes = cleanText(Json.str(m, "releaseNotes"), 500);
        Boolean mandatory = Json.bool(m, "mandatory");
        out.mandatory = mandatory != null && mandatory;
        out.whatsNew = parseWhatsNew(m.get("whatsNew"));

        if (out.latestVersionCode <= 0) return null;
        if (out.latestVersionName == null || out.latestVersionName.isEmpty()) return null;
        if (out.minSupportedVersionCode < 0) return null;
        if (out.apkUrl == null || !out.apkUrl.startsWith("https://")
                || out.apkUrl.length() > 512) return null;
        if (out.apkSize <= 0 || out.apkSize > 200L * 1024L * 1024L) return null;
        if (!isSha256(out.apkSha256)) return null;
        if (out.releaseNotes == null) out.releaseNotes = "";
        return out;
    }

    private static int intField(Map<String, Object> m, String k, int fallback) {
        Object v = m.get(k);
        if (!(v instanceof Number)) return fallback;
        double d = ((Number) v).doubleValue();
        if (d != Math.floor(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
            return fallback;
        }
        return (int) d;
    }

    private static long longField(Map<String, Object> m, String k, long fallback) {
        Object v = m.get(k);
        if (!(v instanceof Number)) return fallback;
        double d = ((Number) v).doubleValue();
        if (d != Math.floor(d)) return fallback;
        return ((Number) v).longValue();
    }

    private static String cleanText(String s, int maxLen) {
        if (s == null) return null;
        String t = s.replaceAll("[\\u0000-\\u001F\\u007F]", " ").trim();
        if (t.length() > maxLen) t = t.substring(0, maxLen).trim();
        return t;
    }

    static boolean isSha256(String s) {
        if (s == null || s.length() != 64) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!ok) return false;
        }
        return true;
    }

    // ---------- decisions ----------

    /** NONE when already latest; FORCED when too old / mandatory. */
    static int decision(int currentVersionCode, Manifest m) {
        if (m == null || m.latestVersionCode <= currentVersionCode) {
            return DECISION_NONE;
        }
        if (m.mandatory || currentVersionCode < m.minSupportedVersionCode) {
            return DECISION_FORCED;
        }
        return DECISION_OPTIONAL;
    }

    /** Every launch checks — immediately, in parallel with the intro. */
    static boolean launchCheckDue(long nowMs, long lastCheckMs) {
        return true;
    }

    /** While the app stays open, recheck once an hour. */
    static boolean hourlyRecheckDue(long nowMs, long lastCheckMs) {
        return lastCheckMs <= 0 || nowMs - lastCheckMs >= HOURLY_RECHECK_MS;
    }

    /**
     * Popup decision: forced and manual checks always popup.
     * Optional updates popup unless the user already tapped Later
     * for this exact version in THIS session — dismissal is never
     * persisted, so the next open popups again, and an even newer
     * version popups even within the same session.
     */
    static boolean shouldPopup(int decision, boolean manual,
                               int sessionDismissedVersionCode,
                               int latestVersionCode) {
        if (decision == DECISION_NONE) return false;
        if (manual || decision == DECISION_FORCED) return true;
        return latestVersionCode > sessionDismissedVersionCode;
    }

    /**
     * Defensive whatsNew parsing: a JSON array of short strings.
     * Anything else (absent, wrong type, non-string entries) is
     * ignored, so manifests stay backward compatible both ways —
     * older parsers simply never read the field.
     */
    static List<String> parseWhatsNew(Object raw) {
        List<String> out = new ArrayList<>();
        if (!(raw instanceof List)) return out;
        for (Object item : (List<?>) raw) {
            if (out.size() >= 6) break;
            if (!(item instanceof String)) continue;
            String clean = cleanText((String) item, 160);
            if (clean != null && !clean.isEmpty()) out.add(clean);
        }
        return out;
    }

    /** Highlights to store for the post-update What's New screen. */
    static List<String> highlightsFor(Manifest m) {
        if (m == null) return new ArrayList<>();
        if (m.whatsNew != null && !m.whatsNew.isEmpty()) {
            return new ArrayList<>(m.whatsNew);
        }
        List<String> out = new ArrayList<>();
        if (m.releaseNotes != null && !m.releaseNotes.trim().isEmpty()) {
            out.add(m.releaseNotes.trim());
        }
        return out;
    }

    /**
     * Built-in highlights as I18n keys (translated at display),
     * used when no manifest notes were stored.
     */
    static List<String> builtInWhatsNew(int versionCode) {
        List<String> out = new ArrayList<>();
        if (versionCode >= 33) { // 5.6.0+
            out.add("whats_new_560_1");
            out.add("whats_new_560_2");
            out.add("whats_new_560_3");
        } else if (versionCode >= 32) { // 5.5.10+
            out.add("whats_new_5510_1");
            out.add("whats_new_559_1");
        } else if (versionCode >= 31) { // 5.5.9+
            out.add("whats_new_559_1");
            out.add("whats_new_559_2");
        } else if (versionCode >= 30) { // 5.5.8+
            out.add("whats_new_558_1");
            out.add("whats_new_558_2");
        } else if (versionCode >= 29) { // 5.5.7+
            out.add("whats_new_557_1");
            out.add("whats_new_557_2");
        } else if (versionCode >= 27) { // 5.5.5+
            out.add("whats_new_554_1");
            out.add("whats_new_554_2");
            out.add("whats_new_554_3");
        } else if (versionCode >= 22) { // 5.5.0+
            out.add("whats_new_550_1");
            out.add("whats_new_550_2");
            out.add("whats_new_550_3");
        } else if (versionCode >= 15) {
            out.add("whats_new_generic_1");
            out.add("whats_new_generic_2");
        }
        return out;
    }

    /**
     * Which highlights the What's New screen shows: notes stored
     * from the manifest before install win, then built-in notes,
     * then a clean generic line (never an empty screen).
     */
    static List<String> resolveWhatsNew(List<String> stored, int versionCode) {
        if (stored != null && !stored.isEmpty()) return new ArrayList<>(stored);
        List<String> builtIn = builtInWhatsNew(versionCode);
        if (!builtIn.isEmpty()) return builtIn;
        List<String> generic = new ArrayList<>();
        generic.add("whats_new_generic_1");
        generic.add("whats_new_generic_2");
        return generic;
    }

    /**
     * Once-per-version What's New decision. lastSeen == 0 means the
     * flag was never written: an existing user upgrading from a
     * pre-3.4 build (existingUser true) still gets the screen,
     * while a genuine fresh install skips it and just marks seen.
     */
    static int whatsNewAction(int lastSeenVersionCode, int currentVersionCode,
                              boolean existingUser) {
        if (currentVersionCode <= 0) return WHATS_NEW_NONE;
        if (lastSeenVersionCode >= currentVersionCode) return WHATS_NEW_NONE;
        if (lastSeenVersionCode > 0) return WHATS_NEW_SHOW;
        return existingUser ? WHATS_NEW_SHOW : WHATS_NEW_SKIP_MARK;
    }

    /**
     * Auto-download decision: a verified file already on the device
     * always wins (never re-download); otherwise the update
     * downloads by itself on Wi-Fi or mobile data alike — there is
     * no auto-download setting. The popup shows the progress, then
     * install permission (if needed), then Android's installer.
     */
    static int autoAction(int decision, boolean alreadyDownloaded) {
        if (decision == DECISION_NONE) return ACTION_MANUAL_POPUP;
        if (alreadyDownloaded) return ACTION_READY;
        return ACTION_AUTO_DOWNLOAD;
    }

    /** Version code encoded in an update file name, or -1. */
    static int updateFileVersionCode(String fileName) {
        if (fileName == null) return -1;
        String prefix = "venom-ban-checker-";
        if (!fileName.startsWith(prefix)) return -1;
        String rest = fileName.substring(prefix.length());
        if (rest.endsWith(".apk.part")) {
            rest = rest.substring(0, rest.length() - ".apk.part".length());
        } else if (rest.endsWith(".apk")) {
            rest = rest.substring(0, rest.length() - ".apk".length());
        } else {
            return -1;
        }
        if (rest.isEmpty() || rest.length() > 9) return -1;
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c < '0' || c > '9') return -1;
        }
        try {
            return Integer.parseInt(rest);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Stale update files are cleaned up: anything at or below the
     * installed version, and anything that is not the version we
     * are keeping (keepVersionCode <= 0 keeps future versions).
     */
    static boolean isStaleUpdateFile(String fileName, int currentVersionCode,
                                     int keepVersionCode) {
        return isStaleUpdateFile(fileName, currentVersionCode,
                keepVersionCode, 0);
    }

    /** Cleanup never deletes the active/ready update file. */
    static boolean isStaleUpdateFile(String fileName, int currentVersionCode,
                                     int keepVersionCode,
                                     int activeVersionCode) {
        int v = updateFileVersionCode(fileName);
        if (v < 0) return false;
        if (activeVersionCode > 0 && v == activeVersionCode) return false;
        if (v <= currentVersionCode) return true;
        return keepVersionCode > 0 && v != keepVersionCode;
    }

    // ---------- hashing / verification ----------

    static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toHex(md.digest(data == null ? new byte[0] : data));
        } catch (Exception e) {
            return null;
        }
    }

    static String toHex(byte[] bytes) {
        StringBuilder b = new StringBuilder(bytes.length * 2);
        for (byte v : bytes) {
            b.append(Character.forDigit((v >> 4) & 0xF, 16));
            b.append(Character.forDigit(v & 0xF, 16));
        }
        return b.toString();
    }

    /** SHA-256 of a file on disk, or null. Blocking; call off-main. */
    static String sha256Hex(File file) {
        if (file == null || !file.isFile()) return null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            java.io.FileInputStream in = new java.io.FileInputStream(file);
            try {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            } finally {
                in.close();
            }
            return toHex(md.digest());
        } catch (Exception e) {
            return null;
        }
    }

    /** True when a previously downloaded update file is intact. */
    static boolean isDownloadedVerified(File file, Manifest m) {
        return file != null && m != null && file.isFile()
                && verify(file.length(), sha256Hex(file), m);
    }

    /** A downloaded file is only ever installed when this is true. */
    static boolean verify(long actualSize, String actualSha256, Manifest m) {
        return m != null
                && actualSize == m.apkSize
                && actualSha256 != null
                && actualSha256.equalsIgnoreCase(m.apkSha256);
    }

    // ---------- network (blocking; call off the main thread) ----------

    static Manifest fetchManifest() throws IOException {
        HttpURLConnection conn = null;
        try {
            String url = MANIFEST_URL + "?t=" + System.currentTimeMillis();
            conn = (HttpURLConnection) new URL(url).openConnection();
            // Soft-fail pinning: a cert rotation never bricks updates.
            Pinning.apply(conn, Pinning.tgcloudHost(), Pinning.PURPOSE_UPDATE);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            int http = conn.getResponseCode();
            if (http < 200 || http >= 300) {
                throw new IOException("manifest http " + http);
            }
            String text = readAll(conn.getInputStream(), 65536,
                    MANIFEST_DEADLINE_MS);
            Manifest m = parseManifest(text);
            if (m == null) throw new IOException("manifest invalid");
            return m;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream in, int maxBytes,
                                  long deadlineMs) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long startedNano = System.nanoTime();
        int n;
        while ((n = in.read(buf)) != -1) {
            if ((System.nanoTime() - startedNano) / 1000000L
                    > deadlineMs) {
                throw new IOException("response deadline exceeded");
            }
            out.write(buf, 0, n);
            if (out.size() > maxBytes) throw new IOException("response too large");
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * Download the update to {@code dest}, hashing as it streams.
     * Writes to a .part sibling first and only renames into place
     * after size + SHA-256 match the manifest. On any failure the
     * partial/unverified file is deleted and IOException is thrown —
     * an unverified file is never left installable.
     */
    static File downloadApk(Manifest m, File dest, ProgressListener listener)
            throws IOException {
        File dir = dest.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) {
            throw new IOException("cannot create updates folder");
        }
        File part = new File(dir, dest.getName() + ".part");
        // A stale unverified file for this version must never be
        // installable or reused: every attempt downloads fresh.
        if (dest.exists() && !isDownloadedVerified(dest, m)) {
            dest.delete();
        }
        if (part.exists()) part.delete();
        HttpURLConnection conn = null;
        try {
            // Cache-bust: the served file name is the same for
            // every version, so a proxy/CDN must never hand back
            // the previous version's bytes for a new manifest.
            String sep = m.apkUrl.contains("?") ? "&" : "?";
            URL downloadUrl = new URL(m.apkUrl + sep + "v="
                    + m.latestVersionCode + "&t="
                    + System.currentTimeMillis());
            conn = (HttpURLConnection) downloadUrl.openConnection();
            Pinning.apply(conn, downloadUrl.getHost(),
                    Pinning.PURPOSE_UPDATE);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setUseCaches(false);
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            int http = conn.getResponseCode();
            if (http < 200 || http >= 300) {
                throw new IOException("download http " + http);
            }
            MessageDigest md;
            try {
                md = MessageDigest.getInstance("SHA-256");
            } catch (Exception e) {
                throw new IOException("sha256 unavailable");
            }
            long total = 0;
            long startedNano = System.nanoTime();
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(part);
            try {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if ((System.nanoTime() - startedNano) / 1000000L
                            > DOWNLOAD_DEADLINE_MS) {
                        throw new IOException(
                                "download deadline exceeded");
                    }
                    out.write(buf, 0, n);
                    md.update(buf, 0, n);
                    total += n;
                    if (total > m.apkSize) {
                        throw new IOException("download larger than manifest");
                    }
                    if (listener != null) listener.onProgress(total, m.apkSize);
                }
                out.flush();
                try { out.getFD().sync(); } catch (Exception ignored) {}
            } finally {
                out.close();
                in.close();
            }
            String sha = toHex(md.digest());
            if (!verify(total, sha, m)) {
                throw new IOException("download verification failed");
            }
            if (dest.exists() && !dest.delete()) {
                throw new IOException("cannot replace old update file");
            }
            if (!part.renameTo(dest)) {
                throw new IOException("cannot finish update file");
            }
            return dest;
        } catch (IOException e) {
            // Never leave a partial or unverified file behind.
            if (part.exists()) part.delete();
            throw e;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // Package verification outcomes (exact error reason in UI).
    static final int PKG_OK = 0;
    static final int PKG_UNREADABLE = 1;   // archive could not be parsed
    static final int PKG_WRONG_APP = 2;    // package name mismatch
    static final int PKG_WRONG_VERSION = 3;
    static final int PKG_WRONG_SIGNER = 4;

    /**
     * Downloaded package must be this app, this version, same
     * signer. Signer comparison is set-based (rotation lineages
     * and multi-signer builds must not depend on signer order).
     *
     * When the platform cannot report the archive's signer at
     * all (empty set — a known getPackageArchiveInfo quirk on
     * some devices, where signingInfo comes back null for
     * archives), the file is accepted only when its size +
     * SHA-256 already matched the manifest fetched over HTTPS
     * (hashVerified): the exact published bytes are known, and
     * Android's installer still enforces signer continuity
     * itself before replacing the installed app. A signer that
     * IS reported and differs is always refused.
     */
    static int verifyPackageReason(String pkg, long versionCode,
                                   java.util.Set<String> signerSha256s,
                                   String expectedPkg, long expectedVersion,
                                   java.util.Set<String> expectedSignerSha256s,
                                   boolean hashVerified) {
        if (pkg == null) return PKG_UNREADABLE;
        if (!pkg.equals(expectedPkg)) return PKG_WRONG_APP;
        if (expectedVersion > 0 && versionCode != expectedVersion) {
            return PKG_WRONG_VERSION;
        }
        boolean haveArchive = signerSha256s != null
                && !signerSha256s.isEmpty();
        boolean haveExpected = expectedSignerSha256s != null
                && !expectedSignerSha256s.isEmpty();
        if (haveArchive && haveExpected) {
            for (String s : signerSha256s) {
                for (String e : expectedSignerSha256s) {
                    if (s != null && e != null
                            && s.equalsIgnoreCase(e)) {
                        return PKG_OK;
                    }
                }
            }
            return PKG_WRONG_SIGNER;
        }
        return hashVerified ? PKG_OK : PKG_WRONG_SIGNER;
    }

    /** Downloaded package must be this app, this version, same signer. */
    static boolean verifyPackage(String pkg, long versionCode,
                                 String signerSha256,
                                 String expectedPkg, long expectedVersion,
                                 String expectedSignerSha256) {
        java.util.Set<String> a = new java.util.HashSet<>();
        if (signerSha256 != null) a.add(signerSha256);
        java.util.Set<String> e = new java.util.HashSet<>();
        if (expectedSignerSha256 != null) e.add(expectedSignerSha256);
        return verifyPackageReason(pkg, versionCode, a, expectedPkg,
                expectedVersion, e, false) == PKG_OK;
    }

    /** Ready state is stale when installed/rolled back or file gone. */
    static boolean readyIsStale(int readyVersion, int currentVersion,
                                boolean fileExists) {
        return readyVersion <= currentVersion || !fileExists;
    }

    static String fmtSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(java.util.Locale.ENGLISH, "%.0f KB", kb);
        return String.format(java.util.Locale.ENGLISH, "%.1f MB", kb / 1024.0);
    }
}
