package com.venombanchecker.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Shareable result-card image, gallery save and CSV history export.
 * Files are shared from cache through ShareProvider (no storage
 * permission). Gallery save uses MediaStore on Android 10+ and
 * the app Pictures folder + media scan on Android 7-9. Image and
 * CSV preparation runs off the UI thread (callers' executor).
 */
final class ShareFiles {
    private ShareFiles() {}

    private static File sharedFile(Context ctx, String name) throws Exception {
        File dir = new File(ctx.getCacheDir(), "shared");
        if (!dir.exists()) dir.mkdirs();
        // Unique name per share: parallel/rapid shares never
        // overwrite a file another app is still reading.
        String unique = name.replace(".", "-"
                + System.currentTimeMillis() + "-"
                + Integer.toHexString(
                        new java.security.SecureRandom().nextInt())
                + ".");
        // Prune old shared files (older than a day).
        File[] old = dir.listFiles();
        if (old != null) {
            long cutoff = System.currentTimeMillis()
                    - 24L * 60L * 60L * 1000L;
            for (File f : old) {
                if (f.isFile() && f.lastModified() < cutoff) f.delete();
            }
        }
        return new File(dir, unique);
    }

    private static void shareUri(Activity act, Uri uri, String type, String title) {
        shareUri(act, uri, type, title, null);
    }

    private static void shareUri(Activity act, Uri uri, String type,
                                 String title, String caption) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(type);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        if (caption != null && !caption.trim().isEmpty()) {
            // Caption travelling with the image: the exact full
            // result table, so the picture never arrives bare.
            send.putExtra(Intent.EXTRA_TEXT, caption);
            send.putExtra(Intent.EXTRA_SUBJECT, title);
        }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        act.startActivity(Intent.createChooser(send, title));
    }

    private static String tr(String lang, String key) {
        return I18n.t(lang, key);
    }

    private static String statusText(String lang, String status) {
        if ("banned".equals(status)) return tr(lang, "banned");
        if ("blocked".equals(status)) {
            return tr(lang, "official_required");
        }
        if ("active".equals(status)) return tr(lang, "not_banned");
        return tr(lang, "status_unknown");
    }

    private static String banLabel(String lang, String key,
                                   String fallback) {
        if ("banType".equals(key)) return tr(lang, "ban_type");
        if ("violationType".equals(key)) {
            return tr(lang, "violation_type");
        }
        if ("violationReason".equals(key)) {
            return tr(lang, "violation_reason");
        }
        if ("banDate".equals(key)) return tr(lang, "banned_on");
        if ("canAppeal".equals(key)) return tr(lang, "can_appeal");
        if ("appealStatus".equals(key)) {
            return tr(lang, "appeal_status");
        }
        if ("appealCreatedAt".equals(key)) {
            return tr(lang, "appeal_created");
        }
        String extra = extraLabelKey(key);
        if (extra != null) return tr(lang, extra);
        return fallback;
    }

    static String extraLabelKey(String key) {
        return BanData.extraLabelKey(key);
    }

    private static String yesNo(String lang, String value) {
        if ("Yes".equals(value)) return tr(lang, "yes_label");
        if ("No".equals(value)) return tr(lang, "no_label");
        return value;
    }

    private static String sourceText(String lang, String source) {
        if ("miniapp".equals(source)) return tr(lang, "source_miniapp");
        if ("bot".equals(source) || "private".equals(source)) {
            return tr(lang, "source_bot");
        }
        if ("website".equals(source)) return tr(lang, "source_website");
        if ("group".equals(source)) return tr(lang, "source_group");
        if ("guest".equals(source)) return tr(lang, "source_guest");
        if ("inline".equals(source)) return tr(lang, "source_inline");
        if (source == null || "app".equals(source)) {
            return tr(lang, "source_app");
        }
        return tr(lang, "source_other");
    }

    /** Shrink paint text until it fits maxWidth (min 26px). */
    private static void fitText(Paint paint, String text,
                                float maxWidth) {
        while (paint.getTextSize() > 26f
                && paint.measureText(text) > maxWidth) {
            paint.setTextSize(paint.getTextSize() - 2f);
        }
    }

    /** Wrap a long value into at most two lines for the table. */
    static List<String> wrapValue(String value, Paint paint,
                                  float maxWidth) {
        List<String> lines = new ArrayList<>();
        if (value == null) value = "";
        if (paint.measureText(value) <= maxWidth) {
            lines.add(value);
            return lines;
        }
        String[] words = value.split("\\s+");
        StringBuilder first = new StringBuilder();
        int i = 0;
        while (i < words.length) {
            String candidate = first.length() == 0 ? words[i]
                    : first + " " + words[i];
            if (paint.measureText(candidate) > maxWidth
                    && first.length() > 0) break;
            first = new StringBuilder(candidate);
            i++;
        }
        if (first.length() == 0) {
            // One very long word: hard-split by characters.
            int cut = Math.max(1, paint.breakText(value, true,
                    maxWidth, null));
            first.append(value.substring(0, cut));
            lines.add(first.toString());
            lines.add(value.substring(cut).trim());
            return lines;
        }
        StringBuilder second = new StringBuilder();
        while (i < words.length) {
            if (second.length() > 0) second.append(' ');
            second.append(words[i]);
            i++;
        }
        lines.add(first.toString());
        if (second.length() > 0) lines.add(second.toString());
        return lines;
    }

    /**
     * Flat result card: 1600x2000, solid theme page and card,
     * hairline stroke, fitted brand logo, full data table with
     * readable times. Royal-blue accent; green/red status only.
     * Every genuine field from the ban source is shown.
     */
    static Bitmap resultCard(Context ctx, Store.Entry e, Ui.Palette pal,
                             String lang) {
        int w = 1600, h = 2000;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // Flat solid page (white in Light, black in Dark).
        p.setColor(pal.bgMid);
        c.drawRect(0, 0, w, h, p);

        // Flat solid card with a hairline stroke.
        RectF card = new RectF(72, 72, w - 72, h - 72);
        p.setColor(pal.card);
        c.drawRoundRect(card, 64f, 64f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3f);
        p.setColor(pal.stroke);
        c.drawRoundRect(card, 64f, 64f, p);
        p.setStyle(Paint.Style.FILL);

        float cx = w / 2f;
        // Fitted brand logo, exactly as-is, royal-blue ring.
        Bitmap logo = BitmapFactory.decodeResource(ctx.getResources(), R.drawable.logo);
        float logoR = 88f, logoCy = 236f;
        if (logo != null) {
            Path clip = new Path();
            clip.addCircle(cx, logoCy, logoR, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            float scale = Math.max((logoR * 2) / logo.getWidth(),
                    (logoR * 2) / logo.getHeight());
            float dw = logo.getWidth() * scale, dh = logo.getHeight() * scale;
            c.drawBitmap(logo, null, new RectF(cx - dw / 2, logoCy - dh / 2,
                    cx + dw / 2, logoCy + dh / 2),
                    new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
            c.restore();
        }
        p.setColor(pal.accent);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(7f);
        c.drawCircle(cx, logoCy, logoR + 12f, p);
        p.setStyle(Paint.Style.FILL);

        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        text.setColor(pal.text);
        text.setTextSize(72f);
        fitText(text, MainActivity.BRAND, w - 280f);
        c.drawText(MainActivity.BRAND, cx, 448f, text);
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        text.setTextSize(42f);
        text.setColor(pal.sub);
        fitText(text, tr(lang, "wa_status"), w - 320f);
        c.drawText(tr(lang, "wa_status"), cx, 510f, text);

        int sc = MainActivity.statusColor(e.status);
        String label = statusText(lang, e.status);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        text.setTextSize(52f);
        fitText(text, label, w - 510f);
        float pillW = Math.min(w - 360f, text.measureText(label) + 150f);
        RectF pill = new RectF(cx - pillW / 2, 562f, cx + pillW / 2, 682f);
        p.setColor(sc);
        c.drawRoundRect(pill, 61f, 61f, p);
        text.setColor(0xFFFFFFFF);
        c.drawText(label, cx, 640f, text);

        text.setColor(pal.text);
        text.setTextSize(76f);
        fitText(text, e.phone, w - 320f);
        c.drawText(e.phone, cx, 782f, text);
        float y = 782f;
        if (e.countryName != null && !e.countryName.isEmpty()) {
            text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            text.setTextSize(44f);
            text.setColor(pal.sub);
            y += 66f;
            fitText(text, e.countryName, w - 320f);
            c.drawText(e.countryName, cx, y, text);
        }

        // Full data table.
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{tr(lang, "phone_number"), e.phone});
        if (e.countryName != null) {
            rows.add(new String[]{tr(lang, "country"), e.countryName});
        }
        rows.add(new String[]{tr(lang, "ban_status"), label});
        rows.add(new String[]{tr(lang, "official"),
                "unknown".equals(e.status)
                        ? tr(lang, "status_unknown")
                        : e.needOfficialWa ? tr(lang, "required")
                        : tr(lang, "not_required")});
        for (String[] row : BanData.rows(e.banInfo)) {
            rows.add(new String[]{banLabel(lang, row[0], row[1]),
                    yesNo(lang, row[2])});
        }

        float tableTop = y + 56f;
        float tableBottom = h - 230f;
        float left = 150f, right = w - 150f;
        float valueMaxW = (right - left) * 0.56f;
        float labelMaxW = (right - left) * 0.40f;
        // Long values wrap to two lines; row heights adapt and
        // the whole table scales to fit the card.
        Paint measure = new Paint(Paint.ANTI_ALIAS_FLAG);
        measure.setTextSize(40f);
        measure.setTypeface(Typeface.create("sans-serif-medium",
                Typeface.BOLD));
        List<List<String>> wrapped = new ArrayList<>();
        float totalH = 0f;
        for (String[] row : rows) {
            List<String> lines = wrapValue(row[1], measure, valueMaxW);
            wrapped.add(lines);
            totalH += lines.size() > 1 ? 148f : 104f;
        }
        float scale = Math.min(1f,
                (tableBottom - tableTop) / Math.max(1f, totalH));
        float font = Math.max(27f, 42f * scale);
        Paint labelP = new Paint(Paint.ANTI_ALIAS_FLAG);
        labelP.setTextSize(font);
        labelP.setColor(pal.sub);
        labelP.setTypeface(Typeface.create("sans-serif-medium",
                Typeface.BOLD));
        Paint valueP = new Paint(Paint.ANTI_ALIAS_FLAG);
        valueP.setTextSize(font + 2f);
        valueP.setColor(pal.text);
        valueP.setTextAlign(Paint.Align.RIGHT);
        valueP.setTypeface(Typeface.create("sans-serif-medium",
                Typeface.BOLD));
        float top = tableTop;
        for (int i = 0; i < rows.size(); i++) {
            List<String> lines = wrapped.get(i);
            float rowH = (lines.size() > 1 ? 148f : 104f) * scale;
            RectF band = new RectF(left - 28f, top + 6f, right + 28f,
                    top + rowH - 6f);
            p.setColor(i % 2 == 0
                    ? Ui.alpha(pal.accent, pal.light ? 22 : 30)
                    : Ui.alpha(pal.stroke, 52));
            c.drawRoundRect(band, 22f, 22f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.6f);
            p.setColor(pal.stroke);
            c.drawRoundRect(band, 22f, 22f, p);
            p.setStyle(Paint.Style.FILL);
            Paint lp = new Paint(labelP);
            fitText(lp, rows.get(i)[0], labelMaxW);
            float labelBaseline = lines.size() > 1
                    ? top + rowH / 2f - font * 0.55f
                    : top + rowH / 2f + font * 0.36f;
            c.drawText(rows.get(i)[0], left, labelBaseline, lp);
            for (int li = 0; li < lines.size(); li++) {
                Paint vp = new Paint(valueP);
                fitText(vp, lines.get(li), valueMaxW);
                float baseline = lines.size() > 1
                        ? top + rowH / 2f + (li == 0
                                ? -font * 0.55f : font * 0.95f)
                        : top + rowH / 2f + font * 0.36f;
                c.drawText(lines.get(li), right, baseline, vp);
            }
            top += rowH;
        }

        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        text.setTextSize(38f);
        text.setColor(pal.accent);
        c.drawText(MainActivity.BRAND + "  ·  @venom_mod_bot", cx, h - 132f, text);
        if (logo != null && !logo.isRecycled()) logo.recycle();
        return bmp;
    }

    /** Background: render + write the result image file. */
    static File prepareResultImage(Activity act, Store.Entry e,
                                   Ui.Palette pal, String lang) {
        Bitmap bmp = null;
        try {
            bmp = resultCard(act, e, pal, lang);
            File f = sharedFile(act, "result.png");
            FileOutputStream out = new FileOutputStream(f);
            boolean ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.close();
            return ok ? f : null;
        } catch (Exception | OutOfMemoryError ex) {
            return null;
        } finally {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
    }

    /** UI thread: open the share chooser for a prepared image. */
    static void sharePreparedImage(Activity act, File f, String lang) {
        sharePreparedImage(act, f, lang, null);
    }

    /** UI thread: share the result image with its caption. */
    static void sharePreparedImage(Activity act, File f, String lang,
                                   String caption) {
        shareUri(act, ShareProvider.uriFor(f.getName()), "image/png",
                tr(lang, "share_image"), caption);
    }

    /**
     * Save to gallery (background-safe). Android 10+: MediaStore.
     * Android 7-9: app Pictures folder + media scan, no broad
     * storage permission. Returns true on success.
     */
    static boolean saveResultImage(Activity act, Store.Entry e,
                                   Ui.Palette pal, String lang) {
        Bitmap bmp = null;
        try {
            bmp = resultCard(act, e, pal, lang);
            String name = "venom-result-" + e.checkedAt + "-"
                    + System.currentTimeMillis() + ".png";
            boolean ok;
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                values.put(MediaStore.Images.Media.MIME_TYPE,
                        "image/png");
                values.put(MediaStore.Images.Media.RELATIVE_PATH,
                        "Pictures/Venom Ban Checker");
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
                Uri uri = act.getContentResolver().insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        values);
                if (uri == null) return false;
                OutputStream out =
                        act.getContentResolver().openOutputStream(uri);
                if (out == null) return false;
                ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
                out.close();
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                act.getContentResolver().update(uri, values, null, null);
            } else {
                File dir = act.getExternalFilesDir(
                        android.os.Environment.DIRECTORY_PICTURES);
                if (dir == null) dir = act.getFilesDir();
                File sub = new File(dir, "Venom Ban Checker");
                if (!sub.exists()) sub.mkdirs();
                File f = new File(sub, name);
                FileOutputStream out = new FileOutputStream(f);
                ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
                out.close();
                if (ok) {
                    android.media.MediaScannerConnection.scanFile(
                            act, new String[]{f.getAbsolutePath()},
                            new String[]{"image/png"}, null);
                }
            }
            return ok;
        } catch (Exception | OutOfMemoryError ex) {
            return false;
        } finally {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
    }

    /** Background: build the CSV file (BOM + formula-safe cells). */
    static File prepareHistoryCsv(Activity act,
                                  List<Store.Entry> history,
                                  String lang) {
        try {
            java.util.LinkedHashMap<String, String> extraCols =
                    new java.util.LinkedHashMap<>();
            for (Store.Entry e : history) {
                for (String[] row : BanData.rows(e.banInfo)) {
                    extraCols.put(row[0],
                            banLabel(lang, row[0], row[1]));
                }
            }
            List<String> headerList = new ArrayList<>(
                    java.util.Arrays.asList(
                            tr(lang, "phone_number"),
                            tr(lang, "country"),
                            tr(lang, "ban_status"),
                            tr(lang, "official"),
                            tr(lang, "source_label_csv")));
            List<String> extraKeys =
                    new ArrayList<>(extraCols.keySet());
            for (String k : extraKeys) headerList.add(extraCols.get(k));
            headerList.add(tr(lang, "checked_at"));
            headerList.add(tr(lang, "checked_at_iso"));
            String[] header = headerList.toArray(new String[0]);
            List<String[]> rows = new ArrayList<>();
            for (Store.Entry e : history) {
                java.util.Map<String, String> byKey =
                        new java.util.HashMap<>();
                for (String[] row : BanData.rows(e.banInfo)) {
                    byKey.put(row[0], yesNo(lang, row[2]));
                }
                List<String> cells = new ArrayList<>();
                cells.add(e.phone);
                cells.add(e.countryName == null ? "" : e.countryName);
                cells.add(statusText(lang, e.status));
                cells.add("unknown".equals(e.status)
                        ? tr(lang, "status_unknown")
                        : e.needOfficialWa ? tr(lang, "required")
                        : tr(lang, "not_required"));
                cells.add(sourceText(lang, e.source));
                for (String k : extraKeys) {
                    String v = byKey.get(k);
                    cells.add(v == null ? "" : v);
                }
                cells.add(MainActivity.fmtDateTime(e.checkedAt));
                cells.add(Csv.isoUtc(e.checkedAt));
                rows.add(cells.toArray(new String[0]));
            }
            File f = sharedFile(act, "venom-history.csv");
            FileOutputStream out = new FileOutputStream(f);
            out.write(Csv.build(header, rows).getBytes("UTF-8"));
            out.close();
            return f;
        } catch (Exception | OutOfMemoryError ex) {
            return null;
        }
    }

    /** UI thread: open the share chooser for a prepared CSV. */
    static void sharePreparedCsv(Activity act, File f, String lang) {
        shareUri(act, ShareProvider.uriFor(f.getName()), "text/csv",
                tr(lang, "export_history"));
    }

    private static String val(Map<String, Object> info, String key) {
        if (info == null || !info.containsKey(key)) return "";
        String v = MainActivity.formatBanValue(key, info.get(key));
        return v == null ? "" : v;
    }
}
