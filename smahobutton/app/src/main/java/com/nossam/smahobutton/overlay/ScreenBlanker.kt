package com.nossam.smahobutton.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.nossam.smahobutton.logic.BlankHold
import com.nossam.smahobutton.runtime.SmahoRuntime

/**
 * Covers the whole display in black without locking the phone, so NFC payment still works.
 * A still hold of about 600 ms, screen-off, or a second toggle removes it.
 */
object ScreenBlanker {
    private var owner: Context? = null
    private var view: View? = null
    private var receiver: BroadcastReceiver? = null
    private var hold: BlankHold? = null
    private var holdRunnable: Runnable? = null
    private var revealed = false

    val showing: Boolean get() = view != null && !revealed
    val covering: Boolean get() = view != null

    fun toggle(context: Context, windowType: Int): Boolean {
        if (view != null) {
            hide()
            return true
        }
        return show(context, windowType)
    }

    fun show(context: Context, windowType: Int): Boolean {
        if (view != null) return true
        val wm = context.getSystemService(WindowManager::class.java) ?: return false
        val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        val tracker = BlankHold(slopPx = slop)
        hold = tracker
        revealed = false
        val blank = View(context).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            setOnTouchListener { touched, event ->
                onTouch(touched, event, tracker)
                true
            }
        }
        val params = layout(context, windowType)
        return try {
            wm.addView(blank, params)
            owner = context
            view = blank
            watchScreenOff(context)
            true
        } catch (_: Exception) {
            hide()
            false
        }
    }

    fun hide() {
        val blank = view
        val host = owner
        cancelHold()
        view = null
        owner = null
        hold = null
        revealed = false
        receiver?.let { pending ->
            receiver = null
            if (host != null) runCatching { host.unregisterReceiver(pending) }
        }
        if (blank != null && host != null) {
            val wm = host.getSystemService(WindowManager::class.java)
            if (wm != null) runCatching { wm.removeView(blank) }
        }
        if (blank != null) SmahoRuntime.refreshButtons()
    }

    fun hideIfOwnedBy(context: Context) {
        if (owner === context) hide()
    }

    fun relayout() {
        val blank = view ?: return
        val host = owner ?: return
        val wm = host.getSystemService(WindowManager::class.java) ?: return
        val type = (blank.layoutParams as? WindowManager.LayoutParams)?.type ?: return
        runCatching { wm.updateViewLayout(blank, layout(host, type)) }
    }

    private fun onTouch(touched: View, event: MotionEvent, tracker: BlankHold) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelHold()
                tracker.onDown(event.rawX, event.rawY, SystemClock.uptimeMillis())
                val runnable = Runnable {
                    if (tracker.onHoldElapsed(SystemClock.uptimeMillis())) {
                        reveal(touched)
                    }
                }
                holdRunnable = runnable
                touched.postDelayed(runnable, BlankHold.HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                if (tracker.onMove(event.rawX, event.rawY)) cancelHold()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracker.onUp()
                cancelHold()
                if (revealed) hide()
            }
        }
    }

    private fun reveal(touched: View) {
        if (view !== touched || revealed) return
        revealed = true
        touched.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        touched.setBackgroundColor(Color.TRANSPARENT)
        SmahoRuntime.refreshButtons()
    }

    private fun cancelHold() {
        val pending = holdRunnable ?: return
        holdRunnable = null
        view?.removeCallbacks(pending)
    }

    private fun layout(context: Context, windowType: Int): WindowManager.LayoutParams {
        val wm = context.getSystemService(WindowManager::class.java)
        val bounds = if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds
        } else {
            val metrics = context.resources.displayMetrics
            android.graphics.Rect(0, 0, metrics.widthPixels, metrics.heightPixels)
        }
        return WindowManager.LayoutParams(
            bounds.width(),
            bounds.height(),
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                fitInsetsSides = 0
                setFitInsetsIgnoringVisibility(true)
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun watchScreenOff(context: Context) {
        val pending = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) hide()
            }
        }
        receiver = pending
        ContextCompat.registerReceiver(
            context,
            pending,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}
