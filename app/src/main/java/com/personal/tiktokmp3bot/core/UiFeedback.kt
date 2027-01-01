package com.personal.tiktokmp3bot.core

import com.personal.tiktokmp3bot.*
import com.personal.tiktokmp3bot.core.*
import com.personal.tiktokmp3bot.network.*
import com.personal.tiktokmp3bot.sync.*
import com.personal.tiktokmp3bot.service.*
import com.personal.tiktokmp3bot.ui.*
import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.BuildConfig

import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton

object UiFeedback {
    /**
     * Gives any button/pill a tactile spring press (scale 0.96 -> 1.0) + light haptic tick.
     * Returns false from the touch listener so normal click & ripple events always fire.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun applyPressEffect(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate()
                        .scaleX(0.955f)
                        .scaleY(0.955f)
                        .alpha(0.88f)
                        .setDuration(65L)
                        .start()
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(140L)
                        .start()
                }
            }
            false
        }
    }

    /** Recursively attaches tactile press feedback to all buttons inside a container. */
    fun attachToButtons(root: View) {
        if (root is Button || root is ImageButton) {
            applyPressEffect(root)
            return
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                attachToButtons(root.getChildAt(i))
            }
        }
    }
}
