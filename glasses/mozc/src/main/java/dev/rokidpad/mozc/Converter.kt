package dev.rokidpad.mozc

import android.content.Context
import android.util.Log
import com.google.android.apps.inputmethod.libs.mozc.session.MozcJNI
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Command
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Input
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.KeyEvent
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.KeyEvent.SpecialKey
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Output
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Preedit
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.SessionCommand
import java.io.File

data class Segment(val text: String, val focused: Boolean)

/** A conversion as it stands: the segments (文節), and the candidates for the focused one. */
data class Conversion(val segments: List<Segment>, val candidates: List<String>, val focused: Int) {
    val text get() = segments.joinToString("") { it.text }
}

enum class Step { NEXT, PREVIOUS, SEGMENT_RIGHT, SEGMENT_LEFT, LONGER, SHORTER }

/**
 * Kana to kanji conversion by Mozc, all on the device. Mozc is one global engine without locking,
 * so there is one Converter, used from one thread at a time.
 */
class Converter private constructor() {
    private var session = 0L
    private var incognito = false
    private var active = false

    /** Starts converting [kana], dropping an earlier conversion. [private]: neither learn nor use what was learned. */
    fun start(kana: String, private: Boolean): Conversion? {
        if (session == 0L) session = eval(Input.CommandType.CREATE_SESSION)?.id ?: return null
        configure(private)
        cancel()
        active = true
        // As a key string the kana goes in as it is, past the romaji table.
        key(KeyEvent.newBuilder().setKeyString(kana)) ?: return null
        return key(KeyEvent.newBuilder().setSpecialKey(SpecialKey.HENKAN))?.conversion()
    }

    fun step(step: Step): Conversion? {
        val special = when (step) {
            Step.NEXT -> SpecialKey.DOWN
            Step.PREVIOUS -> SpecialKey.UP
            Step.SEGMENT_RIGHT, Step.LONGER -> SpecialKey.RIGHT
            Step.SEGMENT_LEFT, Step.SHORTER -> SpecialKey.LEFT
        }
        val event = KeyEvent.newBuilder().setSpecialKey(special)
        if (step == Step.LONGER || step == Step.SHORTER) event.addModifierKeys(KeyEvent.ModifierKey.SHIFT)
        return key(event)?.conversion()
    }

    /** Ends the conversion, learning from it, and returns the text. */
    fun finish(): String? {
        active = false
        return command(SessionCommand.CommandType.SUBMIT)?.takeIf { it.hasResult() }?.result?.value?.ifEmpty { null }
    }

    fun cancel() {
        // After finish() this would take back what was just learned.
        if (active) command(SessionCommand.CommandType.REVERT)
        active = false
    }

    /** Writes what was learned to disk. */
    fun save() {
        eval(Input.CommandType.SYNC_DATA)
    }

    private var configured = false

    private fun configure(private: Boolean) {
        if (configured && private == incognito) return
        val config = eval(Input.CommandType.GET_CONFIG)?.config ?: return
        // Without the cascading window all candidates are in one list.
        eval(Input.CommandType.SET_CONFIG) {
            setConfig(config.toBuilder().setUseCascadingWindow(false).setIncognitoMode(private))
        }
        configured = true
        incognito = private
    }

    private fun Output.conversion(): Conversion? {
        if (!hasPreedit() || !hasAllCandidateWords() || !allCandidateWords.hasFocusedIndex()) return null
        return Conversion(
            preedit.segmentList.map { Segment(it.value, it.annotation == Preedit.Segment.Annotation.HIGHLIGHT) },
            allCandidateWords.candidatesList.map { it.value },
            allCandidateWords.focusedIndex,
        )
    }

    private fun key(event: KeyEvent.Builder) = eval(Input.CommandType.SEND_KEY) { setId(session).setKey(event) }

    private fun command(type: SessionCommand.CommandType) =
        eval(Input.CommandType.SEND_COMMAND) { setId(session).setCommand(SessionCommand.newBuilder().setType(type)) }

    private fun eval(type: Input.CommandType, fill: Input.Builder.() -> Unit = {}): Output? {
        val input = Input.newBuilder().setType(type).apply(fill)
        val answer = MozcJNI.evalCommand(Command.newBuilder().setInput(input).build().toByteArray())
        val output = answer?.let { Command.parseFrom(it).output }
        if (output != null && output.errorCode == Output.ErrorCode.SESSION_SUCCESS) return output
        Log.w(TAG, "$type failed")
        if (type == Input.CommandType.SEND_KEY || type == Input.CommandType.SEND_COMMAND) session = 0L // a new one next time
        return null
    }

    companion object {
        private const val TAG = "RokidPad"

        /** Loads the engine; takes a while the first time after an update. Call once, off the main thread. */
        fun load(context: Context): Converter? = runCatching {
            System.loadLibrary("mozc")
            check(MozcJNI.initialize()) { "initialize" }
            val profile = File(context.filesDir, "mozc").apply { mkdirs() }
            val data = dataFile(context)
            runCatching { check(MozcJNI.setEncryptionKey(ProfileKey.get(context, profile))) }
                .onFailure { Log.w(TAG, "Mozc will not remember what it learns", it) }
            check(MozcJNI.onPostLoad(profile.path, data.path)) { "onPostLoad" }
            Converter()
        }.onFailure { Log.e(TAG, "no kana conversion", it) }.getOrNull()

        /** Mozc maps its dictionary from a real file. The name changes with each install. */
        private fun dataFile(context: Context): File {
            val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            val directory = File(context.filesDir, "dictionary").apply { mkdirs() }
            val file = File(directory, "$version.data")
            if (file.isFile) return file
            directory.listFiles()?.forEach { it.delete() }
            val part = File(directory, "part")
            context.assets.open("mozc.data").use { from -> part.outputStream().use { from.copyTo(it); it.fd.sync() } }
            check(part.renameTo(file))
            return file
        }
    }
}
