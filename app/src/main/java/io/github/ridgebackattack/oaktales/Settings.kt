package io.github.ridgebackattack.oaktales

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Zugangsdaten zur eigenen Nextcloud (bzw. zu einem beliebigen WebDAV-Server). */
data class Account(
    val server: String,      // z. B. https://cloud.oaktrail.de
    val user: String,
    val password: String,    // App-Passwort
    val davRoot: String,     // WebDAV-Stamm der Dateien des Benutzers
)

object Settings {
    private lateinit var sp: SharedPreferences

    private val _account = MutableStateFlow<Account?>(null)
    val accountFlow: StateFlow<Account?> = _account
    val account: Account? get() = _account.value

    private val _folders = MutableStateFlow<List<String>>(emptyList())
    /** Hörbuch-Ordner relativ zum WebDAV-Stamm, ohne führenden Schrägstrich. Der erste hält den Hörstand. */
    val foldersFlow: StateFlow<List<String>> = _folders
    val folders: List<String> get() = _folders.value
    val folder: String get() = _folders.value.firstOrNull() ?: ""

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("oaktales", Context.MODE_PRIVATE)
        val server = sp.getString("server", "") ?: ""
        val user = sp.getString("user", "") ?: ""
        val pass = Secrets.open(sp.getString("password", "") ?: "")
        val dav = sp.getString("davRoot", "") ?: ""
        _account.value = if (server.isNotEmpty() && user.isNotEmpty() && dav.isNotEmpty()) Account(server, user, pass, dav) else null
        _theme.value = sp.getInt("theme", THEME_AUTO)
        _folders.value = sp.getString("folders", null)?.split('\n') ?: listOf(sp.getString("folder", "") ?: "")
    }

    fun setAccount(a: Account?) {
        sp.edit {
            putString("server", a?.server ?: "")
            putString("user", a?.user ?: "")
            putString("password", a?.password?.let { Secrets.seal(it) } ?: "")
            putString("davRoot", a?.davRoot ?: "")
        }
        _account.value = a
    }

    private fun saveFolders(list: List<String>) {
        sp.edit { putString("folders", list.joinToString("\n")) }
        _folders.value = list
    }

    fun setFolder(f: String) = saveFolders(listOf(f.trim('/')))

    fun addFolder(f: String) {
        val clean = f.trim('/')
        if (clean !in folders) saveFolders(folders + clean)
    }

    fun removeFolder(f: String) {
        if (folders.size > 1) saveFolders(folders - f)
    }

    /** Ist alles eingerichtet (Anmeldung und Hörbuch-Ordner)? */
    val ready: Boolean get() = account != null && sp.getBoolean("folderChosen", false)

    fun markFolderChosen() = sp.edit { putBoolean("folderChosen", true) }

    var skipBackSec: Int
        get() = sp.getInt("skipBack", 30)
        set(v) = sp.edit { putInt("skipBack", v) }

    var skipForwardSec: Int
        get() = sp.getInt("skipForward", 30)
        set(v) = sp.edit { putInt("skipForward", v) }

    var speed: Float
        get() = sp.getFloat("speed", 1.0f)
        set(v) = sp.edit { putFloat("speed", v) }

    /** Beim Fortsetzen zurückspringen: feste Sekunden oder -1 = automatisch nach Pausenlänge. */
    var rewindOnResumeSec: Int
        get() = sp.getInt("rewindOnResume2", AUTO_REWIND)
        set(v) = sp.edit { putInt("rewindOnResume2", v) }

    const val AUTO_REWIND = -1

    /**
     * Wie weit beim Fortsetzen zurückgesprungen wird (ms). Automatisch: je länger die Pause, desto weiter –
     * nach der Ampel kaum, nach einer Nacht eine halbe Minute.
     */
    fun rewindFor(pauseMs: Long): Long {
        val fixed = rewindOnResumeSec
        if (fixed != AUTO_REWIND) return fixed * 1000L
        return when {
            pauseMs < 20_000 -> 0
            pauseMs < 5 * 60_000 -> 2_000
            pauseMs < 60 * 60_000 -> 10_000
            pauseMs < 24 * 3600_000L -> 20_000
            else -> 30_000
        }
    }

    /** Fehlende Cover online suchen (Open Library). */
    var onlineCovers: Boolean
        get() = sp.getBoolean("onlineCovers", true)
        set(v) = sp.edit { putBoolean("onlineCovers", v) }

    /** Gefundene Cover neben das Hörbuch in die Nextcloud legen. */
    var saveCoversToCloud: Boolean
        get() = sp.getBoolean("saveCovers", true)
        set(v) = sp.edit { putBoolean("saveCovers", v) }

    const val THEME_AUTO = 0
    const val THEME_DAY = 1
    const val THEME_NIGHT = 2
    private val _theme = MutableStateFlow(THEME_AUTO)
    /** Darstellung: automatisch (wie das Gerät), Tag oder Nacht. */
    val themeFlow: StateFlow<Int> = _theme
    var theme: Int
        get() = _theme.value
        set(v) {
            sp.edit { putInt("theme", v) }
            _theme.value = v
        }

    /** Neu hinzugekommene Bücher als Benachrichtigung melden. */
    var notifyNew: Boolean
        get() = sp.getBoolean("notifyNew", true)
        set(v) = sp.edit { putBoolean("notifyNew", v) }

    /** Offline-Vorrat: das laufende Buch und/oder den nächsten Band selbst herunterladen. */
    var autoDownload: Boolean
        get() = sp.getBoolean("autoDownload", false)
        set(v) = sp.edit { putBoolean("autoDownload", v) }

    var downloadNext: Boolean
        get() = sp.getBoolean("downloadNext", false)
        set(v) = sp.edit { putBoolean("downloadNext", v) }

    var wifiOnly: Boolean
        get() = sp.getBoolean("wifiOnly", true)
        set(v) = sp.edit { putBoolean("wifiOnly", v) }

    /** Gehörte Bücher nach so vielen Tagen vom Gerät entfernen (0 = nie). */
    var removeFinishedDays: Int
        get() = sp.getInt("removeFinished", 0)
        set(v) = sp.edit { putInt("removeFinished", v) }

    /** Am Buchende den nächsten Band derselben Reihe starten. */
    var autoNext: Boolean
        get() = sp.getBoolean("autoNext", true)
        set(v) = sp.edit { putBoolean("autoNext", v) }

    fun logout() {
        setAccount(null)
        sp.edit { putBoolean("folderChosen", false); remove("folders"); putString("folder", "") }
        _folders.value = listOf("")
    }

    fun webDav(): WebDav? = account?.let { WebDav(it.davRoot) }
}
