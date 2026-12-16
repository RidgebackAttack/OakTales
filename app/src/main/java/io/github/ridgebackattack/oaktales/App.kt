package io.github.ridgebackattack.oaktales

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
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
        syncWhenOnline()
        UpdateInstaller.cleanup(this)
        scope.launch { UpdateChecker.check(this@App) }
    }

    /**
     * Sobald wieder Netz da ist (z. B. im Auto nach einem Funkloch oder ohne Hotspot gestartet),
     * den Hörstand abgleichen – so geht es auf dem nächsten Gerät an der richtigen Stelle weiter.
     */
    private fun syncWhenOnline() {
        var last = 0L
        runCatching {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val now = System.currentTimeMillis()
                    if (!Settings.ready || now - last < 30_000) return
                    last = now
                    scope.launch { Progress.sync(force = true) }
                }
            })
        }
    }

    companion object {
        /** Lebt so lange wie die App (für Abgleich und Schlaftimer). */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }
}
