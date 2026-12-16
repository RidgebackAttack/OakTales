package io.github.ridgebackattack.oaktales

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import java.util.Locale

/** „1:02:33“ bzw. „12:47“ */
fun clock(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) else String.format(Locale.ROOT, "%d:%02d", m, sec)
}

/** „2 Std. 10 Min.“ / „45 Min.“ */
@Composable
fun duration(ms: Long): String {
    val min = (ms.coerceAtLeast(0) + 30_000) / 60_000
    val h = (min / 60).toInt()
    val m = (min % 60).toInt()
    return if (h > 0) stringResource(R.string.dur_h_m, h, m) else stringResource(R.string.dur_m, m)
}

/** Dauer ohne Compose (für den Wiedergabedienst). */
fun durationText(ctx: android.content.Context, ms: Long): String {
    val min = (ms.coerceAtLeast(0) + 30_000) / 60_000
    val h = (min / 60).toInt()
    val m = (min % 60).toInt()
    return if (h > 0) ctx.getString(R.string.dur_h_m, h, m) else ctx.getString(R.string.dur_m, m)
}

fun bytes(b: Long): String = when {
    b >= 1L shl 30 -> String.format(Locale.getDefault(), "%.1f GB", b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> String.format(Locale.getDefault(), "%.0f MB", b / (1L shl 20).toDouble())
    else -> String.format(Locale.getDefault(), "%.0f KB", b / 1024.0)
}

fun speedLabel(s: Float): String = String.format(Locale.getDefault(), "%.2f", s).trimEnd('0').trimEnd(',', '.') + "×"

/** Fortschritt eines Buchs (0..1) und verbleibende Zeit. */
data class BookStatus(val fraction: Float, val remainingMs: Long, val started: Boolean, val finished: Boolean)

fun statusOf(b: Book, p: BookProgress?): BookStatus {
    if (p == null) return BookStatus(0f, b.durationMs, false, false)
    if (p.finished) return BookStatus(1f, 0, true, true)
    val total = b.durationMs
    val pos = b.absolute(p.track, p.posMs)
    val f = if (total > 0) (pos.toFloat() / total).coerceIn(0f, 1f) else 0f
    return BookStatus(f, (total - pos).coerceAtLeast(0), pos > 0, false)
}
