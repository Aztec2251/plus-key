package com.pluskey

import android.content.Context
import java.io.File

/** Keeps the last crash's details so they can be copied from Tools and sent for fixing. */
object CrashLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "last_crash.txt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                file(app).writeText(
                    "PlusKey ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · " +
                        "${android.os.Build.MODEL}\n${java.util.Date()}\nThread: ${t.name}\n\n${e.stackTraceToString()}"
                )
            }
            previous?.uncaughtException(t, e)
        }
    }

    private fun errorFile(ctx: Context) = File(ctx.filesDir, "last_error.txt")

    /** An error that was caught (nothing crashed), kept so a bug report can include it. */
    fun caught(ctx: Context, where: String, e: Throwable) {
        android.util.Log.w("PlusKey", "$where failed", e)
        runCatching {
            errorFile(ctx.applicationContext).writeText("${java.util.Date()} · $where\n${e.stackTraceToString().lines().take(14).joinToString("\n")}")
        }
    }

    fun lastError(ctx: Context): String? = errorFile(ctx).takeIf { it.exists() }?.readText()

    fun read(ctx: Context): String? = file(ctx).takeIf { it.exists() }?.readText()
    fun clear(ctx: Context) { file(ctx).delete() }
}
