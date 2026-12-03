package com.offnote.app

import android.view.MotionEvent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * Tracks the stylus barrel button so the ink canvas can switch to erase.
 * Contact events flow through [dispatchTouchEvent]; hover and
 * button-press/release flow through [dispatchGenericMotionEvent]. Only
 * stylus-tool events with a stylus button bit count - finger touches never
 * match. Compose reads [eraseDown] directly; the gesture picks the value up
 * via rememberUpdatedState.
 */
class StylusButtonTracker {
    var eraseDown by mutableStateOf(false)
        private set

    fun update(ev: MotionEvent) {
        var stylusTool = false
        for (i in 0 until ev.pointerCount) {
            val tool = ev.getToolType(i)
            if (tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER) {
                stylusTool = true
                break
            }
        }
        val erase = stylusTool &&
            (ev.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0
        if (erase != eraseDown) eraseDown = erase
    }
}
