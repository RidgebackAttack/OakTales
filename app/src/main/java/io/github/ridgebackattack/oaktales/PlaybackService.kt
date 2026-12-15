package io.github.ridgebackattack.oaktales

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.launch

/** mediaId eines Teils: Buch-ID und Index der Datei. */
fun mediaId(bookId: String, index: Int) = "$index|$bookId"
fun parseMediaId(id: String?): Pair<String, Int>? {
    if (id == null) return null
    val i = id.indexOf('|')
    if (i < 0) return null
    return id.substring(i + 1) to (id.substring(0, i).toIntOrNull() ?: return null)
}

/**
 * Hintergrund-Wiedergabe. Gestreamt wird direkt aus der Nextcloud (HTTP-Range), heruntergeladene
 * Bücher kommen von der Speicherkarte. Große MP3s ohne Inhaltsverzeichnis werden über die Bitrate
 * angesprungen – so geht auch ein Sprung mitten in eine 2-GB-Datei sofort, ohne sie ganz zu laden.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var exo: ExoPlayer
    private val handler = Handler(Looper.getMainLooper())

    private val saver = object : Runnable {
        override fun run() {
            savePosition()
            handler.postDelayed(this, 10_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val http = OkHttpDataSource.Factory(Http.client)
        val data = DefaultDataSource.Factory(this, http)
        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        val load = DefaultLoadControl.Builder()
            // Bis zu 5 Minuten vorpuffern (Funklöcher unterwegs), 2 Minuten zurück behalten
            .setBufferDurationsMs(30_000, 300_000, 2_500, 5_000)
            .setBackBuffer(120_000, true)
            .build()
        exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(data, extractors))
            .setLoadControl(load)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exo.setPlaybackSpeed(Settings.speed)
        exo.addListener(listener)

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, AudiobookPlayer(exo))
            .setSessionActivity(open)
            .setCallback(callback)
            .setMediaButtonPreferences(skipButtons())
            .build()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) }
        )
    }

    /** Knöpfe in Benachrichtigung und Sperrbildschirm: zurück/vor um die eingestellten Sekunden. */
    private fun skipButtons(): List<CommandButton> {
        val back = when (Settings.skipBackSec) {
            10 -> CommandButton.ICON_SKIP_BACK_10
            15 -> CommandButton.ICON_SKIP_BACK_15
            30 -> CommandButton.ICON_SKIP_BACK_30
            else -> CommandButton.ICON_SKIP_BACK
        }
        val fwd = when (Settings.skipForwardSec) {
            10 -> CommandButton.ICON_SKIP_FORWARD_10
            15 -> CommandButton.ICON_SKIP_FORWARD_15
            30 -> CommandButton.ICON_SKIP_FORWARD_30
            else -> CommandButton.ICON_SKIP_FORWARD
        }
        return listOf(
            CommandButton.Builder(back).setPlayerCommand(Player.COMMAND_SEEK_BACK)
                .setDisplayName(getString(R.string.skip_back, Settings.skipBackSec)).setSlots(CommandButton.SLOT_BACK).build(),
            CommandButton.Builder(fwd).setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                .setDisplayName(getString(R.string.skip_forward, Settings.skipForwardSec)).setSlots(CommandButton.SLOT_FORWARD).build(),
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            savePosition()
            stopSelf()
        }
    }

    override fun onDestroy() {
        savePosition()
        handler.removeCallbacks(saver)
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private val callback = object : MediaSession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.mapNotNull { resolve(it) }.toMutableList())
    }

    /** Aus der mediaId die echte Quelle machen: heruntergeladene Datei oder Nextcloud-Adresse. */
    private fun resolve(item: MediaItem): MediaItem? {
        val (bookId, index) = parseMediaId(item.mediaId) ?: return null
        val book = Library.book(bookId) ?: return null
        val t = book.tracks.getOrNull(index) ?: return null
        val uri = if (Downloads.has(bookId, index, t)) Uri.fromFile(Downloads.file(bookId, index, t))
        else Uri.parse(Settings.webDav()?.url(t.path) ?: return null)
        val cover = Library.coverOf(book)?.let { Uri.fromFile(it) }
        val meta = MediaMetadata.Builder()
            .setTitle(if (book.tracks.size > 1) t.title else book.title)
            .setArtist(book.author.ifEmpty { null })
            .setAlbumTitle(book.title)
            .setArtworkUri(cover)
            .setTrackNumber(index + 1)
            .setTotalTrackCount(book.tracks.size)
            .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build()
        return MediaItem.Builder().setMediaId(item.mediaId).setUri(uri).setMediaMetadata(meta).build()
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            handler.removeCallbacks(saver)
            if (isPlaying) {
                handler.postDelayed(saver, 10_000)
                parseMediaId(exo.currentMediaItem?.mediaId)?.let { Stock.onPlaying(it.first) }
            } else {
                savePosition()
                App.scope.launch { Progress.sync() }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = savePosition()

        override fun onPlaybackStateChanged(state: Int) {
            val (bookId, index) = parseMediaId(exo.currentMediaItem?.mediaId) ?: return
            if (state == Player.STATE_READY && exo.duration != C.TIME_UNSET) {
                Library.updateDuration(bookId, index, exo.duration)
            }
            if (state == Player.STATE_ENDED) {
                Progress.setPosition(bookId, index, exo.currentPosition, finished = true)
                App.scope.launch { Progress.sync() }
                NextUp.ended(this@PlaybackService, bookId)
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
            Settings.speed = playbackParameters.speed
        }
    }

    private fun savePosition() {
        if (!::exo.isInitialized) return
        val (bookId, index) = parseMediaId(exo.currentMediaItem?.mediaId) ?: return
        if (exo.playbackState == Player.STATE_ENDED) return
        Progress.setPosition(bookId, index, exo.currentPosition)
    }
}

/**
 * Für Hörbücher angepasst: „Weiter“/„Zurück“ (Benachrichtigung, Kopfhörer, Auto) springen um
 * 30 Sekunden statt zur nächsten Datei. Beim Fortsetzen geht es ein paar Sekunden zurück.
 */
@OptIn(UnstableApi::class)
class AudiobookPlayer(player: Player) : ForwardingPlayer(player) {
    private val extra = Player.Commands.Builder()
        .addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD)
        .build()

    override fun getAvailableCommands(): Player.Commands {
        val b = super.getAvailableCommands().buildUpon()
        for (i in 0 until extra.size()) b.add(extra.get(i))
        return b.build()
    }

    override fun isCommandAvailable(command: Int): Boolean = extra.contains(command) || super.isCommandAvailable(command)

    override fun getSeekBackIncrement(): Long = Settings.skipBackSec * 1000L
    override fun getSeekForwardIncrement(): Long = Settings.skipForwardSec * 1000L

    override fun seekBack() = jump(-Settings.skipBackSec * 1000L)
    override fun seekForward() = jump(Settings.skipForwardSec * 1000L)
    override fun seekToNext() = seekForward()
    override fun seekToPrevious() = seekBack()

    /** Springen, auch über Dateigrenzen hinweg (bei Büchern aus mehreren Dateien). */
    private fun jump(delta: Long) {
        val pos = currentPosition + delta
        val dur = duration
        when {
            pos < 0 && currentMediaItemIndex > 0 -> {
                val prev = currentMediaItemIndex - 1
                val prevDur = Library.book(parseMediaId(getMediaItemAt(prev).mediaId)?.first ?: "")
                    ?.tracks?.getOrNull(prev)?.durationMs ?: 0
                seekTo(prev, (prevDur + pos).coerceAtLeast(0))
            }
            dur != C.TIME_UNSET && pos > dur && currentMediaItemIndex < mediaItemCount - 1 ->
                seekTo(currentMediaItemIndex + 1, pos - dur)
            else -> seekTo(pos.coerceIn(0, if (dur == C.TIME_UNSET) Long.MAX_VALUE else dur))
        }
    }

    /** Wo und wann angehalten wurde (-1 = seitdem gesprungen oder nie angehalten). */
    private var pausedPos = -1L
    private var pausedTime = 0L

    init {
        // Auch Pausen, die nicht über die Session kommen (Kopfhörer gezogen, Anruf), zählen
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying && player.playbackState == Player.STATE_READY && !player.playWhenReady) {
                    pausedPos = player.currentPosition
                    pausedTime = System.currentTimeMillis()
                }
            }
        })
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        pausedPos = -1
        super.seekTo(mediaItemIndex, positionMs)
    }

    override fun seekTo(positionMs: Long) {
        pausedPos = -1
        super.seekTo(positionMs)
    }

    override fun play() {
        // Nur nach einer echten Pause zurückspringen, nicht nach einem Sprung zu Kapitel oder Lesezeichen
        if (!isPlaying && pausedPos >= 0 && kotlin.math.abs(currentPosition - pausedPos) < 1500) {
            val back = Settings.rewindFor(System.currentTimeMillis() - pausedTime)
            if (back > 0) super.seekTo((currentPosition - back).coerceAtLeast(0))
        }
        pausedPos = -1
        super.play()
    }
}
