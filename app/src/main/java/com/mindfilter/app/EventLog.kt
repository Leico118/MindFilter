package com.mindfilter.app

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Journal des événements du service (démarrage, arrêt, captures, retours…), 400 lignes max. */
object EventLog {
    private const val FILE = "evenements.txt"
    @Volatile private var dir: File? = null
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("dd.MM HH:mm:ss.SSS", Locale.FRANCE)

    fun init(ctx: Context) {
        if (dir != null) return
        dir = ctx.applicationContext.filesDir
        try {
            File(dir, FILE).takeIf { it.exists() }?.readLines()?.takeLast(400)?.let { synchronized(lines) { lines.addAll(it) } }
        } catch (_: Throwable) {
        }
    }

    fun log(msg: String) {
        val line = "${fmt.format(Date())}  $msg"
        android.util.Log.i("MindFilter", msg)
        val text = synchronized(lines) {
            lines.addLast(line)
            while (lines.size > 400) lines.removeFirst()
            lines.joinToString("\n")
        }
        try {
            dir?.let { File(it, FILE).writeText(text) }
        } catch (_: Throwable) {
        }
    }

    fun dump(): String = synchronized(lines) { lines.takeLast(200).joinToString("\n") }
}
