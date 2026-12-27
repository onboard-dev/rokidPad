package dev.rokidpad.glasses

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import dev.rokidpad.mozc.Conversion

/** The page of [size] that holds [focused]. */
fun page(count: Int, focused: Int, size: Int): IntRange {
    val first = focused / size * size
    return first until minOf(first + size, count)
}

/** The candidates of a conversion, in the half of the display where the text is not. */
class CandidatePanel(private val context: Context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private var view: LinearLayout? = null

    /** Whether the text is in the lower half. */
    var textIsLow = false
        set(value) {
            if (field == value) return
            field = value
            view?.let { windows.updateViewLayout(it, layout()) }
        }

    fun show(conversion: Conversion) {
        if (!Settings.canDrawOverlays(context)) return
        val panel = view ?: LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 10, 16, 10)
            background = GradientDrawable().apply { setColor(Color.BLACK); setStroke(2, GREEN); cornerRadius = 20f }
        }
        panel.removeAllViews()
        if (conversion.segments.size > 1) {
            val line = SpannableStringBuilder()
            for (segment in conversion.segments) {
                val start = line.length
                line.append(segment.text)
                line.setSpan(ForegroundColorSpan(if (segment.focused) GREEN else DIM), start, line.length, 0)
                if (segment.focused) line.setSpan(UnderlineSpan(), start, line.length, 0)
                line.append(' ')
            }
            panel.addView(text(line).apply { maxLines = 3 })
        }
        for (i in page(conversion.candidates.size, conversion.focused, PAGE)) {
            panel.addView(text(conversion.candidates[i]).apply {
                maxLines = 1
                if (i == conversion.focused) {
                    setTextColor(Color.BLACK)
                    typeface = Typeface.DEFAULT_BOLD
                    background = GradientDrawable().apply { setColor(GREEN); cornerRadius = 10f }
                }
            })
        }
        panel.addView(text("${conversion.focused + 1} / ${conversion.candidates.size}").apply {
            textSize = 13f
            gravity = Gravity.END
            setTextColor(DIM)
        })
        if (view == null) windows.addView(panel, layout())
        view = panel
    }

    fun hide() {
        view?.let { windows.removeView(it) }
        view = null
    }

    private fun text(value: CharSequence) = TextView(context).apply {
        text = value
        textSize = 20f
        setTextColor(GREEN)
        ellipsize = TextUtils.TruncateAt.END
        setPadding(12, 2, 12, 2)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun layout() = WindowManager.LayoutParams(
        380, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.CENTER_HORIZONTAL or if (textIsLow) Gravity.TOP else Gravity.BOTTOM
        y = 24
    }

    private companion object {
        const val PAGE = 5
        val GREEN = Color.rgb(0x40, 0xFF, 0x5E)
        val DIM = Color.rgb(0x2A, 0xA0, 0x3C)
    }
}
