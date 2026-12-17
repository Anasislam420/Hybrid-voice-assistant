package com.anas.ai.calling.controls

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Optional movable Floating Stop AI pill via TYPE_ACCESSIBILITY_OVERLAY.
 * Positioned near top-end so it does not obstruct bottom/center call controls.
 */
class FloatingCallController(
    private val onStopRequested: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var serviceRef: AccessibilityService? = null
    private var wm: WindowManager? = null
    private var overlayView: LinearLayout? = null
    private var statusTextView: TextView? = null

    fun attachAccessibilityService(service: AccessibilityService?) {
        serviceRef = service
        wm = service?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (service == null) {
            hide()
        }
    }

    fun show(statusLabel: String) {
        mainHandler.post {
            val svc = serviceRef ?: return@post
            val windowManager = wm ?: return@post
            if (overlayView != null) {
                statusTextView?.text = "STOP AI • $statusLabel"
                return@post
            }

            val dm = svc.resources.displayMetrics
            val dp = { v: Int -> (v * dm.density).toInt() }

            val bg = GradientDrawable().apply {
                setColor(0xEEB91C1C.toInt())
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), 0x66FFFFFF)
            }

            val label = TextView(svc).apply {
                text = "STOP AI • $statusLabel"
                setTextColor(Color.WHITE)
                textSize = 12f
                setPadding(dp(14), dp(8), dp(14), dp(8))
            }
            statusTextView = label

            val container = LinearLayout(svc).apply {
                orientation = LinearLayout.HORIZONTAL
                background = bg
                elevation = dp(8).toFloat()
                addView(label)
            }

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(12)
                y = dp(76)
            }

            var sx = 0f; var sy = 0f; var wx = 0; var wy = 0; var dragged = false
            container.setOnTouchListener { _: View, e: MotionEvent ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = e.rawX; sy = e.rawY; wx = lp.x; wy = lp.y; dragged = false; true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (sx - e.rawX).toInt()
                        val dy = (e.rawY - sy).toInt()
                        if (abs(dx) > dp(6) || abs(dy) > dp(6)) dragged = true
                        if (dragged) {
                            lp.x = wx + dx
                            lp.y = wy + dy
                            try { windowManager.updateViewLayout(container, lp) } catch (_: Throwable) {}
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!dragged) {
                            onStopRequested()
                        }
                        true
                    }
                    else -> false
                }
            }

            try {
                windowManager.addView(container, lp)
                overlayView = container
            } catch (_: Throwable) {
                overlayView = null
            }
        }
    }

    fun hide() {
        mainHandler.post {
            val view = overlayView ?: return@post
            try {
                wm?.removeView(view)
            } catch (_: Throwable) {}
            overlayView = null
            statusTextView = null
        }
    }
}
