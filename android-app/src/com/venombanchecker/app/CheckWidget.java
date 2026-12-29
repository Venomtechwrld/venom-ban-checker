package com.venombanchecker.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.RemoteViews;

/**
 * Home-screen quick-check widget: tap opens the app ready to
 * check. Colours follow the saved app theme and the label uses
 * the saved language, in standard wording.
 */
public class CheckWidget extends AppWidgetProvider {
    /** Refresh every placed widget (theme/language changed). */
    static void refreshAll(Context ctx) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            int[] ids = mgr.getAppWidgetIds(
                    new android.content.ComponentName(
                            ctx, CheckWidget.class));
            if (ids == null || ids.length == 0) return;
            Intent i = new Intent(ctx, CheckWidget.class);
            i.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
            i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids);
            ctx.sendBroadcast(i);
        } catch (Exception ignored) {}
    }

    @Override public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) {
            RemoteViews views = new RemoteViews(ctx.getPackageName(), R.layout.widget_check);
            try {
                Store store = Store.get(ctx);
                boolean night = (ctx.getResources().getConfiguration()
                        .uiMode & android.content.res.Configuration
                        .UI_MODE_NIGHT_MASK)
                        == android.content.res.Configuration
                        .UI_MODE_NIGHT_YES;
                Ui.Palette pal = Ui.theme(
                        Ui.resolveTheme(store.theme(), night));
                String lang = Notify.lang(ctx);
                views.setInt(R.id.widget_root, "setBackgroundResource",
                        R.drawable.widget_background);
                views.setTextColor(R.id.widget_brand, pal.text);
                views.setTextViewText(R.id.widget_check,
                        I18n.t(lang, "check_number"));
                views.setInt(R.id.widget_check, "setBackgroundResource",
                        R.drawable.widget_button);
                views.setTextColor(R.id.widget_check, pal.onAccent);
                views.setContentDescription(R.id.widget_root,
                        MainActivity.BRAND + " · "
                                + I18n.t(lang, "check_number"));
            } catch (Exception ignored) {}
            Intent open = new Intent(ctx, MainActivity.class);
            open.putExtra("widgetCheck", true);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(ctx, id, open, flags);
            views.setOnClickPendingIntent(R.id.widget_root, pi);
            mgr.updateAppWidget(id, views);
        }
    }
}
