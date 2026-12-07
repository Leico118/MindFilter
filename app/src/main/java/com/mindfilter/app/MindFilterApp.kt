package com.mindfilter.app

import android.app.Application
import com.mindfilter.app.data.AppSettings

class MindFilterApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        EventLog.init(this)
        EventLog.log("processus démarré")
        Diagnostics.onProcessStart(this)
        AppSettings.init(this)
        try { com.mindfilter.app.service.ServiceKeeper.start(this) } catch (_: Throwable) { }
    }
}
