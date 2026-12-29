package com.venombanchecker.app;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure Telegram login/sync helpers (no Android imports, JVM-tested):
 * hashes, base64, the encrypted relay envelope, response chunk
 * assembly, last-writer-wins merges, batching and bounded backoff.
 * The wire contract is docs/app-telegram-link.md in the parent
 * project; this class only implements the client-side mechanics.
 */
final class SyncCore {
    private SyncCore() {}

    // Theme setting values, matching Ui.THEME_*.
    static final int THEME_DARK = 0;
    static final int THEME_LIGHT = 1;
    static final int THEME_AUTO = 6;

    /** Keep every relay event JSON comfortably under the cap. */
    static final int MAX_EVENT_BYTES = 3500;

    static String digits(String value) {
        return value == null ? "" : value.replaceAll("[^0-9]", "");
    }

    static long num(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    // ---- hashes / ids ----

    static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(
                    (text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                out.append(Character.forDigit((b >> 4) & 0xf, 16));
                out.append(Character.forDigit(b & 0xf, 16));
            }
            return out.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Per-session response topic for a session token. */
    static String topicForSessionToken(String sessionToken) {
        String tokenHash = sha256Hex(sessionToken);
        return "venom-app-" + sha256Hex("topic:" + tokenHash).substring(0, 32);
    }

    /** Deterministic client entry id for a legacy local check. */
    static String localEntryId(String number, long checkedAt, String status) {
        return "h" + sha256Hex(digits(number) + "|" + checkedAt + "|"
                + toServerStatus(status)).substring(0, 32);
    }

    static boolean validCode(String code) {
        return code != null && code.matches("[A-Za-z0-9_-]{16,48}");
    }

    static boolean validSessionToken(String token) {
        return token != null && token.matches("[A-Za-z0-9_-]{32,128}");
    }

    static boolean validEventId(String eventId) {
        return eventId != null && eventId.matches("[A-Za-z0-9_-]{8,64}");
    }

    /**
     * Shape check for a Telegram Login id_token (a JWT) before it
     * is sent to the server for verification. The app never trusts
     * or decodes the claims; this only bounds the value so the
     * relay event stays under MAX_EVENT_BYTES and obvious garbage
     * from the WebView bridge is dropped.
     */
    static boolean validIdToken(String idToken) {
        if (idToken == null || idToken.length() < 120
                || idToken.length() > 3072) {
            return false;
        }
        String[] parts = idToken.split("\\.", -1);
        if (parts.length != 3) return false;
        int[] minimums = {10, 20, 20};
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].length() < minimums[i]
                    || !parts[i].matches("[A-Za-z0-9_-]+={0,2}")) {
                return false;
            }
        }
        return true;
    }

    /**
     * True only for an https URL on exactly {@code host} (no user
     * info, no non-standard port). This is the trusted-origin gate
     * for the Telegram Login WebView: the main frame may only ever
     * be the check website, and the login popup may only ever be
     * Telegram's oauth host or back on the check website.
     */
    static boolean trustedHttpsUrl(String url, String host) {
        if (url == null || host == null || host.isEmpty()) return false;
        try {
            java.net.URI uri = new java.net.URI(url);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && host.equalsIgnoreCase(uri.getHost())
                    && uri.getUserInfo() == null
                    && (uri.getPort() == -1 || uri.getPort() == 443);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * True only for a link that must leave the login WebView and
     * open the Telegram app: Telegram's oauth page "Open Telegram"
     * button navigates to a {@code tg://} (or {@code intent://}
     * wrapping one, or an {@code https://t.me/…}) deep link, which
     * a WebView cannot load itself. Anything else — other schemes,
     * other intent packages, look-alike hosts — stays refused, so
     * the login WebViews never become a general external opener.
     */
    static boolean telegramDeepLink(String url) {
        if (url == null || url.length() > 4096) return false;
        try {
            java.net.URI uri = new java.net.URI(url.trim());
            String scheme = uri.getScheme();
            if (scheme == null) return false;
            scheme = scheme.toLowerCase(java.util.Locale.ROOT);
            if ("tg".equals(scheme) || "telegram".equals(scheme)) {
                return uri.getHost() != null && !uri.getHost().isEmpty();
            }
            if ("https".equals(scheme) || "http".equals(scheme)) {
                String host = uri.getHost();
                if (host == null || uri.getUserInfo() != null) {
                    return false;
                }
                host = host.toLowerCase(java.util.Locale.ROOT);
                return "t.me".equals(host)
                        || "telegram.me".equals(host)
                        || "telegram.dog".equals(host);
            }
            if ("intent".equals(scheme)) {
                // intent://<host>/<path>?<query>#Intent;scheme=tg;
                // package=org.telegram.messenger;…;end
                String fragment = uri.getRawFragment();
                if (fragment == null
                        || !fragment.startsWith("Intent;")) {
                    return false;
                }
                String innerScheme = null;
                String pkg = null;
                for (String part : fragment.split(";")) {
                    if (part.startsWith("scheme=")) {
                        innerScheme = part.substring(7);
                    } else if (part.startsWith("package=")) {
                        pkg = part.substring(8);
                    } else if (part.startsWith("component=")) {
                        return false;
                    }
                }
                boolean telegramPackage = pkg == null
                        || "org.telegram.messenger".equals(pkg)
                        || "org.telegram.messenger.web".equals(pkg);
                if (!telegramPackage) return false;
                if ("tg".equals(innerScheme)
                        || "telegram".equals(innerScheme)) {
                    return uri.getHost() != null
                            && !uri.getHost().isEmpty();
                }
                if (("https".equals(innerScheme)
                        || "http".equals(innerScheme))
                        && uri.getHost() != null) {
                    String host = uri.getHost()
                            .toLowerCase(java.util.Locale.ROOT);
                    return "t.me".equals(host)
                            || "telegram.me".equals(host)
                            || "telegram.dog".equals(host);
                }
                return false;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Extract a shape-valid id_token from a login callback URL on
     * the trusted check host (query or fragment: id_token /
     * idToken / token / result, or a base64 tgAuthResult JSON
     * carrying one). The widget normally answers by postMessage,
     * but when that leg fails Telegram redirects the popup to the
     * registered redirect URI instead; the app intercepts that
     * navigation, takes the token, and never loads the check
     * website. Returns null for any other host or shape — the
     * token is still verified server-side before it is trusted.
     */
    static String callbackIdToken(String url, String checkHost) {
        if (!trustedHttpsUrl(url, checkHost)) return null;
        try {
            java.net.URI uri = new java.net.URI(url);
            String token = tokenFromParams(uri.getRawQuery());
            if (token != null) return token;
            return tokenFromParams(uri.getRawFragment());
        } catch (Exception e) {
            return null;
        }
    }

    private static String tokenFromParams(String params) {
        if (params == null || params.isEmpty()) return null;
        // A bare fragment that is itself the JWT.
        if (validIdToken(params)) return params;
        for (String pair : params.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String name = pair.substring(0, eq);
            String value;
            try {
                value = java.net.URLDecoder.decode(
                        pair.substring(eq + 1), "UTF-8");
            } catch (Exception e) {
                continue;
            }
            if ("id_token".equals(name) || "idToken".equals(name)
                    || "token".equals(name) || "result".equals(name)) {
                if (validIdToken(value)) return value;
            } else if ("tgAuthResult".equals(name)) {
                byte[] raw = base64Decode(value);
                if (raw != null) {
                    try {
                        Map<String, Object> data = Json.obj(Json.parse(
                                new String(raw, StandardCharsets.UTF_8)));
                        String nested = data == null ? null
                                : Json.str(data, "id_token");
                        if (validIdToken(nested)) return nested;
                    } catch (Exception ignored) {
                        // Not a token carrier; keep scanning.
                    }
                }
            }
        }
        return null;
    }

    /**
     * The blank login page hosted at the trusted check origin via
     * loadDataWithBaseURL: same origin/path the widget registers
     * as its redirect URI, but the check website itself is never
     * fetched or shown in the app, and no website script competes
     * for the widget callback.
     */
    static String loginPageHtml() {
        return "<!doctype html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,"
                + "initial-scale=1\"></head>"
                + "<body style=\"margin:0;background:transparent\">"
                + "</body></html>";
    }

    /**
     * JavaScript injected into the blank login page (trusted
     * check origin, website never loaded) to run the Telegram
     * Login widget exactly like the website does (same client id,
     * profile scope), except the result goes only to the app
     * bridge: the bridge receives the id_token alone (never the
     * decoded user object) or a short error string. Besides the
     * widget callback, an own message listener catches Telegram's
     * auth_result postMessage by origin alone — the widget script
     * also requires event.source to be its popup object, which an
     * Android child WebView does not guarantee, and dropping the
     * result there left the popup closing onto the website.
     * {@code clientId} must be digits and {@code lang} a plain
     * language code; anything else is dropped rather than
     * interpolated.
     */
    static String widgetInjectionScript(String clientId,
                                        String scriptUrl,
                                        String lang) {
        if (clientId == null || !clientId.matches("[0-9]{5,20}")
                || scriptUrl == null
                || !scriptUrl.matches("https://[A-Za-z0-9./_-]+")) {
            return null;
        }
        String safeLang = lang != null && lang.matches("[a-z]{2}")
                ? lang : "en";
        // Origin of the widget script (Telegram's oauth host):
        // the only origin whose auth_result message is accepted.
        int pathStart = scriptUrl.indexOf('/', "https://".length());
        String oauthOrigin = pathStart < 0 ? scriptUrl
                : scriptUrl.substring(0, pathStart);
        return "(function(){"
                + "if(window.__venomAppLoginStarted)return 'started';"
                + "window.__venomAppLoginStarted=true;"
                + "var done=false;"
                // Only a token is final: closing the popup reports
                // an error and the app's Try again reopens the
                // widget through __venomAppLoginRetry below.
                + "function cb(data){if(done)return;try{"
                + "if(data&&typeof data.id_token==='string'&&data.id_token){"
                + "done=true;"
                + "window.VenomTelegramLogin.onIdToken(data.id_token);"
                + "}else if(data&&data.error){"
                + "window.VenomTelegramLogin.onError("
                + "String(data.error).slice(0,80));"
                + "}else{window.VenomTelegramLogin.onError('no_id_token');}"
                + "}catch(e){}}"
                + "window.onTelegramAuth=cb;"
                // Catch Telegram's auth_result postMessage by
                // origin alone, without the widget script's
                // event.source === popup requirement.
                + "window.addEventListener('message',function(event){"
                + "if(done||event.origin!=='" + oauthOrigin + "')return;"
                + "var data;try{data=typeof event.data==='string'"
                + "?JSON.parse(event.data):event.data;}catch(e){return;}"
                + "if(!data||data.event!=='auth_result')return;"
                + "if(data.error)cb({error:data.error});"
                + "else if(typeof data.result==='string'&&data.result)"
                + "cb({id_token:data.result});"
                + "else cb({error:'no_id_token'});});"
                + "function open(){try{"
                + "window.Telegram.Login.init({client_id:" + clientId
                + ",scope:['profile'],lang:'" + safeLang + "'},cb);"
                + "window.Telegram.Login.open();"
                + "try{window.VenomTelegramLogin.onWidgetReady();}"
                + "catch(e){}return true;"
                + "}catch(e){return false;}}"
                + "window.__venomAppLoginRetry=function(){"
                + "if(done)return;tries=0;"
                + "if(!(window.Telegram&&window.Telegram.Login))"
                + "loaded=false;wait();};"
                // The blank login page carries no widget script of
                // its own, so load Telegram's at once.
                + "var tries=0,loaded=false;"
                + "function wait(){"
                + "if(window.Telegram&&window.Telegram.Login){"
                + "if(!open())window.VenomTelegramLogin"
                + ".onError('widget_open_failed');return;}"
                + "if(!loaded){loaded=true;"
                + "var s=document.createElement('script');"
                + "s.src='" + scriptUrl + "';"
                + "s.onload=function(){wait();};"
                + "s.onerror=function(){window.VenomTelegramLogin"
                + ".onError('widget_load_failed');};"
                + "(document.head||document.documentElement)"
                + ".appendChild(s);return;}"
                + "if(++tries>60){"
                + "window.VenomTelegramLogin.onError('widget_load_failed');"
                + "return;}"
                + "setTimeout(wait,250);}"
                + "wait();return 'ok';})()";
    }

    /** Base64url of {@code bytes} CSPRNG bytes, no padding. */
    static String randomUrlToken(SecureRandom random, int bytes) {
        byte[] raw = new byte[bytes];
        random.nextBytes(raw);
        return base64UrlEncode(raw);
    }

    static String randomEventId(SecureRandom random) {
        return randomUrlToken(random, 16);
    }

    // ---- base64 (own codec: java.util.Base64 needs API 26) ----

    private static final char[] B64 =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
                    .toCharArray();
    private static final char[] B64URL =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
                    .toCharArray();

    static String base64Encode(byte[] data) {
        return encode(data, B64, true);
    }

    static String base64UrlEncode(byte[] data) {
        return encode(data, B64URL, false);
    }

    private static String encode(byte[] data, char[] alphabet, boolean pad) {
        if (data == null || data.length == 0) return "";
        StringBuilder out = new StringBuilder((data.length + 2) / 3 * 4);
        for (int i = 0; i < data.length; i += 3) {
            int b0 = data[i] & 0xff;
            int b1 = i + 1 < data.length ? data[i + 1] & 0xff : 0;
            int b2 = i + 2 < data.length ? data[i + 2] & 0xff : 0;
            out.append(alphabet[b0 >> 2]);
            out.append(alphabet[((b0 & 0x3) << 4) | (b1 >> 4)]);
            if (i + 1 < data.length) {
                out.append(alphabet[((b1 & 0xf) << 2) | (b2 >> 6)]);
            } else if (pad) {
                out.append('=');
            }
            if (i + 2 < data.length) {
                out.append(alphabet[b2 & 0x3f]);
            } else if (pad) {
                out.append('=');
            }
        }
        return out.toString();
    }

    /** Decode standard or url-safe base64, padded or not. Null on bad input. */
    static byte[] base64Decode(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.isEmpty()) return new byte[0];
        int[] rev = new int[128];
        java.util.Arrays.fill(rev, -1);
        for (int i = 0; i < B64.length; i++) rev[B64[i]] = i;
        rev['-'] = 62;
        rev['_'] = 63;
        int padding = 0;
        while (s.endsWith("=")) {
            padding++;
            s = s.substring(0, s.length() - 1);
        }
        if (padding > 2 || s.length() % 4 == 1) return null;
        java.io.ByteArrayOutputStream out =
                new java.io.ByteArrayOutputStream(s.length() * 3 / 4 + 3);
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 128 || rev[c] < 0) return null;
            buffer = (buffer << 6) | rev[c];
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buffer >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }

    // ---- encrypted relay envelope: v1.<base64(iv||ciphertext||tag)> ----

    static String encryptEnvelope(String plaintext, byte[] key, byte[] iv)
            throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
        byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        byte[] blob = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, blob, 0, iv.length);
        System.arraycopy(ct, 0, blob, iv.length, ct.length);
        return "v1." + base64Encode(blob);
    }

    /** Decrypt one envelope; null when it is not a valid envelope. */
    static String decryptEnvelope(String envelope, byte[] key) {
        try {
            if (envelope == null || !envelope.startsWith("v1.")) return null;
            byte[] blob = base64Decode(envelope.substring(3).trim());
            // 12-byte IV + at least the 16-byte GCM tag.
            if (blob == null || blob.length < 28) return null;
            byte[] iv = new byte[12];
            System.arraycopy(blob, 0, iv, 0, 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, iv));
            byte[] plain = cipher.doFinal(blob, 12, blob.length - 12);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    // ---- response chunk assembly ----

    /**
     * Groups app_response_chunk objects by responseId, dedupes
     * relay retries, and returns each completed logical response
     * exactly once. Incomplete or malformed groups stay pending
     * (bounded) and never produce a partial response.
     */
    static final class ChunkAssembler {
        private static final int MAX_GROUPS = 64;
        private static final int MAX_CHUNKS = 512;
        private static final int MAX_PART_CHARS = 8192;
        private static final int MAX_RESPONSE_CHARS = 512 * 1024;

        private final Map<String, Map<Integer, String>> groups =
                new LinkedHashMap<>();
        private final Map<String, Integer> totals = new HashMap<>();
        private final Set<String> completed = new HashSet<>();
        private final Map<String, Integer> completedTotals =
                new HashMap<>();

        /** Feed one decrypted chunk object; returns the completed
         *  response object, or null while incomplete/duplicate. */
        Map<String, Object> add(Map<String, Object> chunk) {
            if (chunk == null
                    || !"app_response_chunk".equals(Json.str(chunk, "type"))) {
                return null;
            }
            String responseId = Json.str(chunk, "responseId");
            long seq = num(chunk.get("seq"));
            long total = num(chunk.get("total"));
            String part = Json.str(chunk, "part");
            if (responseId == null || responseId.isEmpty()
                    || responseId.length() > 128
                    || total < 1 || total > MAX_CHUNKS
                    || seq < 0 || seq >= total
                    || part == null || part.length() > MAX_PART_CHARS) {
                return null;
            }
            if (completed.contains(responseId)) {
                Integer doneTotal = completedTotals.get(responseId);
                if (doneTotal != null
                        && doneTotal.intValue() == (int) total) {
                    return null; // true relay duplicate
                }
                // Same id, different chunk count: a different
                // logical response reusing the id (older servers
                // shared one id between login_pending and the
                // multi-chunk login_result). Never let the first
                // response swallow the second.
                completed.remove(responseId);
                completedTotals.remove(responseId);
            }
            Integer knownTotal = totals.get(responseId);
            if (knownTotal != null && knownTotal.intValue() != (int) total) {
                // Conflicting total under one id: the newer
                // logical response replaces the stale group.
                groups.remove(responseId);
                totals.remove(responseId);
                knownTotal = null;
            }
            Map<Integer, String> parts = groups.get(responseId);
            if (parts == null) {
                if (groups.size() >= MAX_GROUPS) return null;
                parts = new HashMap<>();
                groups.put(responseId, parts);
                totals.put(responseId, (int) total);
            }
            String existing = parts.get((int) seq);
            if (existing != null) {
                if (existing.equals(part)) return null; // duplicate
                // Same id+seq, different bytes: a republished
                // payload under a reused id. Restart the group
                // from this chunk so parts of two payloads never
                // mix into one response.
                parts.clear();
            }
            parts.put((int) seq, part);
            if (parts.size() < total) return null;
            StringBuilder joined = new StringBuilder();
            for (int i = 0; i < total; i++) {
                String piece = parts.get(i);
                if (piece == null) return null;
                joined.append(piece);
                if (joined.length() > MAX_RESPONSE_CHARS) {
                    groups.remove(responseId);
                    totals.remove(responseId);
                    return null;
                }
            }
            groups.remove(responseId);
            totals.remove(responseId);
            completed.add(responseId);
            completedTotals.put(responseId, (int) total);
            byte[] raw = base64Decode(joined.toString());
            if (raw == null) return null;
            try {
                Object parsed = Json.parse(
                        new String(raw, StandardCharsets.UTF_8));
                Map<String, Object> response = Json.obj(parsed);
                if (response != null
                        && !response.containsKey("responseId")) {
                    response.put("responseId", responseId);
                }
                return response;
            } catch (Exception e) {
                return null;
            }
        }

        int pendingGroups() { return groups.size(); }
    }

    // ---- status / theme mapping ----

    /** App status -> sync status. Unknown is never a verdict. */
    static String toServerStatus(String appStatus) {
        if ("banned".equals(appStatus)) return "banned";
        if ("blocked".equals(appStatus)) return "blocked";
        if ("active".equals(appStatus)) return "active";
        return "failed";
    }

    /** Sync status -> app status. */
    static String toAppStatus(String serverStatus) {
        if ("banned".equals(serverStatus)) return "banned";
        if ("blocked".equals(serverStatus)) return "blocked";
        if ("active".equals(serverStatus)
                || "not_banned".equals(serverStatus)) return "active";
        return "unknown";
    }

    static String themeToServer(int themeSetting) {
        if (themeSetting == THEME_LIGHT) return "light";
        if (themeSetting == THEME_AUTO) return "auto";
        return "dark";
    }

    /** Server theme -> app setting, or -1 when unrecognized. */
    static int themeFromServer(String theme) {
        if ("light".equals(theme)) return THEME_LIGHT;
        if ("dark".equals(theme)) return THEME_DARK;
        if ("auto".equals(theme)) return THEME_AUTO;
        return -1;
    }

    // ---- last-writer-wins record merges ----

    /**
     * Merge favorite/watch records by number. Each record is a map
     * with number/updatedAt/deleted (favorites also addedAt).
     * Higher updatedAt wins; on a tie a tombstone wins so a removal
     * is never silently resurrected. Inputs are not mutated.
     */
    static Map<String, Map<String, Object>> mergeRecords(
            List<Map<String, Object>> local,
            List<Map<String, Object>> remote) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        if (local != null) {
            for (Map<String, Object> record : local) putRecord(out, record);
        }
        if (remote != null) {
            for (Map<String, Object> record : remote) putRecord(out, record);
        }
        return out;
    }

    private static void putRecord(
            Map<String, Map<String, Object>> out,
            Map<String, Object> record) {
        if (record == null) return;
        String number = digits(Json.str(record, "number"));
        if (number.isEmpty()) return;
        Map<String, Object> copy = new LinkedHashMap<>(record);
        copy.put("number", number);
        Map<String, Object> existing = out.get(number);
        if (existing == null || recordWins(copy, existing)) {
            out.put(number, copy);
        }
    }

    private static boolean recordWins(Map<String, Object> candidate,
                                      Map<String, Object> existing) {
        long candidateAt = num(candidate.get("updatedAt"));
        long existingAt = num(existing.get("updatedAt"));
        if (candidateAt != existingAt) return candidateAt > existingAt;
        boolean candidateDeleted = Boolean.TRUE.equals(
                Json.bool(candidate, "deleted"));
        boolean existingDeleted = Boolean.TRUE.equals(
                Json.bool(existing, "deleted"));
        if (candidateDeleted != existingDeleted) return candidateDeleted;
        // Same stamp, same state: keep the richer record (more fields).
        return candidate.size() > existing.size();
    }

    /** True when the remote settings field should replace the local one. */
    static boolean remoteSettingWins(long localStamp, long remoteStamp) {
        return remoteStamp >= localStamp;
    }

    /** History dedupe key: same number, moment and verdict. */
    static String historyKey(String number, long checkedAt, String appStatus) {
        return digits(number) + "|" + checkedAt + "|"
                + toServerStatus(appStatus);
    }

    /**
     * Merge history record maps ({number,status,checkedAt,...}),
     * deduped by number+checkedAt+status, newest first. Local
     * records win ties so the richer on-device entry is shown.
     */
    static List<Map<String, Object>> mergeHistory(
            List<Map<String, Object>> local,
            List<Map<String, Object>> remote) {
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        if (local != null) {
            for (Map<String, Object> e : local) putHistory(byKey, e);
        }
        if (remote != null) {
            for (Map<String, Object> e : remote) putHistory(byKey, e);
        }
        List<Map<String, Object>> out = new ArrayList<>(byKey.values());
        Collections.sort(out, new Comparator<Map<String, Object>>() {
            @Override public int compare(Map<String, Object> a,
                                         Map<String, Object> b) {
                long at = num(a.get("checkedAt"));
                long bt = num(b.get("checkedAt"));
                if (at != bt) return at > bt ? -1 : 1;
                return 0;
            }
        });
        return out;
    }

    private static void putHistory(Map<String, Map<String, Object>> byKey,
                                   Map<String, Object> entry) {
        if (entry == null) return;
        String number = digits(Json.str(entry, "number"));
        if (number.isEmpty()) return;
        String key = historyKey(number, num(entry.get("checkedAt")),
                toAppStatus(Json.str(entry, "status")));
        if (!byKey.containsKey(key)) {
            Map<String, Object> copy = new LinkedHashMap<>(entry);
            copy.put("number", number);
            byKey.put(key, copy);
        }
    }

    // ---- batching / backoff ----

    /**
     * Split records into batches bounded by count and by estimated
     * JSON size, so each relay event stays under the envelope cap.
     * A single oversize record still gets its own batch (the caller
     * checks the final event size before sending).
     */
    static List<List<Map<String, Object>>> batch(
            List<Map<String, Object>> records, int maxCount,
            int maxBytes, int overheadBytes) {
        List<List<Map<String, Object>>> out = new ArrayList<>();
        if (records == null || records.isEmpty()) return out;
        List<Map<String, Object>> current = new ArrayList<>();
        int currentBytes = overheadBytes;
        for (Map<String, Object> record : records) {
            int size = Json.write(record)
                    .getBytes(StandardCharsets.UTF_8).length + 1;
            if (!current.isEmpty()
                    && (current.size() >= maxCount
                            || currentBytes + size > maxBytes)) {
                out.add(current);
                current = new ArrayList<>();
                currentBytes = overheadBytes;
            }
            current.add(record);
            currentBytes += size;
        }
        if (!current.isEmpty()) out.add(current);
        return out;
    }

    /** Bounded retry backoff after consecutive sync failures. */
    static long backoffMs(int failures) {
        if (failures <= 0) return 0L;
        if (failures == 1) return 60_000L;
        if (failures == 2) return 120_000L;
        if (failures == 3) return 300_000L;
        return 900_000L;
    }

    /** Poll spacing while waiting for a relay response. */
    static long pollDelayMs(long elapsedMs) {
        if (elapsedMs < 60_000L) return 4_000L;
        if (elapsedMs < 180_000L) return 8_000L;
        return 15_000L;
    }

    // ---- sync status (finished / failed / last synced) ----

    static final int SYNC_IDLE = 0;
    static final int SYNC_SYNCING = 1;
    static final int SYNC_FINISHED = 2;
    static final int SYNC_FAILED = 3;

    /**
     * The sync status to show, derived so it can never stick on
     * "syncing": a live cycle is syncing; a persisted "syncing"
     * with no live cycle (the process died mid-cycle, or the
     * cycle was cancelled) resolves to failed when the last
     * failure is newer than the last success, finished when a
     * success is on record, and idle otherwise. A recorded
     * failure newer than the last success stays failed until a
     * later cycle finishes.
     */
    static int syncStatus(boolean liveSyncing, String persisted,
                          long lastSyncedAt, long lastFailedAt) {
        if (liveSyncing) return SYNC_SYNCING;
        if ("failed".equals(persisted)
                || (lastFailedAt > 0L && lastFailedAt > lastSyncedAt)) {
            return SYNC_FAILED;
        }
        // "done" is the persisted finished state; "finished" is
        // the same state written by older builds.
        if ("done".equals(persisted) || "finished".equals(persisted)
                || lastSyncedAt > 0L) {
            return SYNC_FINISHED;
        }
        return SYNC_IDLE;
    }

    // ---- sync only when something changed ----

    /**
     * Whether an automatic (non-manual) sync has anything to do:
     * a dirty domain is waiting, the local sync fingerprint
     * differs from the fingerprint recorded at the last finished
     * cycle, or no cycle has ever finished for this connection
     * (first sync). Unchanged open/resume/check nudges are not
     * pending and must not start another cycle; a manual Sync
     * Now / pull-refresh bypasses this gate at the caller.
     */
    static boolean syncPending(boolean dirty, String fingerprint,
                               String lastSyncedFingerprint,
                               long lastSyncedAt) {
        if (dirty) return true;
        if (lastSyncedAt <= 0L) return true;
        if (lastSyncedFingerprint == null
                || lastSyncedFingerprint.isEmpty()) return true;
        return fingerprint == null
                || !fingerprint.equals(lastSyncedFingerprint);
    }

    /**
     * Monotonic displayed total: a snapshot/ack must never shrink
     * the total the user already sees (account total plus local
     * checks the account cannot include yet can drop when an ack
     * confirms pushes the server already counted, e.g. 802 -> 501
     * at the capped synced-history boundary). Returns
     * {displayTotal, floor, base}: while the computed total is
     * below the floor, the display holds at the floor and grows
     * again with genuinely new checks (computed rising above the
     * base it had when the floor was set); once the computed
     * total reaches the floor it is exact again and the floor
     * follows it.
     */
    static long[] stableTotal(long computed, long floor, long base) {
        if (computed >= floor) {
            return new long[]{computed, computed, computed};
        }
        long growth = Math.max(0L, computed - base);
        long display = floor + growth;
        return new long[]{display, display, computed};
    }

    /**
     * Cap for the synced-history cache when applying a snapshot:
     * at least the server's 500-entry window, but never below
     * the union of cache plus snapshot, so applying a snapshot
     * cannot shrink the visible history. The hard bound only
     * trims a cache that grew past it over many syncs.
     */
    static int syncedHistoryCap(int unionSize) {
        return Math.max(500, Math.min(Math.max(unionSize, 0), 5000));
    }

    // ---- exact personal counts ----

    /**
     * Classify visible history entries into
     * [total, banned, notBanned, officialRequired, today,
     * thisWeek, unknown]. Unknown is never counted as not
     * banned. When a lifetime total larger than the visible
     * entries is known (synced history is capped, the lifetime
     * total is not), the total is that lifetime figure and the
     * unclassified remainder lands in unknown, so the
     * classification always sums exactly to the total instead
     * of silently undercounting. A lifetime total smaller than
     * the visible entries never shrinks the total.
     */
    static long[] classifyCounts(List<String> statuses,
                                 List<Long> checkedAts,
                                 long dayStart, long weekStart,
                                 long lifetimeTotal) {
        long[] out = new long[7];
        int n = statuses == null ? 0 : statuses.size();
        for (int i = 0; i < n; i++) {
            out[0]++;
            String status = statuses.get(i);
            if ("banned".equals(status)) out[1]++;
            else if ("active".equals(status)) out[2]++;
            else if ("blocked".equals(status)) out[3]++;
            else out[6]++;
            long at = checkedAts != null && i < checkedAts.size()
                    && checkedAts.get(i) != null
                    ? checkedAts.get(i).longValue() : 0L;
            if (at >= dayStart) out[4]++;
            if (at >= weekStart) out[5]++;
        }
        if (lifetimeTotal > out[0]) {
            out[6] += lifetimeTotal - out[0];
            out[0] = lifetimeTotal;
        }
        return out;
    }

    /**
     * Local entries the account total cannot include yet: not
     * matched one-for-one by a synced-cache entry (same
     * number+moment+verdict key) and not already pushed and
     * acked. Matching is a multiset match, so two identical
     * checks (same number, moment and verdict) still count as
     * two. Adding this to the last synced lifetime total keeps
     * the displayed total exact between syncs instead of
     * freezing it at the last snapshot while new local checks
     * land.
     */
    static int unsyncedLocalCount(List<String> localKeys,
                                  List<String> localIds,
                                  List<String> syncedKeys,
                                  Set<String> pushedIds) {
        Map<String, Integer> syncedByKey = new HashMap<>();
        if (syncedKeys != null) {
            for (String key : syncedKeys) {
                if (key == null) continue;
                Integer count = syncedByKey.get(key);
                syncedByKey.put(key, count == null ? 1 : count + 1);
            }
        }
        int unsynced = 0;
        int n = localKeys == null ? 0 : localKeys.size();
        for (int i = 0; i < n; i++) {
            String key = localKeys.get(i);
            Integer matched = key == null ? null : syncedByKey.get(key);
            if (matched != null && matched.intValue() > 0) {
                syncedByKey.put(key, matched.intValue() - 1);
                continue;
            }
            String id = localIds != null && i < localIds.size()
                    ? localIds.get(i) : null;
            if (id != null && pushedIds != null
                    && pushedIds.contains(id)) {
                continue;
            }
            unsynced++;
        }
        return unsynced;
    }

    /** Decode a capped data:image/jpeg;base64 photo; null if invalid. */
    static byte[] decodePhotoDataUri(String dataUri, int maxBytes) {
        if (dataUri == null) return null;
        String prefix = "data:image/jpeg;base64,";
        if (!dataUri.startsWith(prefix)) return null;
        String encoded = dataUri.substring(prefix.length());
        if (encoded.length() > (maxBytes * 4 / 3) + 8) return null;
        byte[] raw = base64Decode(encoded);
        if (raw == null || raw.length == 0 || raw.length > maxBytes) {
            return null;
        }
        // JPEG start-of-image marker; anything else is not a photo.
        if (raw.length < 3 || (raw[0] & 0xff) != 0xff
                || (raw[1] & 0xff) != 0xd8) return null;
        return raw;
    }
}
