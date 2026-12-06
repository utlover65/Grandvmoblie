package com.utlover65.grandvandroid

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object GrandVDiagnostics {
    private const val MAX_LOG = 4 * 1024 * 1024L
    @Volatile private var context: Context? = null
    fun initialize(ctx: Context) { context = ctx.applicationContext }
    @Synchronized fun record(tag: String, message: String) {
        val line = "${utc()} [$tag] ${message.replace('\u0000', ' ')}\n"
        val c = context ?: return
        runCatching {
            val file = File(c.filesDir, "server.log")
            if (file.exists() && file.length() > MAX_LOG) {
                val old = File(c.filesDir, "server.log.1")
                old.delete(); file.renameTo(old)
            }
            file.appendText(line, Charsets.UTF_8)
        }
    }
    fun read(context: Context): String = runCatching {
        val f = File(context.filesDir, "server.log")
        if (f.exists()) f.readText(Charsets.UTF_8).takeLast(256 * 1024) else "No log output yet."
    }.getOrDefault("Could not read diagnostics log.")
    @Synchronized fun clear(context: Context) {
        File(context.filesDir, "server.log").delete()
        File(context.filesDir, "server.log.1").delete()
    }
    private fun utc() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
}
