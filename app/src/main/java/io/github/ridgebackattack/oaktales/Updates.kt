package io.github.ridgebackattack.oaktales

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.io.IOException

data class UpdateInfo(val version: String, val pageUrl: String, val apkUrl: String?, val size: Long)

/** Sucht auf GitHub nach einer neuen OakTales-Version (höchstens alle 12 Stunden). */
object UpdateChecker {
    private const val API = "https://api.github.com/repos/RidgebackAttack/OakTales/releases/latest"
    private const val CHANNEL = "updates"
    val available = MutableStateFlow<UpdateInfo?>(null)
    val checking = MutableStateFlow(false)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("oaktales", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = sp(ctx).getBoolean("updateCheck", true)
    fun setEnabled(ctx: Context, v: Boolean) {
        sp(ctx).edit { putBoolean("updateCheck", v) }
        if (!v) available.value = null
    }

    fun currentVersion(): String = BuildConfig.VERSION_NAME

    /** Vergleicht Versionen wie „0.10.2“ zahlenweise. */
    fun isNewer(remote: String, local: String): Boolean {
        val r = remote.removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        val l = local.removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    suspend fun check(ctx: Context, force: Boolean = false): UpdateInfo? = withContext(Dispatchers.IO) {
        if (!enabled(ctx) && !force) return@withContext null
        val prefs = sp(ctx)
        if (!force && System.currentTimeMillis() - prefs.getLong("lastUpdateCheck", 0) < 12 * 3_600_000L) {
            return@withContext available.value
        }
        checking.value = true
        val info = runCatching {
            val req = Request.Builder().url(API).header("Accept", "application/vnd.github+json").build()
            val body = Http.client.newCall(req).execute().use { if (it.isSuccessful) it.body.string() else null }
                ?: return@runCatching null
            val o = Json.parseToJsonElement(body).jsonObject
            val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
            val page = o["html_url"]?.jsonPrimitive?.contentOrNull ?: "https://github.com/RidgebackAttack/OakTales/releases"
            val assets = o["assets"]?.jsonArray?.mapNotNull { a ->
                val url = a.jsonObject["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                url to (a.jsonObject["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L)
            }?.filter { it.first.endsWith(".apk") }.orEmpty()
            val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: ""
            val apk = assets.firstOrNull { it.first.endsWith("-$abi.apk") }
                ?: assets.firstOrNull { !it.first.endsWith("-arm64-v8a.apk") }
                ?: assets.firstOrNull()
            UpdateInfo(tag.removePrefix("v"), page, apk?.first, apk?.second ?: 0L)
        }.getOrNull()
        checking.value = false
        prefs.edit { putLong("lastUpdateCheck", System.currentTimeMillis()) }
        val newer = info?.takeIf { isNewer(it.version, currentVersion()) }
        available.value = newer
        if (newer != null && prefs.getString("notifiedUpdate", "") != newer.version) {
            prefs.edit { putString("notifiedUpdate", newer.version) }
            notify(ctx, newer)
        }
        newer
    }

    private fun notify(ctx: Context, info: UpdateInfo) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.update_channel), NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.update_available, info.version))
            .setContentText(ctx.getString(R.string.update_tap))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(4711, n)
        } catch (_: SecurityException) {
        }
    }
}

/** Update in der App laden, prüfen (gleiche App, gleiche Signatur, neuere Version) und installieren. */
object UpdateInstaller {
    sealed interface State {
        data object Idle : State
        data class Loading(val info: UpdateInfo, val done: Long, val total: Long) : State
        data class Ready(val info: UpdateInfo) : State
        data class Failed(val info: UpdateInfo, val message: String) : State
    }

    val state = MutableStateFlow<State>(State.Idle)
    private var job: Job? = null

    private fun dir(ctx: Context) = File(ctx.cacheDir, "update").apply { mkdirs() }
    private fun file(ctx: Context) = File(dir(ctx), "update.apk")

    fun start(ctx: Context, info: UpdateInfo) {
        val app = ctx.applicationContext
        val url = info.apkUrl ?: run {
            runCatching { app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.pageUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        if (state.value is State.Loading) return
        job = App.scope.launch(Dispatchers.IO) {
            val part = File(dir(app), "update.apk.part")
            try {
                state.value = State.Loading(info, 0, info.size)
                Http.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException(httpMessage(r.code))
                    val total = r.body.contentLength().takeIf { it > 0 } ?: info.size
                    var done = 0L
                    var shown = 0L
                    r.body.byteStream().use { input ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (done - shown > 128 * 1024) { shown = done; state.value = State.Loading(info, done, total) }
                            }
                        }
                    }
                }
                if (!fits(app, part)) {
                    part.delete()
                    state.value = State.Failed(info, app.getString(R.string.update_bad_file))
                    return@launch
                }
                file(app).delete()
                part.renameTo(file(app))
                state.value = State.Ready(info)
                install(app)
            } catch (e: CancellationException) {
                part.delete()
                state.value = State.Idle
                throw e
            } catch (e: Exception) {
                Log.w("OakTales", "Update fehlgeschlagen", e)
                part.delete()
                state.value = State.Failed(info, app.getString(R.string.update_failed))
            }
        }
    }

    fun cancel() {
        job?.cancel()
        state.value = State.Idle
    }

    @Suppress("DEPRECATION")
    private fun fits(ctx: Context, apk: File): Boolean {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val new = pm.getPackageArchiveInfo(apk.path, flags) ?: return false
        val cur = runCatching { pm.getPackageInfo(ctx.packageName, flags) }.getOrNull() ?: return false
        if (new.packageName != ctx.packageName) return false
        if (PackageInfoCompat.getLongVersionCode(new) <= PackageInfoCompat.getLongVersionCode(cur)) return false
        fun sigs(p: PackageInfo): Set<String> =
            (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures)
                .orEmpty().map { it.toCharsString() }.toSet()
        val a = sigs(new)
        return a.isNotEmpty() && a == sigs(cur)
    }

    /** Installationsdialog öffnen; beim ersten Mal führt Android erst zur Freigabe „Apps installieren“. */
    fun install(ctx: Context) {
        val f = file(ctx)
        if (!f.isFile) { state.value = State.Idle; return }
        val intent = if (!ctx.packageManager.canRequestPackageInstalls()) {
            Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
        } else {
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun cleanup(ctx: Context) {
        if (state.value is State.Idle) runCatching { dir(ctx).listFiles()?.forEach { it.delete() } }
    }
}
