package dev.rokidpad.glasses

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * A mouse pointer over all apps, and taps where it points. Both need an accessibility service:
 * Android keeps touches from going through windows that ordinary apps lay over others.
 */
class Pointer(private val service: AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private val windows = service.getSystemService(WindowManager::class.java)
    private val bounds = windows.maximumWindowMetrics.bounds
    private var x = bounds.exactCenterX()
    private var y = bounds.exactCenterY()
    private var view: View? = null
    private val hideLater = Runnable { hide() }

    val visible get() = view != null

    private val layout = WindowManager.LayoutParams(
        ARROW_WIDTH, ARROW_HEIGHT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    fun move(dx: Int, dy: Int) {
        x = (x + dx * SCALE).coerceIn(0f, bounds.width() - 1f)
        y = (y + dy * SCALE).coerceIn(0f, bounds.height() - 1f)
        layout.x = x.toInt()
        layout.y = y.toInt()
        val shown = view
        if (shown != null) windows.updateViewLayout(shown, layout)
        else view = Arrow(service).also { windows.addView(it, layout) }
        main.removeCallbacks(hideLater)
        main.postDelayed(hideLater, HIDE_AFTER_MS)
    }

    /** Taps at the pointer. If it was hidden it is only shown, as nobody saw what it would hit. */
    fun click(): Boolean {
        val seen = visible
        move(0, 0)
        if (!seen) return true
        val point = Path().apply { moveTo(x, y) }
        val tap = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(point, 0, 60)).build()
        return service.dispatchGesture(tap, null, null)
    }

    fun hide() {
        main.removeCallbacks(hideLater)
        view?.let { windows.removeView(it) }
        view = null
    }

    private class Arrow(context: Context) : View(context) {
        private val shape = Path().apply {
            moveTo(2f, 2f); lineTo(2f, 27f); lineTo(8f, 21f); lineTo(13f, 32f)
            lineTo(18f, 30f); lineTo(13f, 19f); lineTo(21f, 19f); close()
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x40, 0xFF, 0x5E) }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawPath(shape, fill)
            canvas.drawPath(shape, edge)
        }
    }

    private companion object {
        const val ARROW_WIDTH = 24
        const val ARROW_HEIGHT = 35

        /** Glasses pixels per unit from the watch: a swipe of Wrist Remote is 250 to 400 units. */
        const val SCALE = 0.6f
        const val HIDE_AFTER_MS = 10_000L
    }
}
