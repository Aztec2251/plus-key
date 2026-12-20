package com.pluskey.service

import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.content.Context
import android.graphics.Rect
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo

/** Writes every visible window's element tree to Downloads, so lock-screen layouts can be learned. */
object ScreenDump {
    fun capture(service: AccessibilityService): String {
        val sb = StringBuilder()
        sb.append("PlusKey screen capture  ${java.util.Date()}\n")
        service.windows.forEach { w ->
            sb.append("\n== window '${w.title}' type=${w.type} layer=${w.layer} active=${w.isActive}\n")
            w.root?.let { dump(it, 1, sb) }
        }
        return sb.toString()
    }

    private fun dump(n: AccessibilityNodeInfo, depth: Int, sb: StringBuilder) {
        if (depth > 40) return
        val r = Rect().also(n::getBoundsInScreen)
        sb.append("  ".repeat(depth))
            .append(n.className?.toString()?.substringAfterLast('.') ?: "?")
        n.viewIdResourceName?.let { sb.append(" id=").append(it) }
        n.text?.let { sb.append(" text=\"").append(it.toString().take(60)).append('"') }
        n.contentDescription?.let { sb.append(" desc=\"").append(it.toString().take(60)).append('"') }
        sb.append(" [${r.left},${r.top},${r.right},${r.bottom}]")
        if (n.isClickable) sb.append(" clickable")
        if (n.isScrollable) sb.append(" scrollable")
        if (!n.isVisibleToUser) sb.append(" hidden")
        sb.append('\n')
        for (i in 0 until n.childCount) n.getChild(i)?.let { dump(it, depth + 1, sb) }
    }

    /** Saves to Download/ via MediaStore (no storage permission needed). Returns the file name. */
    fun save(ctx: Context, text: String): String {
        val name = "pluskey_screen_${System.currentTimeMillis() / 1000}.txt"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Couldn't create file")
        ctx.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
        return name
    }
}
