package com.venombanchecker.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Minimal read-only file provider for the downloaded update APK
 * (FileProvider equivalent without AndroidX). Exported=false; the
 * system installer only gets access through the per-URI grant on
 * the install intent. Only verified update files in the app's own
 * updates folders are served — path traversal is rejected by
 * canonical-path containment checks.
 */
public class UpdateProvider extends ContentProvider {
    static final String AUTHORITY = "com.venombanchecker.app.update";

    static Uri uriFor(String fileName) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(fileName)
                .build();
    }

    @Override public boolean onCreate() { return true; }

    private File fileFor(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null || !name.matches("venom-ban-checker-[0-9]+\\.apk")) {
            return null;
        }
        File[] dirs = new File[2];
        File ext = getContext().getExternalFilesDir(null);
        dirs[0] = ext == null ? null : new File(ext, "updates");
        dirs[1] = new File(getContext().getCacheDir(), "updates");
        for (File dir : dirs) {
            if (dir == null) continue;
            try {
                File f = new File(dir, name);
                String dirPath = dir.getCanonicalPath();
                String filePath = f.getCanonicalPath();
                if (filePath.startsWith(dirPath + File.separator) && f.exists()) {
                    return f;
                }
            } catch (Exception ignored) {
                // Unresolvable path: treat as not found.
            }
        }
        return null;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        File f = fileFor(uri);
        if (f == null) throw new FileNotFoundException(String.valueOf(uri));
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        return null;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override public int delete(Uri uri, String s, String[] a) { return 0; }

    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
