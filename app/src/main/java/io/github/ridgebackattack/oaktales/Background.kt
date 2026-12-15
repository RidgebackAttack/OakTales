package io.github.ridgebackattack.oaktales

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Am Buchende den nächsten Band anbieten und – wenn gewünscht – nach kurzer Zeit selbst starten. */
object NextUp {
    const val DELAY_MS = 10_000L

    /** [startAt]: wann der nächste Band von selbst startet (0 = nur anbieten). */
    data class Offer(val done: Book, val next: Book, val startAt: Long)

    private val _offer = MutableStateFlow<Offer?>(null)
    val offer: StateFlow<Offer?> = _offer
    private var job: Job? = null

    fun ended(ctx: Context, bookId: String) {
        val done = Library.book(bookId) ?: return
        val next = Library.nextVolume(done) ?: return
        val auto = Settings.autoNext
        _offer.value = Offer(done, next, if (auto) System.currentTimeMillis() + DELAY_MS else 0)
        job?.cancel()
        if (auto) job = App.scope.launch {
            delay(DELAY_MS)
            if (_offer.value?.next?.id == next.id) start(ctx)
        }
    }

    fun start(ctx: Context) {
        val o = _offer.value ?: return
        dismiss()
        App.scope.launch { runCatching { PlayerConn.play(ctx.applicationContext, o.next) } }
    }

    fun dismiss() {
        job?.cancel()
        _offer.value = null
    }
}

/** Offline-Vorrat: laufendes Buch und nächsten Band laden, Gehörtes nach einer Weile wieder entfernen. */
object Stock {
    fun onPlaying(bookId: String) {
        val b = Library.book(bookId) ?: return
        if (Settings.autoDownload && !Downloads.isOffline(b)) Downloads.start(b.id, Settings.wifiOnly)
        if (Settings.downloadNext) Library.nextVolume(b)?.let {
            if (!Downloads.isOffline(it)) Downloads.start(it.id, Settings.wifiOnly)
        }
    }

    fun cleanup() {
        val days = Settings.removeFinishedDays
        if (days <= 0) return
        val limit = System.currentTimeMillis() - days * 24L * 3600_000
        for (b in Library.books.value) {
            val p = Progress.of(b.id) ?: continue
            if (p.finished && p.updatedAt < limit && Downloads.hasAny(b.id)) Downloads.delete(b.id)
        }
    }
}

/** Sieht alle paar Stunden im Hintergrund nach neuen Hörbüchern und meldet sie. */
class ScanWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (!Settings.ready) return Result.success()
        val added = Library.scan()
        if (added.isNotEmpty() && Settings.notifyNew) NewBooks.notify(applicationContext, added)
        Stock.cleanup()
        return Result.success()
    }

    companion object {
        private const val NAME = "scan"

        fun schedule(ctx: Context) {
            val wm = WorkManager.getInstance(ctx)
            if (!Settings.ready || !Settings.notifyNew) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val req = PeriodicWorkRequestBuilder<ScanWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

object NewBooks {
    private const val CHANNEL = "new_books"

    fun notify(ctx: Context, books: List<Book>) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.channel_new_books), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val lines = books.take(6).map { if (it.author.isNotEmpty()) "${it.title} – ${it.author}" else it.title }
        val style = NotificationCompat.InboxStyle().also { s -> lines.forEach { s.addLine(it) } }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.resources.getQuantityString(R.plurals.new_books, books.size, books.size))
            .setContentText(lines.joinToString(", "))
            .setStyle(style)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(3000, n) }
    }
}
