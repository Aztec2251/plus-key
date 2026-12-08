package com.pluskey.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import com.pluskey.R
import com.pluskey.model.Action
import com.pluskey.model.ActionType
import com.pluskey.model.Store
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.launch

/**
 * Home screen widget: up to 8 one-tap buttons (toggles, flows, apps, scripts, any action) on dark
 * glass. Toggles light up in the accent color while on. Chosen on the Settings page.
 */
class PlusWidget : AppWidgetProvider() {
    companion object {
        private const val RUN = "com.pluskey.widget.RUN"
        private val cells = listOf(R.id.cell0, R.id.cell1, R.id.cell2, R.id.cell3, R.id.cell4, R.id.cell5, R.id.cell6, R.id.cell7)
        private val icons = listOf(R.id.icon0, R.id.icon1, R.id.icon2, R.id.icon3, R.id.icon4, R.id.icon5, R.id.icon6, R.id.icon7)
        private val labels = listOf(R.id.label0, R.id.label1, R.id.label2, R.id.label3, R.id.label4, R.id.label5, R.id.label6, R.id.label7)

        /** The widget's buttons: your choice, or your first four toggles. */
        fun items(): List<Action> = Store.current.widgetItems.ifEmpty {
            Store.current.toggles.take(4).map { Action(ActionType.TOGGLE, pkg = it.id) }
        }.take(8)

        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, PlusWidget::class.java))
            if (ids.isEmpty()) return
            val views = build(ctx)
            ids.forEach { runCatching { mgr.updateAppWidget(it, views) } }
        }

        private fun build(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            val list = items()
            val accent = Store.current.look.accent.toInt()
            v.setViewVisibility(R.id.row1, if (list.size > 4) View.VISIBLE else View.GONE)
            cells.indices.forEach { i ->
                val a = list.getOrNull(i)
                if (a == null) { v.setViewVisibility(cells[i], if (i < 4 && list.size <= 4) View.INVISIBLE else View.GONE); return@forEach }
                v.setViewVisibility(cells[i], View.VISIBLE)
                val (label, _) = quickLabel(ctx, a)
                v.setTextViewText(labels[i], label)
                val spec = actionIcon(a)
                if (spec.startsWith("app:")) {
                    runCatching { ctx.packageManager.getApplicationIcon(spec.removePrefix("app:")).toBitmap(96, 96) }
                        .getOrNull()?.let { v.setImageViewBitmap(icons[i], it) }
                    v.setInt(icons[i], "setColorFilter", 0)
                } else {
                    spec.removePrefix("res:").toIntOrNull()?.let { v.setImageViewResource(icons[i], it) }
                    val toggle = if (a.type == ActionType.TOGGLE) Store.current.toggles.firstOrNull { it.id == a.pkg } else null
                    val lit = toggle == null || toggle.isCycle || toggle.oneShot || Toggles.isOn(toggle)
                    v.setInt(icons[i], "setColorFilter", if (lit) accent else 0x99FFFFFF.toInt())
                }
                v.setOnClickPendingIntent(cells[i], click(ctx, a, i))
            }
            return v
        }

        private fun click(ctx: Context, a: Action, i: Int): PendingIntent {
            if (a.type == ActionType.OPEN_APP && a.pkg.isNotEmpty()) {
                ctx.packageManager.getLaunchIntentForPackage(a.pkg)?.let {
                    return PendingIntent.getActivity(ctx, 100 + i, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                }
            }
            val intent = Intent(ctx, PlusWidget::class.java).setAction(RUN).putExtra("i", i)
            return PendingIntent.getBroadcast(ctx, i, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val views = build(ctx)
        ids.forEach { mgr.updateAppWidget(it, views) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action != RUN) return
        val a = items().getOrNull(intent.getIntExtra("i", -1)) ?: return
        val done = goAsync()
        com.pluskey.flow.FlowEngine.scope.launch {
            try {
                com.pluskey.service.Haptics.event(ctx, com.pluskey.service.Haptics.Event.TILE)
                when (a.type) {
                    ActionType.TOGGLE -> Store.current.toggles.firstOrNull { it.id == a.pkg }?.let { Toggles.flip(ctx, it) }
                    ActionType.RUN_FLOW -> com.pluskey.flow.FlowEngine.startById(a.pkg, manual = true)
                    ActionType.SCRIPT -> Store.current.scripts.firstOrNull { it.id == a.pkg }?.let { Toggles.exec(it.cmd) }
                    else -> com.pluskey.service.KeyService.instance?.run(a)
                        ?: android.widget.Toast.makeText(ctx, "Turn on PlusKey's button access for this one", android.widget.Toast.LENGTH_SHORT).show()
                }
                updateAll(ctx)
            } finally { done.finish() }
        }
    }
}
