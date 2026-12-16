package io.github.ridgebackattack.oaktales

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch

data class PlayState(
    val bookId: String? = null,
    val track: Int = 0,
    val posMs: Long = 0,
    val durMs: Long = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val speed: Float = 1f,
    /** Schlaftimer: Ende (Uhrzeit in ms) oder 0 = aus. */
    val sleepAt: Long = 0,
)

/** Verbindung der Oberfläche zum Wiedergabedienst. */
object PlayerConn {
    private var controller: MediaController? = null
    private val _state = MutableStateFlow(PlayState())
    val state: StateFlow<PlayState> = _state
    private var sleepJob: Job? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    suspend fun connect(ctx: Context): MediaController {
        controller?.let { if (it.isConnected) return it }
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val c = MediaController.Builder(ctx.applicationContext, token).buildAsync().await()
        c.addListener(listener)
        controller = c
        refresh()
        return c
    }

    fun refresh() {
        val c = controller ?: return
        val id = parseMediaId(c.currentMediaItem?.mediaId)
        _state.value = _state.value.copy(
            bookId = id?.first,
            track = id?.second ?: 0,
            posMs = c.currentPosition.coerceAtLeast(0),
            durMs = c.duration.takeIf { it != C.TIME_UNSET } ?: 0,
            playing = c.isPlaying,
            buffering = c.playbackState == Player.STATE_BUFFERING,
            speed = c.playbackParameters.speed,
        )
    }

    /** Buch abspielen – an der gespeicherten Stelle oder an [track]/[posMs]. */
    /** Buch in den Player laden, ohne abzuspielen (z. B. beim Öffnen des Players aus der Bibliothek). */
    suspend fun load(ctx: Context, book: Book) {
        if (_state.value.bookId == book.id) return
        play(ctx, book, start = false)
    }

    suspend fun play(ctx: Context, book: Book, track: Int? = null, posMs: Long? = null, start: Boolean = true) {
        NextUp.dismiss()
        val c = connect(ctx)
        val saved = Progress.of(book.id)
        val (startTrack, startPos) = Progress.resumePoint(book, track, posMs)
        val sameBook = _state.value.bookId == book.id && c.mediaItemCount == book.tracks.size
        if (sameBook) {
            c.seekTo(startTrack, startPos)
        } else {
            val items = book.tracks.indices.map { MediaItem.Builder().setMediaId(mediaId(book.id, it)).build() }
            c.setMediaItems(items, startTrack.coerceIn(0, items.lastIndex), startPos)
            c.prepare()
        }
        if (!start) {
            refresh()
            return
        }
        if (saved?.finished == true && track == null) Progress.markFinished(book.id, false)
        c.play()
        refresh()
    }

    fun toggle() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun seekTo(track: Int, posMs: Long) {
        controller?.seekTo(track, posMs.coerceAtLeast(0))
        refresh()
    }

    fun back() { controller?.seekBack(); refresh() }
    fun forward() { controller?.seekForward(); refresh() }

    fun setSpeed(s: Float) {
        controller?.setPlaybackSpeed(s)
        Settings.speed = s
        refresh()
    }

    /** Schlaftimer in Minuten; 0 = aus. Am Ende wird leiser gemacht und angehalten. */
    fun sleep(minutes: Int) = sleepFor(minutes * 60_000L)

    fun sleepFor(ms: Long) {
        sleepJob?.cancel()
        if (ms <= 0) {
            _state.value = _state.value.copy(sleepAt = 0)
            return
        }
        val end = System.currentTimeMillis() + ms
        _state.value = _state.value.copy(sleepAt = end)
        sleepJob = App.scope.launch {
            delay((ms - 10_000).coerceAtLeast(0))
            // Die letzten 10 Sekunden ausblenden
            val c = controller
            for (i in 10 downTo 1) {
                c?.volume = i / 10f
                delay(1000)
            }
            c?.pause()
            c?.volume = 1f
            _state.value = _state.value.copy(sleepAt = 0)
        }
    }
}
