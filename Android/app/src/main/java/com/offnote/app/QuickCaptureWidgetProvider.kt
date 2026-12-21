package com.offnote.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** All four widgets use the same private capture activity and save path. */
abstract class CaptureWidgetProvider(
    private val layout: Int,
    private val requestCode: Int,
    private val mode: String? = null,
) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val intent = Intent(context, QuickCaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (mode != null) {
            // NEW_TASK compares the launch intent when a capture task already exists.
            intent.action = "${context.packageName}.widget.$mode"
            intent.putExtra(EXTRA_START_MODE, mode)
        }
        // Extras do not distinguish PendingIntents. Each widget needs its own request code.
        val openCapture = PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val views = RemoteViews(context.packageName, layout)
        views.setOnClickPendingIntent(R.id.widget_root, openCapture)
        appWidgetIds.forEach { manager.updateAppWidget(it, views) }
    }
}

class QuickCaptureWidgetProvider : CaptureWidgetProvider(R.layout.widget_quick_capture, 0)
class QuickVoiceWidgetProvider : CaptureWidgetProvider(R.layout.widget_quick_voice, 11, "voice")
class QuickTextWidgetProvider : CaptureWidgetProvider(R.layout.widget_quick_text, 12, "text")
class QuickInkWidgetProvider : CaptureWidgetProvider(R.layout.widget_quick_ink, 13, "ink")
