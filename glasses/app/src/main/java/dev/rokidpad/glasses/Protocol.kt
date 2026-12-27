package dev.rokidpad.glasses

import java.util.UUID
import kotlin.math.abs

/** What the glasses should do. */
sealed interface Command

enum class Action : Command {
    UP, DOWN, LEFT, RIGHT, OK, BACK, HOME, VOLUME_UP, VOLUME_DOWN, MUTE, PLAY_PAUSE, NEXT, PREVIOUS,

    /** Tap where the pointer is. */
    CLICK,

    /** The same, or OK while there is no pointer. */
    CLICK_OR_OK,
}

/** Move the pointer, in the units of the watch. (0, 0) only shows it. */
data class Move(val dx: Int, val dy: Int) : Command

/**
 * The packet format of Wrist Remote for Windows (MIT, SashaCX75), so that both the
 * RokidPad watch app and the original Wrist Remote watch app can be understood.
 *
 * Mouse:  [0x01][held buttons][1=move, 2=wheel][int16 LE][int16 LE]
 * Others: [type][command][value][flags]
 * Text:   see [TextPackets]
 */
class Protocol {
    private var buttons = 0
    private var x = 0 // movement since the left button went down
    private var y = 0
    private var dragged = false
    private val text = TextPackets()

    /** Forget held buttons and unfinished messages, for a new connection. */
    fun reset() {
        text.reset()
        buttons = 0
        x = 0
        y = 0
        dragged = false
    }

    fun parse(p: ByteArray): List<Command> {
        if (p.size < 2) return emptyList()
        val command = p[1].toInt() and 0xff
        return when (p[0].toInt()) {
            0x01 -> if (p.size >= 7) mouse(command, p[2].toInt(), int16(p, 3), int16(p, 5)) else emptyList()
            0x02 -> listOfNotNull(MEDIA[command])
            0x03 -> listOfNotNull(PRESENTATION[command])
            0x04 -> listOfNotNull(SYSTEM[command])
            0x05 -> listOfNotNull(SHORTCUT[command])
            0x10 -> listOfNotNull(text.parse(p))
            else -> emptyList()
        }
    }

    private fun mouse(held: Int, action: Int, dx: Int, dy: Int): List<Command> {
        val out = mutableListOf<Command>()
        val pressed = held and buttons.inv()
        val released = buttons and held.inv()
        buttons = held
        if (pressed and 1 != 0) {
            dragged = false
            x = 0
            y = 0
        }
        if (action == 1) move(dx, dy, held and 1 != 0)?.let { out += it }
        // Wrist Remote reports a swipe soon after another touch as a drag with the left button
        // held. So the click waits for the release, and is left out if the pointer went somewhere.
        if (released and 1 != 0 && !dragged) out += Action.CLICK
        if (pressed and 2 != 0) out += Action.BACK
        if (pressed and 4 != 0) out += Action.HOME
        if (action == 2 && dx != 0) out += if (dx > 0) Action.UP else Action.DOWN
        return out
    }

    /** While the button is held the pointer stays put for small movements, to not slip off the target. */
    private fun move(dx: Int, dy: Int, held: Boolean): Move? {
        if (!held || dragged) return Move(dx, dy)
        x += dx
        y += dy
        if (maxOf(abs(x), abs(y)) < DRAG_SLOP) return null
        dragged = true
        return Move(x, y)
    }

    private fun int16(p: ByteArray, i: Int) = ((p[i].toInt() and 0xff) or (p[i + 1].toInt() shl 8)).toShort().toInt()

    companion object {
        val SERVICE: UUID = UUID.fromString("3786dafe-0f28-4143-ad53-dd109f43f00c")
        val CHARACTERISTIC: UUID = UUID.fromString("f1c90f8a-af67-4a8e-b982-522b6a575722")

        const val DRAG_SLOP = 40

        private val MEDIA = mapOf(
            1 to Action.PLAY_PAUSE, 2 to Action.NEXT, 3 to Action.PREVIOUS,
            4 to Action.VOLUME_UP, 5 to Action.VOLUME_DOWN, 6 to Action.MUTE,
        )
        private val PRESENTATION = mapOf(1 to Action.RIGHT, 2 to Action.LEFT, 3 to Action.OK, 4 to Action.BACK)
        private val SYSTEM = mapOf(
            0x01 to Action.HOME, 0x05 to Action.LEFT, 0x06 to Action.RIGHT, 0x07 to Action.UP,
            0x08 to Action.DOWN, 0x09 to Action.CLICK_OR_OK, 0x0A to Action.BACK, 0x0B to Action.OK,
        )
        private val SHORTCUT = mapOf(1 to Action.HOME, 2 to Action.HOME, 3 to Action.BACK, 8 to Action.CLICK_OR_OK)
    }
}
