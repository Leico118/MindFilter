package com.mindfilter.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Journal technique de MindFilter, gardé sur le téléphone (jamais envoyé) :
 *  - raison exacte des derniers arrêts (plantage, plantage natif, blocage, fermé par le système…),
 *    fournie par Android lui-même ;
 *  - dernières lignes du journal de l'appli avant l'arrêt.
 */
object Diagnostics {
    private const val LAST = "journal_actuel.txt"
    private const val PREV = "journal_avant_arret.txt"

    /** Au démarrage : le journal de la session précédente est mis de côté. */
    fun onProcessStart(ctx: Context) {
        try {
            val dir = ctx.applicationContext.filesDir
            val last = File(dir, LAST)
            if (last.exists()) last.renameTo(File(dir, PREV).also { it.delete() })
        } catch (_: Throwable) {
        }
    }

    /** Copie des dernières lignes du journal de l'appli (appelée régulièrement). */
    fun snapshot(ctx: Context) {
        try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "400", "-v", "time", "--pid=${Process.myPid()}"))
            val text = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor()
            File(ctx.applicationContext.filesDir, LAST).writeText(text.takeLast(60_000))
        } catch (_: Throwable) {
        }
    }

    private fun reasonName(r: Int): String = when (r) {
        ApplicationExitInfo.REASON_ANR -> "BLOCAGE (ANR)"
        ApplicationExitInfo.REASON_CRASH -> "PLANTAGE (Java/Kotlin)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "PLANTAGE NATIF"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dépendance arrêtée"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "TROP DE RESSOURCES (batterie/CPU)"
        ApplicationExitInfo.REASON_EXIT_SELF -> "arrêt par l'appli"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "échec au démarrage"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "MÉMOIRE PLEINE (tué par le système)"
        ApplicationExitInfo.REASON_OTHER -> "autre (souvent : tué par ColorOS)"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "autorisation modifiée"
        ApplicationExitInfo.REASON_SIGNALED -> "tué par un signal"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "ARRÊT FORCÉ (utilisateur ou système)"
        ApplicationExitInfo.REASON_USER_STOPPED -> "utilisateur arrêté"
        else -> "inconnu ($r)"
    }

    /** Raisons des derniers arrêts, données par Android (Android 11+). */
    private fun exitReasons(ctx: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "(Android trop ancien)\n"
        return try {
            val am = ctx.getSystemService(ActivityManager::class.java)
            val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 6)
            if (list.isEmpty()) return "(aucun arrêt enregistré)\n"
            val fmt = SimpleDateFormat("dd.MM HH:mm:ss", Locale.FRANCE)
            buildString {
                for ((i, e) in list.withIndex()) {
                    append("— ").append(fmt.format(Date(e.timestamp))).append(" · ").append(reasonName(e.reason))
                    append(" · statut ").append(e.status)
                    append(" · mémoire ").append(e.pss / 1024).append(" Mo")
                    e.description?.let { append(" · ").append(it) }
                    append('\n')
                    // Détail du plus récent plantage natif ou blocage.
                    if (i < 2 && (e.reason == ApplicationExitInfo.REASON_ANR || e.reason == ApplicationExitInfo.REASON_CRASH_NATIVE)) {
                        val raw = try { e.traceInputStream?.use { it.readBytes() } } catch (_: Throwable) { null }
                        if (raw != null) {
                            val txt = if (e.reason == ApplicationExitInfo.REASON_ANR) {
                                String(raw).lines().take(80).joinToString("\n")
                            } else {
                                // Rapport natif binaire : on garde les morceaux lisibles (noms de fonctions).
                                Regex("[\\x20-\\x7E]{6,}").findAll(String(raw, Charsets.ISO_8859_1))
                                    .map { it.value }.distinct().take(120).joinToString("\n")
                            }
                            append(txt.take(12_000)).append('\n')
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            "(lecture impossible : ${t.message})\n"
        }
    }

    /** Rapport complet, à copier. */
    fun report(ctx: Context): String {
        val app = ctx.applicationContext
        val version = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName } catch (_: Exception) { "?" }
        return buildString {
            append("MindFilter ").append(version).append(" · Android ").append(Build.VERSION.RELEASE)
            append(" · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("Service actif : ").append(com.mindfilter.app.service.ServiceKeeper.isEnabled(app))
            append(" · réactivation auto : ").append(com.mindfilter.app.service.ServiceKeeper.canRestore(app)).append("\n\n")
            append("== Derniers arrêts ==\n").append(exitReasons(app)).append('\n')
            CrashLog.read(app)?.let { append("== Dernière erreur ==\n").append(it).append("\n\n") }
            append("== Événements ==\n").append(EventLog.dump()).append("\n\n")
            val cur = File(app.filesDir, LAST)
            if (cur.exists()) {
                append("== Journal actuel ==\n")
                append(cur.readText().lines().takeLast(150).joinToString("\n")).append("\n\n")
            }
            val prev = File(app.filesDir, PREV)
            if (prev.exists()) {
                append("== Journal avant le dernier arrêt ==\n")
                append(prev.readText().lines().takeLast(250).joinToString("\n")).append('\n')
            }
        }.take(90_000)
    }
}
