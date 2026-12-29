package com.venombanchecker.app;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Debug;

import java.io.File;
import java.security.MessageDigest;

/**
 * Tamper / environment signals. Used only to limit sensitive
 * actions (update install) on a
 * repackaged or debugged build; normal use is never locked
 * out, and root/emulator alone never blocks checking.
 * Pure decision logic is JVM-tested; Android probes are
 * best-effort and fail open.
 */
final class Guard {
    private Guard() {}

    /** True when a hex cert digest equals the release cert. */
    static boolean certMatches(String hexDigest) {
        if (hexDigest == null) return false;
        String want = Secrets.signingCert();
        if (want.length() != hexDigest.length()) return false;
        int diff = 0;
        for (int i = 0; i < want.length(); i++) {
            diff |= want.charAt(i) ^ Character.toLowerCase(
                    hexDigest.charAt(i));
        }
        return diff == 0;
    }

    /** 0 clean, 1 suspicious environment, 2+ tamper/debug. */
    static int risk(boolean tampered, boolean debugger,
                    boolean rooted, boolean emulator) {
        int r = 0;
        if (tampered) r += 2;
        if (debugger) r += 2;
        if (rooted) r += 1;
        if (emulator) r += 1;
        return r;
    }

    /** Sensitive actions need a clean signature, no debugger. */
    static boolean sensitiveAllowed(Context ctx) {
        try {
            return risk(!signatureOk(ctx), debuggerAttached(),
                    false, false) < 2;
        } catch (Exception e) {
            return true; // fail open: never lock out normal users
        }
    }

    static boolean signatureOk(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo info;
            if (Build.VERSION.SDK_INT >= 28) {
                info = pm.getPackageInfo(ctx.getPackageName(),
                        PackageManager.GET_SIGNING_CERTIFICATES);
                if (info.signingInfo == null) return true;
                Signature[] sigs = info.signingInfo
                        .getApkContentsSigners();
                if (sigs == null || sigs.length == 0) return true;
                for (Signature s : sigs) {
                    if (certMatches(sha256Hex(s.toByteArray()))) {
                        return true;
                    }
                }
                return false;
            }
            @SuppressWarnings("deprecation")
            PackageInfo legacy = pm.getPackageInfo(
                    ctx.getPackageName(),
                    PackageManager.GET_SIGNATURES);
            @SuppressWarnings("deprecation")
            Signature[] sigs = legacy.signatures;
            if (sigs == null || sigs.length == 0) return true;
            for (Signature s : sigs) {
                if (certMatches(sha256Hex(s.toByteArray()))) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return true; // fail open
        }
    }

    static boolean debuggerAttached() {
        try {
            return Debug.isDebuggerConnected()
                    || Debug.waitingForDebugger();
        } catch (Exception e) {
            return false;
        }
    }

    static boolean rooted() {
        try {
            String tags = Build.TAGS;
            if (tags != null && tags.contains("test-keys")) {
                return true;
            }
            String[] paths = {
                    "/system/bin/su", "/system/xbin/su",
                    "/sbin/su", "/data/local/xbin/su",
                    "/data/local/bin/su", "/system/sd/xbin/su",
                    "/system/bin/failsafe/su", "/data/local/su",
                    "/su/bin/su", "/magisk/.core/bin/su"};
            for (String p : paths) {
                if (new File(p).exists()) return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean emulator() {
        try {
            String fp = Build.FINGERPRINT == null ? ""
                    : Build.FINGERPRINT;
            String model = Build.MODEL == null ? "" : Build.MODEL;
            String product = Build.PRODUCT == null ? ""
                    : Build.PRODUCT;
            return fp.startsWith("generic") || fp.contains("vbox")
                    || fp.contains("test-keys")
                    || model.contains("google_sdk")
                    || model.contains("Emulator")
                    || model.contains("Android SDK built for")
                    || product.contains("sdk_gphone")
                    || product.contains("vbox")
                    || "goldfish".equals(Build.HARDWARE)
                    || "ranchu".equals(Build.HARDWARE);
        } catch (Exception e) {
            return false;
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 0xf, 16));
                sb.append(Character.forDigit(b & 0xf, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
