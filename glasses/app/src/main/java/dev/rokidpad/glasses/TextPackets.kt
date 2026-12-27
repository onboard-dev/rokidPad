package dev.rokidpad.glasses

import dev.rokidpad.mozc.Step

/** Text typed on the watch. */
sealed interface TextCommand : Command

/** The whole unfinished text so far, replacing what was shown of it. Ends a conversion. */
data class Compose(val text: String) : TextCommand

/** The finished text, replacing the unfinished one. */
data class Commit(val text: String) : TextCommand

/** Start converting [text], the whole unfinished text. */
data class Convert(val text: String) : TextCommand

/** Change the conversion that is going on. */
data class Adjust(val step: Step) : TextCommand

/** Accept the conversion. [text] is the unconverted text, in case there is no conversion here. */
data class Finish(val text: String) : TextCommand

data object DeleteBack : TextCommand
data object EnterKey : TextCommand

/**
 * An addition of RokidPad to the protocol, 20 bytes at most as Bluetooth LE guarantees no more:
 *
 * [0x10][1=compose, 2=commit, 5=convert, 6=finish][message id][part number << 4 | parts][UTF-16 LE, up to 8 units]
 * [0x10][3=delete back, 4=enter][message id][any]
 * [0x10][7=adjust][message id][1.. = position in Step]
 *
 * Each message carries the whole text, so one that got lost is made good by the next.
 */
class TextPackets {
    private val text = StringBuilder()
    private var message = -1
    private var next = 0

    fun reset() {
        next = 0
        message = -1
    }

    /** Returns the command once its last part is there. */
    fun parse(p: ByteArray): TextCommand? {
        if (p.size < 4) return null
        val op = p[1].toInt()
        if (op == 3) return DeleteBack
        if (op == 4) return EnterKey
        if (op == 7) return Step.entries.getOrNull(p[3] - 1)?.let(::Adjust)
        val id = (op shl 8) or (p[2].toInt() and 0xff)
        val part = (p[3].toInt() and 0xf0) shr 4
        val parts = p[3].toInt() and 0x0f
        if (part == 0) {
            text.clear()
            message = id
            next = 0
        }
        if (id != message || part != next || part >= parts) {
            reset()
            return null
        }
        for (i in 4 until p.size - 1 step 2) {
            text.append(((p[i].toInt() and 0xff) or ((p[i + 1].toInt() and 0xff) shl 8)).toChar())
        }
        next++
        if (next < parts) return null
        reset()
        return when (op) {
            1 -> Compose(text.toString())
            2 -> Commit(text.toString())
            5 -> Convert(text.toString())
            6 -> Finish(text.toString())
            else -> null
        }
    }
}
