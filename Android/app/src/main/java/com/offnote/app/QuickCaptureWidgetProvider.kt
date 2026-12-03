package com.offnote.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * A 1x1 home-screen/lock-screen widget that opens QuickCaptureActivity.
 * Like the notification, it routes the user into the lock-screen capture
 * screen; the note itself is saved by that activity via NoteRepository.
 *
 * The layout is static, so onUpdate only (re)attaches the tap PendingIntent.
 * PendingIntent to a non-exported activity is fine: it's created by this app.
 */
class QuickCaptureWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val openCapture = PendingIntent.getActivity(
            context,
            0,
            Intent(context, QuickCaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val views = RemoteViews(context.packageName, R.layout.widget_quick_capture)
        views.setOnClickPendingIntent(R.id.widget_root, openCapture)

        appWidgetIds.forEach { id -> manager.updateAppWidget(id, views) }
    }
}
