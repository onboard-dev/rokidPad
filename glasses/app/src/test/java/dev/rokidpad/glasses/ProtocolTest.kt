package dev.rokidpad.glasses

import dev.rokidpad.mozc.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class ProtocolTest {
    private val p = Protocol()
    private fun parse(vararg b: Int) = p.parse(ByteArray(b.size) { b[it].toByte() })
    private fun move(dx: Int, dy: Int, held: Int = 0) = parse(1, held, 1, dx, dx shr 8, dy, dy shr 8)

    @Test fun watchButtons() {
        val expected = mapOf(
            0x05 to Action.LEFT, 0x06 to Action.RIGHT, 0x07 to Action.UP, 0x08 to Action.DOWN,
            0x0B to Action.OK, 0x01 to Action.HOME,
        )
        expected.forEach { (code, action) -> assertEquals(listOf(action), parse(4, code, 0, 0)) }
        assertEquals(listOf(Action.BACK), parse(5, 3, 0, 0))
        assertEquals(listOf(Action.MUTE), parse(2, 6, 0, 0))
    }

    @Test fun helloAndBadPacketsDoNothing() {
        assertEquals(emptyList<Command>(), parse(4, 0, 0, 0))
        assertEquals(emptyList<Command>(), parse())
        assertEquals(emptyList<Command>(), parse(4))
        assertEquals(emptyList<Command>(), parse(1, 0, 1))
        assertEquals(emptyList<Command>(), parse(0x7f, 1, 1, 1))
        assertEquals(emptyList<Command>(), parse(4, 0xff, 0, 0))
    }

    @Test fun movement() {
        assertEquals(listOf(Move(300, -2)), move(300, -2))
        assertEquals(listOf(Move(0, 0)), move(0, 0))
    }

    @Test fun clickOnceOnRelease() {
        assertEquals(emptyList<Command>(), move(0, 0, held = 1))
        assertEquals(emptyList<Command>(), move(15, 10, held = 1)) // a shaky finger
        assertEquals(listOf(Move(0, 0), Action.CLICK), move(0, 0))
        assertEquals(listOf(Move(0, 0)), move(0, 0))
    }

    @Test fun aSwipeWithTheButtonHeldOnlyMoves() {
        move(0, 0, held = 1)
        assertEquals(emptyList<Command>(), move(30, 0, held = 1))
        assertEquals(listOf(Move(60, 0)), move(30, 0, held = 1)) // nothing is lost
        assertEquals(listOf(Move(5, 0)), move(5, 0, held = 1))
        assertEquals(listOf(Move(0, 0)), move(0, 0))
        // and the next click works again
        move(0, 0, held = 1)
        assertEquals(listOf(Move(0, 0), Action.CLICK), move(0, 0))
    }

    @Test fun rightButtonIsBack() {
        assertEquals(listOf(Move(0, 0), Action.BACK), move(0, 0, held = 2))
        assertEquals(listOf(Move(0, 0)), move(0, 0))
    }

    private fun text(op: Int, id: Int, part: Int, parts: Int, s: String) = parse(
        0x10, op, id, (part shl 4) or parts, *s.flatMap { listOf(it.code and 0xff, it.code shr 8) }.toIntArray(),
    )

    @Test fun textInParts() {
        assertEquals(listOf(Compose("か")), text(1, 1, 0, 1, "か"))
        assertEquals(emptyList<Command>(), text(1, 2, 0, 2, "あいうえおかきく"))
        assertEquals(listOf(Compose("あいうえおかきくAz")), text(1, 2, 1, 2, "Az"))
        assertEquals(listOf(Compose("")), text(1, 3, 0, 1, ""))
        assertEquals(listOf(Commit("が")), text(2, 4, 0, 1, "が"))
        assertEquals(listOf(DeleteBack), parse(0x10, 3, 5, 1))
        assertEquals(listOf(EnterKey), parse(0x10, 4, 6, 1))
    }

    @Test fun conversion() {
        assertEquals(listOf(Convert("かんじ")), text(5, 1, 0, 1, "かんじ"))
        assertEquals(listOf(Finish("かんじ")), text(6, 2, 0, 1, "かんじ"))
        assertEquals(Step.entries.map(::Adjust), (1..6).flatMap { parse(0x10, 7, 3, it) })
        assertEquals(emptyList<Command>(), parse(0x10, 7, 3, 0) + parse(0x10, 7, 3, 7) + parse(0x10, 7, 3, 0xff))
    }

    @Test fun pages() {
        assertEquals(0..4, page(12, 4, 5))
        assertEquals(5..9, page(12, 5, 5))
        assertEquals(10..11, page(12, 11, 5))
    }

    @Test fun textWithALostPartIsLeftOut() {
        assertEquals(emptyList<Command>(), text(1, 1, 0, 3, "あいうえおかきく"))
        assertEquals(emptyList<Command>(), text(1, 1, 2, 3, "け"))
        assertEquals(emptyList<Command>(), text(1, 2, 1, 2, "い"))
        assertEquals(emptyList<Command>(), text(1, 3, 0, 2, "あ"))
        assertEquals(emptyList<Command>(), text(2, 3, 1, 2, "い")) // another message
        assertEquals(listOf(Compose("う")), text(1, 4, 0, 1, "う"))
    }

    @Test fun wheel() {
        assertEquals(listOf(Action.UP), parse(1, 0, 2, 1, 0, 0, 0))
        assertEquals(listOf(Action.DOWN), parse(1, 0, 2, -1, -1, 0, 0))
    }
}
