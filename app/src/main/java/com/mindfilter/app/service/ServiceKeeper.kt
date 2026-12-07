package com.mindfilter.app.service

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.mindfilter.app.data.AppSettings
import com.mindfilter.app.data.LockManager

/**
 * Garde le service d'accessibilité activé : certains téléphones (ColorOS, Samsung…) le coupent
 * tout seuls (économie d'énergie, appli fermée, plantage). Avec l'autorisation
 * WRITE_SECURE_SETTINGS (accordée une fois par ADB), MindFilter le réactive aussitôt.
 */
object ServiceKeeper {

    private const val JOB_ID = 4242
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var observing = false

    fun component(ctx: Context) = ComponentName(ctx, MindFilterAccessibilityService::class.java)

    /** Autorisation accordée par ADB ? */
    fun canRestore(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun isEnabled(ctx: Context): Boolean {
        val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = component(ctx)
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** La protection doit-elle tourner ? (activée dans l'appli, ou verrouillée par le code). */
    private fun wanted(ctx: Context): Boolean {
        AppSettings.init(ctx)
        return AppSettings.state.value.protectionEnabled || LockManager.state.value.enabled
    }

    /** Réactive le service s'il a été coupé. Renvoie true s'il est actif. */
    fun ensure(ctx: Context): Boolean {
        val app = ctx.applicationContext
        return try {
            if (isEnabled(app)) return true
            if (!wanted(app) || !canRestore(app)) return false
            val me = component(app).flattenToString()
            val cur = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val next = cur.split(':').filter { it.isNotBlank() && ComponentName.unflattenFromString(it) != component(app) } + me
            Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next.joinToString(":"))
            Settings.Secure.putInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            com.mindfilter.app.EventLog.log("service réactivé automatiquement")
            true
        } catch (_: Exception) {
            false
        }
    }

    /** À appeler au démarrage de l'appli : surveillance immédiate + vérification périodique. */
    fun start(ctx: Context) {
        val app = ctx.applicationContext
        ensure(app)
        if (!observing) {
            observing = true
            try {
                app.contentResolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                    false,
                    object : ContentObserver(main) {
                        override fun onChange(selfChange: Boolean) {
                            val list = try {
                                Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                                    .split(':').filter { it.isNotBlank() }.joinToString(", ") { it.substringBefore('/') }
                            } catch (_: Exception) { "?" }
                            com.mindfilter.app.EventLog.log("LISTE ACCESSIBILITÉ MODIFIÉE · MindFilter actif=${isEnabled(app)} · services : $list")
                            Thread { com.mindfilter.app.Diagnostics.snapshot(app) }.start()
                            main.removeCallbacksAndMessages(null)
                            main.postDelayed({ ensure(app) }, 800)
                        }
                    },
                )
            } catch (_: Exception) {
            }
        }
        try {
            val js = app.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(JOB_ID) == null) {
                js.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(app, KeeperJob::class.java))
                        .setPeriodic(15L * 60 * 1000)
                        .setPersisted(true)
                        .build(),
                )
            }
        } catch (_: Exception) {
        }
    }
}

/** Vérification toutes les 15 min (même si l'appli a été fermée). */
class KeeperJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        ServiceKeeper.ensure(this)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}

/** Redémarrage du téléphone ou mise à jour de l'appli. */
class KeeperReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ServiceKeeper.start(context)
    }
}
