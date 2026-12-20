package com.pluskey.toggles

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.pluskey.model.Store
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** One Quick Settings tile slot; it shows whichever toggle is assigned to it. */
abstract class ToggleTile(private val slot: Int) : TileService() {
    private val scope = MainScope()
    private var busy = false

    private fun toggle() = Store.current.toggles.firstOrNull { it.tileSlot == slot }
    private fun flow() = Store.current.flows.firstOrNull { it.tileSlot == slot }
    private var watching: kotlinx.coroutines.Job? = null

    override fun onStartListening() {
        render()
        // Flow tiles light up while the flow runs.
        if (flow() != null) watching = scope.launch { com.pluskey.flow.FlowEngine.running.collect { render() } }
        val t = toggle() ?: return
        if (t.checkable || (t.isCycle && t.statusCmd.isNotBlank())) scope.launch { Toggles.refresh(t); render() }
    }

    override fun onTileAdded() { Toggles.markAdded(this, slot, true) }
    override fun onTileRemoved() { Toggles.markAdded(this, slot, false) }

    override fun onStopListening() {
        watching?.cancel()
        watching = null
    }

    override fun onClick() {
        flow()?.let { f ->
            com.pluskey.service.Haptics.event(this, com.pluskey.service.Haptics.Event.TILE, f.haptic)
            val fe = com.pluskey.flow.FlowEngine
            if (f.id in fe.running.value) fe.stop(f.id) else fe.start(f, mapOf("trigger" to "Tile"), manual = true)
            render()
            return
        }
        val t = toggle() ?: return
        if (busy) return
        busy = true
        com.pluskey.service.Haptics.event(this, com.pluskey.service.Haptics.Event.TILE, t.haptic)
        // Show the new state right away; the real result corrects it if the command fails.
        if (t.isCycle) qsTile?.apply { subtitle = t.labelFor(Toggles.nextValue(t)); updateTile() }
        else if (!t.oneShot) qsTile?.apply { state = if (Toggles.isOn(t)) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE; updateTile() }
        scope.launch {
            Toggles.flip(this@ToggleTile, t)
            busy = false
            render()
        }
    }

    private fun render() {
        val tile = qsTile ?: return
        val t = toggle()
        val f = flow()
        if (t == null && f != null) {
            tile.label = f.name
            tile.icon = Icon.createWithResource(this, com.pluskey.R.drawable.ic_t_flow)
            val run = f.id in com.pluskey.flow.FlowEngine.running.value
            tile.state = if (run) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.subtitle = if (run) "Running" else "Flow"
        } else if (t == null) {
            tile.label = "PlusKey"
            tile.state = Tile.STATE_UNAVAILABLE
        } else {
            tile.label = t.title
            tile.icon = StatusIcon.tileIcon(this, t)
            tile.state = when {
                t.isCycle -> Tile.STATE_ACTIVE
                t.oneShot -> Tile.STATE_INACTIVE
                Toggles.isOn(t) -> Tile.STATE_ACTIVE
                else -> Tile.STATE_INACTIVE
            }
            tile.subtitle = when {
                Toggles.output.value[t.id]?.ok == false -> "Failed"
                t.isCycle -> Toggles.valueLabel(t)
                else -> null
            }
        }
        tile.updateTile()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

class Tile0 : ToggleTile(0)
class Tile1 : ToggleTile(1)
class Tile2 : ToggleTile(2)
class Tile3 : ToggleTile(3)
class Tile4 : ToggleTile(4)
class Tile5 : ToggleTile(5)
class Tile6 : ToggleTile(6)
class Tile7 : ToggleTile(7)
