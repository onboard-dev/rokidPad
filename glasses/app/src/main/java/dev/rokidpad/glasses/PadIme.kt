package dev.rokidpad.glasses

import android.content.ComponentName
import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.UnderlineSpan
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import dev.rokidpad.mozc.Conversion
import dev.rokidpad.mozc.Converter
import kotlin.concurrent.thread

/**
 * An input method without a keyboard. Only the current input method may send keys to
 * whatever app is in front without root, so RokidPad becomes it while the watch is connected.
 */
class PadIme : InputMethodService() {
    override fun onCreate() {
        super.onCreate()
        current = this
    }

    override fun onDestroy() {
        if (current === this) current = null
        endConversion()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onCreateInputView(): View? = null
    override fun onEvaluateInputViewShown() = false
    override fun onEvaluateFullscreenMode() = false

    private fun press(code: Int): Boolean {
        val connection = currentInputConnection ?: return false
        val now = SystemClock.uptimeMillis()
        // Not FLAG_KEEP_TOUCH_MODE: arrows have to move the focus.
        fun event(action: Int) = KeyEvent(
            now, now, action, code, 0, 0, -1, 0, KeyEvent.FLAG_SOFT_KEYBOARD, InputDevice.SOURCE_KEYBOARD,
        )
        return connection.sendKeyEvent(event(KeyEvent.ACTION_DOWN)) &&
            connection.sendKeyEvent(event(KeyEvent.ACTION_UP))
    }

    private val main = Handler(Looper.getMainLooper())
    private val panel by lazy { CandidatePanel(this) }
    private var converting = false

    /** The unfinished text in the field. */
    private var shown = ""

    /**
     * Unfinished text that the field kept as finished when the connection to it ended, as it
     * does when the display goes off. The watch does not know and goes on where it was.
     */
    private var left = ""

    private fun compose(text: CharSequence, connection: InputConnection): Boolean {
        shown = text.toString()
        return connection.setComposingText(text, 1)
    }

    private fun commit(text: String, connection: InputConnection): Boolean {
        shown = ""
        return connection.commitText(text, 1)
    }

    private fun leaveField() {
        if (shown.isNotEmpty()) left = shown
        shown = ""
        endConversion()
    }

    /** Takes [left] back out of the field. Returns whether it was there. */
    private fun takeBack(connection: InputConnection): Boolean {
        val text = left
        left = ""
        if (text.isEmpty() || connection.getTextBeforeCursor(text.length, 0)?.toString() != text) return false
        return connection.deleteSurroundingText(text.length, 0)
    }

    /** Asked for while the engine was still loading. */
    private var waiting: Convert? = null

    private fun type(command: TextCommand): Boolean {
        val connection = currentInputConnection ?: return false
        val field = currentInputEditorInfo ?: return false
        if (field.inputType == InputType.TYPE_NULL) return false
        load(this) // so that it is there once the text is typed
        if (command !is Adjust) waiting = null
        val before = left
        val wasLeft = command !is Adjust && takeBack(connection)
        return when (command) {
            is Compose -> { endConversion(); compose(command.text, connection) }
            is Commit -> { endConversion(); commit(command.text, connection) }
            is Convert -> { convert(command, connection, field); true }
            is Adjust -> {
                if (converting) converter?.step(command.step)?.let { show(it, connection) }
                true
            }
            is Finish -> {
                val text = (if (converting) converter?.finish() else null) ?: if (wasLeft) before else command.text
                endConversion()
                main.postDelayed({ converter?.save() }, 3000)
                commit(text, connection)
            }
            DeleteBack -> press(KeyEvent.KEYCODE_DEL)
            EnterKey -> {
                val action = field.imeOptions and EditorInfo.IME_MASK_ACTION
                val plain = field.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 ||
                    action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED
                if (plain) press(KeyEvent.KEYCODE_ENTER) else connection.performEditorAction(action)
            }
        }
    }

    private fun convert(command: Convert, connection: InputConnection, field: EditorInfo) {
        endConversion()
        compose(command.text, connection)
        if (isPassword(field.inputType)) return
        if (loading) {
            waiting = command
            return
        }
        val private = field.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        val started = SystemClock.uptimeMillis()
        val conversion = converter?.start(command.text, private)
        Log.d(TAG, "converted=${conversion != null} in ${SystemClock.uptimeMillis() - started} ms")
        if (conversion == null) return
        converting = true
        connection.requestCursorUpdates(InputConnection.CURSOR_UPDATE_IMMEDIATE or InputConnection.CURSOR_UPDATE_MONITOR)
        show(conversion, connection)
    }

    private fun show(conversion: Conversion, connection: InputConnection) {
        val text = SpannableStringBuilder()
        for (segment in conversion.segments) {
            val start = text.length
            text.append(segment.text)
            text.setSpan(UnderlineSpan(), start, text.length, Spanned.SPAN_COMPOSING or Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (segment.focused && conversion.segments.size > 1) {
                text.setSpan(BackgroundColorSpan(0x6640FF5E), start, text.length, Spanned.SPAN_COMPOSING or Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        compose(text, connection)
        panel.show(conversion)
    }

    private fun endConversion() {
        waiting = null
        if (!converting) return
        converting = false
        converter?.cancel() // does nothing after finish()
        currentInputConnection?.requestCursorUpdates(0)
        panel.hide()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (restarting) return
        leaveField()
        panel.textIsLow = false
    }

    override fun onFinishInput() {
        super.onFinishInput()
        leaveField()
    }

    /** Tells where the text is, so that the candidates do not cover it. */
    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        // Web views may report the unfinished characters only.
        val first = info.composingTextStart.takeIf { it >= 0 }?.let { info.getCharacterBounds(it) }
        val y = if (info.insertionMarkerBottom.isNaN()) first?.bottom ?: return else info.insertionMarkerBottom
        val point = floatArrayOf(0f, y)
        info.matrix.mapPoints(point)
        panel.textIsLow = point[1] > resources.displayMetrics.heightPixels / 2
    }

    companion object {
        private const val TAG = "RokidPad"
        private var converter: Converter? = null
        private var loadStarted = false
        private val loading get() = loadStarted && !loaded
        private var loaded = false

        /** Once per process, whatever comes of it. */
        private fun load(context: Context) {
            if (loadStarted) return
            loadStarted = true
            val app = context.applicationContext
            thread(name = "mozc") {
                val started = SystemClock.uptimeMillis()
                val result = Converter.load(app)
                Handler(Looper.getMainLooper()).post {
                    Log.i(TAG, "Mozc ready=${result != null} in ${SystemClock.uptimeMillis() - started} ms")
                    converter = result
                    loaded = true
                    current?.run { waiting?.let { type(it) } }
                }
            }
        }

        private fun isPassword(inputType: Int): Boolean {
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            return when (inputType and InputType.TYPE_MASK_CLASS) {
                InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else -> false
            }
        }

        private var current: PadIme? = null
        private const val PREVIOUS = "previous_ime"

        /** The app that keys go to now, or null while the input method is not bound. */
        val target: String? get() = current?.currentInputEditorInfo?.packageName
            ?: current?.currentInputBinding?.let { b -> current?.packageManager?.getNameForUid(b.uid) }

        fun send(code: Int) = current?.press(code) ?: false

        /** False if no text field has the focus. */
        fun send(command: TextCommand) = current?.type(command) ?: false

        private fun id(c: Context) = ComponentName(c, PadIme::class.java).flattenToShortString()
        private fun prefs(c: Context) = c.getSharedPreferences("pad", Context.MODE_PRIVATE)
        private fun selected(c: Context) =
            Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)

        fun isSelected(c: Context) = selected(c) == id(c)

        /** Become the input method, remembering the one to give back. Needs WRITE_SECURE_SETTINGS. */
        fun select(c: Context) {
            val r = c.contentResolver
            val enabled = Settings.Secure.getString(r, Settings.Secure.ENABLED_INPUT_METHODS).orEmpty()
            if (enabled.split(':').none { it.substringBefore(';') == id(c) }) {
                Settings.Secure.putString(
                    r, Settings.Secure.ENABLED_INPUT_METHODS, if (enabled.isEmpty()) id(c) else "$enabled:${id(c)}",
                )
            }
            val now = selected(c)
            if (now == id(c)) return
            if (!now.isNullOrEmpty()) prefs(c).edit().putString(PREVIOUS, now).apply()
            Settings.Secure.putString(r, Settings.Secure.DEFAULT_INPUT_METHOD, id(c))
        }

        /** Give text input back to the input method that was in use before. */
        fun restore(c: Context) {
            if (!isSelected(c)) return
            val before = prefs(c).getString(PREVIOUS, null) ?: return
            Settings.Secure.putString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, before)
        }
    }
}
