package com.offnote.app

import android.app.Activity
import android.view.WindowManager

/**
 * Screens that show note text or tokens: keep them out of Recents
 * thumbnails and screenshots. Call in onCreate before setContent.
 */
fun Activity.secureWindow() {
    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
}
