package com.pluskey.toggles

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Icon
import com.pluskey.model.Store
import com.pluskey.model.TileIcon
import com.pluskey.model.Toggle
import com.pluskey.ui.MainActivity
import kotlin.math.abs

/**
 * Drawn icons for cycle toggles:
 *  - status bar: a silent ongoing notification whose icon is a battery with the value inside
 *  - Quick Settings: a battery whose fill drops with the chosen option
 */
object StatusIcon {
    private const val CHANNEL = "status_values"

    private fun notifId(t: Toggle) = 1000 + abs(t.id.hashCode() % 100000)

    fun refreshAll(ctx: Context) = Store.current.toggles.forEach { update(ctx, it) }

    fun update(ctx: Context, t: Toggle) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val v = Toggles.valueOf(t)
        if (!t.isCycle || !t.statusBar || v == null) {
            nm.cancel(notifId(t))
            return
        }
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Status bar values", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                description = "Shows things like your charge limit in the status bar"
            },
        )
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(Icon.createWithBitmap(valueBadge(v)))
            .setContentTitle("${t.title}: $v${t.suffix}")
            .setContentText("Tap the Quick Settings tile to change it")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .build()
        runCatching { nm.notify(notifId(t), n) } // no-op if notifications aren't allowed
    }

    /** Tile icon: battery icons follow the value's fill level; anything else keeps its icon. */
    fun tileIcon(ctx: Context, t: Toggle): Icon {
        val v = Toggles.valueOf(t)
        if (!t.isCycle || t.icon != TileIcon.BATTERY || v == null) {
            return Icon.createWithResource(ctx, Toggles.iconRes(t.icon))
        }
        val idx = t.values.indexOf(v).coerceAtLeast(0)
        val frac = if (t.values.size <= 1) 1f else 0.3f + 0.7f * idx / (t.values.size - 1)
        return Icon.createWithBitmap(levelBattery(frac))
    }

    private fun paint() = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }

    /** Horizontal battery outline with the number inside: readable at status-bar size. */
    private fun valueBadge(value: String): Bitmap {
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val stroke = paint().apply { style = Paint.Style.STROKE; strokeWidth = 6f }
        c.drawRoundRect(RectF(3f, 22f, 85f, 74f), 10f, 10f, stroke)
        c.drawRoundRect(RectF(86f, 37f, 94f, 59f), 3f, 3f, paint())
        val text = paint().apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = if (value.length >= 3) 34f else 44f
        }
        val y = 48f - (text.descent() + text.ascent()) / 2
        c.drawText(value.take(3), 44f, y, text)
        return b
    }

    /** Vertical battery filled to [frac]. */
    private fun levelBattery(frac: Float): Bitmap {
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val stroke = paint().apply { style = Paint.Style.STROKE; strokeWidth = 7f }
        c.drawRoundRect(RectF(38f, 4f, 58f, 14f), 3f, 3f, paint())
        c.drawRoundRect(RectF(26f, 14f, 70f, 92f), 8f, 8f, stroke)
        val top = 20f; val bottom = 86f
        c.drawRoundRect(RectF(32f, bottom - (bottom - top) * frac, 64f, bottom), 4f, 4f, paint())
        return b
    }
}
