package io.github.ridgebackattack.oaktales

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Settings.init(this)
        Library.init(this)
        Progress.init(this)
        Downloads.init(this)
        Sorting.init(this)
        if (Settings.ready) scope.launch {
            Progress.sync(force = true)
            Stock.cleanup()
        }
        ScanWorker.schedule(this)
        UpdateInstaller.cleanup(this)
        scope.launch { UpdateChecker.check(this@App) }
    }

    companion object {
        /** Lebt so lange wie die App (für Abgleich und Schlaftimer). */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }
}
