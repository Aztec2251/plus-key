package com.pluskey

import com.pluskey.flow.Alarms
import com.pluskey.model.Block
import com.pluskey.model.Config
import com.pluskey.model.Flow
import com.pluskey.model.Slot
import com.pluskey.model.Toggle
import com.pluskey.model.TileIcon
import com.pluskey.model.add
import com.pluskey.model.allBlocks
import com.pluskey.model.duplicate
import com.pluskey.model.edit
import com.pluskey.model.move
import com.pluskey.model.remove
import com.pluskey.model.replace
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class FlowModelTest {
    private val ifBlock = Block(id = "if", type = "f_if")
    private val base = Flow(id = "f", name = "Test", steps = listOf(Block(id = "a", type = "f_wait"), ifBlock, Block(id = "z", type = "f_stop")))

    @Test fun nestedAddEditMoveDelete() {
        var f = base.add("if", Slot.COND, Block(id = "c", type = "c_music"))
            .add("if", Slot.THEN, Block(id = "t1", type = "a_toast"))
            .add("if", Slot.THEN, Block(id = "t2", type = "a_toast"))
            .add("if", Slot.ELSE, Block(id = "e", type = "a_toast"))
        val iff = f.steps[1]
        assertEquals(listOf("c"), iff.cond.map { it.id })
        assertEquals(listOf("t1", "t2"), iff.then.map { it.id })
        assertEquals(listOf("e"), iff.otherwise.map { it.id })

        f = f.edit { it.move("t2", -1) }
        assertEquals(listOf("t2", "t1"), f.steps[1].then.map { it.id })
        f = f.edit { it.replace("t1") { b -> b.with("text", "hi") } }
        assertEquals("hi", f.steps[1].then[1].p["text"])
        f = f.edit { it.duplicate("if") }
        assertEquals(4, f.steps.size)
        assertNotEquals(f.steps[1].then[0].id, f.steps[2].then[0].id) // copies get fresh ids
        f = f.edit { it.remove("if") }
        assertEquals(listOf("a", f.steps[1].id, "z"), f.steps.map { it.id })
        assertEquals(3 + 4, f.steps.allBlocks().count())
        f = f.edit { it.move("a", -1) } // already first: unchanged
        assertEquals("a", f.steps[0].id)
    }

    @Test fun configRoundTrip() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val cfg = Config(
            toggles = listOf(Toggle(title = "Wi-Fi", onCmd = "x", offCmd = "y", icon = TileIcon.WIFI, offIcon = TileIcon.WIFI_OFF)),
            flows = listOf(base.add("if", Slot.THEN, Block(type = "a_toast", p = mapOf("text" to "{battery}")))),
        )
        val back = json.decodeFromString(Config.serializer(), json.encodeToString(Config.serializer(), cfg))
        assertEquals(cfg, back)
        // Old configs (no flows / haptics / offIcon) still load.
        val old = json.decodeFromString(Config.serializer(), """{"toggles":[{"title":"T","onCmd":"a","icon":"BOLT"}],"vibrate":false}""")
        assertNull(old.toggles[0].offIcon)
        assertEquals(false, old.vibrate)
        assertEquals(0, old.flows.size)
    }

    @Test fun timeOfDayNext() {
        val cal = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 7, 10, 0, 0); set(Calendar.MILLISECOND, 0) } // Monday 10:00
        val now = cal.timeInMillis
        fun at(time: String, days: String) = Calendar.getInstance().apply {
            timeInMillis = Alarms.next(Block(type = "t_time", p = mapOf("time" to time, "days" to days)), now)!!
        }
        at("11:30", "1234567").let { assertEquals(7, it.get(Calendar.DAY_OF_MONTH)); assertEquals(11, it.get(Calendar.HOUR_OF_DAY)); assertEquals(30, it.get(Calendar.MINUTE)) }
        assertEquals(8, at("09:00", "1234567").get(Calendar.DAY_OF_MONTH)) // passed today -> tomorrow
        assertEquals(12, at("09:00", "67").get(Calendar.DAY_OF_MONTH)) // next Saturday
        assertEquals(Calendar.SUNDAY, at("09:00", "7").get(Calendar.DAY_OF_WEEK))
        assertEquals(now + 15 * 60_000, Alarms.next(Block(type = "t_interval", p = mapOf("minutes" to "15")), now))
    }
}

class AlarmWindowTest {
    private fun at(h: Int, m: Int) = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 8, h, m, 0) }.timeInMillis

    @Test fun defaultWindowIsTwoToTen() {
        val q = com.pluskey.toggles.AlarmCharge::qualifies
        assertEquals(true, q(at(2, 0)))
        assertEquals(true, q(at(7, 30)))
        assertEquals(true, q(at(9, 59)))
        assertEquals(false, q(at(10, 0)))
        assertEquals(false, q(at(1, 59)))
        assertEquals(false, q(at(14, 0)))
    }
}
