package io.github.ridgebackattack.oaktales

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Stand eines Downloads für die Oberfläche. */
data class DlState(val running: Boolean, val progress: Float, val error: String? = null)

/**
 * Bücher zum Offline-Hören aufs Gerät laden. Große Dateien (mehrere GB) werden in Blöcken geschrieben;
 * bricht die Verbindung ab, geht es beim nächsten Versuch an derselben Stelle weiter (HTTP-Range).
 */
object Downloads {
    const val CHANNEL = "downloads"
    private lateinit var root: File
    private lateinit var wm: WorkManager

    /** Ändert sich, wenn ein Download fertig oder gelöscht wurde (Oberfläche neu prüfen). */
    val changed = MutableStateFlow(0)

    fun init(ctx: Context) {
        root = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "books").apply { mkdirs() }
        wm = WorkManager.getInstance(ctx)
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.channel_downloads), NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun dir(bookId: String) = File(root, sha1(bookId))

    fun file(bookId: String, index: Int, t: Track): File =
        File(dir(bookId), "%03d.%s".format(index, t.path.ext().ifEmpty { "bin" }))

    /** Datei vollständig vorhanden? */
    fun has(bookId: String, index: Int, t: Track): Boolean = file(bookId, index, t).let { it.exists() && it.length() == t.size }

    fun isOffline(b: Book): Boolean = b.tracks.isNotEmpty() && b.tracks.withIndex().all { (i, t) -> has(b.id, i, t) }

    fun usedBytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun freeBytes(): Long = runCatching { StatFs(root.path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    private fun workName(bookId: String) = "dl-" + sha1(bookId)

    /** Herunterladen; [unmetered]: nur im WLAN (bzw. ohne Volumentarif). */
    fun start(bookId: String, unmetered: Boolean = false) {
        val net = if (unmetered) NetworkType.UNMETERED else NetworkType.CONNECTED
        val req = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf("book" to bookId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(net).build())
            .addTag("download")
            .build()
        wm.enqueueUniqueWork(workName(bookId), ExistingWorkPolicy.KEEP, req)
    }

    /** Liegt von diesem Buch irgendetwas auf dem Gerät (auch halb geladen)? */
    fun hasAny(bookId: String): Boolean = dir(bookId).exists()

    fun cancel(bookId: String) {
        wm.cancelUniqueWork(workName(bookId))
    }

    fun delete(bookId: String) {
        cancel(bookId)
        dir(bookId).deleteRecursively()
        changed.value++
    }

    fun deleteAll() {
        wm.cancelAllWorkByTag("download")
        root.listFiles()?.forEach { it.deleteRecursively() }
        changed.value++
    }

    fun state(bookId: String): Flow<DlState?> = wm.getWorkInfosForUniqueWorkFlow(workName(bookId)).map { list ->
        val w = list.lastOrNull() ?: return@map null
        when (w.state) {
            WorkInfo.State.RUNNING, WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED ->
                DlState(true, w.progress.getFloat("p", 0f))
            WorkInfo.State.FAILED -> DlState(false, 0f, w.outputData.getString("error"))
            else -> null
        }
    }

    internal suspend fun run(ctx: Context, bookId: String, onProgress: suspend (Float) -> Unit, active: () -> Boolean) {
        val dav = Settings.webDav() ?: throw IOException(ctx.getString(R.string.not_logged_in))
        val book = Library.book(bookId) ?: throw IOException(ctx.getString(R.string.book_missing))
        val d = dir(bookId).apply { mkdirs() }
        val total = book.sizeBytes.coerceAtLeast(1)
        var done = book.tracks.withIndex().sumOf { (i, t) ->
            val f = file(bookId, i, t)
            val part = File(f.path + ".part")
            if (f.exists()) f.length() else if (part.exists()) part.length() else 0L
        }
        val missing = total - done
        if (missing + 200L * 1024 * 1024 > freeBytes()) throw IOException(ctx.getString(R.string.no_space))
        onProgress(done.toFloat() / total)
        for ((i, t) in book.tracks.withIndex()) {
            val target = file(bookId, i, t)
            if (target.exists() && target.length() == t.size) continue
            val part = File(target.path + ".part")
            var have = if (part.exists()) part.length() else 0L
            if (have > t.size) { part.delete(); done -= have; have = 0 }
            dav.open(t.path, have).use { r ->
                if (!r.isSuccessful) throw IOException(httpMessage(r.code))
                // Server ohne Range-Unterstützung: von vorn
                val append = r.code == 206 && have > 0
                if (!append && have > 0) { done -= have; have = 0 }
                FileOutputStream(part, append).use { out ->
                    val src = r.body.byteStream()
                    val buf = ByteArray(256 * 1024)
                    var lastReport = 0L
                    while (true) {
                        if (!active()) throw IOException("abgebrochen")
                        val n = src.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport > 700) { lastReport = now; onProgress(done.toFloat() / total) }
                    }
                }
            }
            if (part.length() != t.size && t.size > 0) throw IOException(ctx.getString(R.string.download_incomplete))
            part.renameTo(target)
        }
        // Liste der Dateien neben die Audiodaten legen (hilft bei der Fehlersuche)
        File(d, "book.txt").writeText(book.title + "\n" + book.id + "\n")
        onProgress(1f)
        changed.value++
    }
}

class DownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val bookId = inputData.getString("book") ?: ""

    private fun info(p: Float): ForegroundInfo {
        val title = Library.book(bookId)?.title ?: applicationContext.getString(R.string.app_name)
        val n = NotificationCompat.Builder(applicationContext, Downloads.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(applicationContext.getString(R.string.downloading))
            .setContentText(title)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(1000, (p * 1000).toInt(), false)
            .build()
        val id = 2000 + (bookId.hashCode() and 0xfff)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(id, n)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(0f)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching { setForeground(info(0f)) }
        try {
            var last = -1
            Downloads.run(applicationContext, bookId, { p ->
                setProgress(workDataOf("p" to p))
                val step = (p * 100).toInt()
                if (step != last) { last = step; runCatching { setForeground(info(p)) } }
            }, { isActive && !isStopped })
            Result.success()
        } catch (e: Exception) {
            if (isStopped) Result.failure()
            else if (runAttemptCount < 5 && e !is SecurityException && e.message != applicationContext.getString(R.string.no_space)) Result.retry()
            else Result.failure(workDataOf("error" to (e.message ?: e.javaClass.simpleName)))
        }
    }
}
