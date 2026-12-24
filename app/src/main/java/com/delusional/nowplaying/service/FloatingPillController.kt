package com.delusional.nowplaying.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.delusional.nowplaying.data.ActiveActivity
import com.delusional.nowplaying.util.SystemChecks
import kotlin.math.abs

class FloatingPillController(private val context: Context) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pillView: LinearLayout? = null
    private var dotView: View? = null
    private var textView: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var collapsed = false

    fun update(activity: ActiveActivity?, enabled: Boolean) {
        mainHandler.post {
            if (!enabled || activity == null || !SystemChecks.hasOverlayPermission(context)) {
                hideInternal()
                return@post
            }
            ensureView()
            val elapsed = SystemChecks.formatDuration(System.currentTimeMillis() - activity.startTimeMs)
            textView?.text = if (collapsed) {
                elapsed
            } else {
                val shortName = if (activity.displayName.length > 18) {
                    activity.displayName.take(17) + "…"
                } else {
                    activity.displayName
                }
                "$shortName • $elapsed"
            }
            pillView?.visibility = View.VISIBLE
        }
    }

    fun hide() {
        mainHandler.post { hideInternal() }
    }

    private fun hideInternal() {
        val v = pillView ?: return
        try {
            windowManager.removeView(v)
        } catch (_: Throwable) {
        }
        pillView = null
        dotView = null
        textView = null
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    private fun ensureView() {
        if (pillView != null) return

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(7f), dp(14f), dp(7f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24f).toFloat()
                setColor(Color.parseColor("#E6161925"))
                setStroke(dp(1f), Color.parseColor("#5865F2"))
            }
            elevation = dp(6f).toFloat()
        }

        val dot = View(context).apply {
            val size = dp(8f)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dp(8f)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#3BA55D"))
            }
        }

        val label = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
        }

        container.addView(dot)
        container.addView(label)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16f)
            y = dp(48f)
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    lp.x = initialX + dx
                    lp.y = initialY + dy
                    try {
                        windowManager.updateViewLayout(container, lp)
                    } catch (_: Throwable) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        collapsed = !collapsed
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(container, lp)
            pillView = container
            dotView = dot
            textView = label
            params = lp
        } catch (_: Throwable) {
        }
    }
}
