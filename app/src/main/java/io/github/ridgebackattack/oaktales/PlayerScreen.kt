package io.github.ridgebackattack.oaktales

import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import kotlinx.coroutines.delay

/** Während der Bildschirm sichtbar ist, die Position regelmäßig abfragen. */
@Composable
fun TickWhileVisible() {
    LaunchedEffect(Unit) {
        while (true) {
            PlayerConn.refresh()
            delay(500)
        }
    }
}

/** Sprung-Symbole passend zur eingestellten Sprungweite (für 15 und 60 s gibt es kein eigenes). */
internal fun backIcon(sec: Int) = when (sec) {
    10 -> Icons.Default.Replay10
    30 -> Icons.Default.Replay30
    else -> Icons.Default.Replay
}

internal fun forwardIcon(sec: Int) = when (sec) {
    10 -> Icons.Default.Forward10
    30 -> Icons.Default.Forward30
    else -> Icons.Default.FastForward
}

/** Was im Player zu einem Zeitpunkt angezeigt wird: aktueller Abschnitt (Kapitel oder Datei). */
data class Section(val title: String, val index: Int, val count: Int, val track: Int, val startMs: Long, val endMs: Long)

fun sectionOf(b: Book, track: Int, pos: Long, durMs: Long): Section {
    val ci = b.chapterAt(track, pos)
    val trackDur = b.tracks.getOrNull(track)?.durationMs?.takeIf { it > 0 } ?: durMs
    if (ci >= 0 && b.chapters.isNotEmpty()) {
        val c = b.chapters[ci]
        val (_, end) = b.chapterEnd(ci)
        return Section(c.title, ci, b.chapters.size, c.track, c.startMs, if (end > 0) end else trackDur)
    }
    return Section(b.tracks.getOrNull(track)?.title ?: b.title, track, b.tracks.size, track, 0, trackDur)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
/** [onClose] = null: fest neben der Bibliothek (Tablet), ohne Schließen-Knopf. */
fun PlayerScreen(onClose: (() -> Unit)?, openChapters: () -> Unit) {
    TickWhileVisible()
    val st by PlayerConn.state.collectAsStateLifecycle()
    val books by Library.books.collectAsStateLifecycle()
    val book = remember(books, st.bookId) { st.bookId?.let { Library.book(it) } }
    if (book == null) {
        // Nichts geladen (z. B. direkt nach dem Start): das zuletzt gehörte Buch bereitlegen
        val ctx = LocalContext.current
        LaunchedEffect(Unit) { Progress.lastBook()?.let { runCatching { PlayerConn.load(ctx, it) } } }
        Box(Modifier.fillMaxSize().background(playerBase().second).statusBarsPadding(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.nothing_playing), color = Oak.onDark)
                if (onClose != null) TextButton(onClick = onClose) { Text(stringResource(R.string.back), color = Oak.gold) }
            }
        }
        return
    }
    val dl by remember(book.id) { Downloads.state(book.id) }.collectAsState(null)
    val dlChanged by Downloads.changed.collectAsState()
    val offline = remember(book, dlChanged, dl) { Downloads.isOffline(book) }
    var showSpeed by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    val prog by Progress.data.collectAsStateLifecycle()
    val finished = prog.books[book.id]?.finished == true
    // Hintergrund in den Farben des Covers; bei laufendem Schlaftimer Nachthimmel, alles etwas gedämpft
    val sleeping = st.sleepAt > 0
    val tones = rememberCoverTones(book) ?: playerBase()
    val top by animateColorAsState(if (sleeping) NightSky else tones.first, tween(700), label = "top")
    val bottom by animateColorAsState(if (sleeping) NightSky else tones.second, tween(700), label = "bottom")
    val dim by animateFloatAsState(if (sleeping) 0.6f else 1f, tween(700), label = "dim")
    val coverFile = remember(book.coverFile) { Library.coverOf(book) }
    val cover: @Composable (Modifier) -> Unit = { m ->
        Box(m) {
            BookCover(book, sharedCover(book.id).fillMaxSize(), large = true)
            if (sleeping) Box(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).background(Color.Black.copy(alpha = 0.45f)))
            if (finished) HeardSeal(92.dp, Modifier.align(Alignment.TopEnd).padding(14.dp), stamp = true)
        }
    }
    var bookmarkAt by remember { mutableStateOf<Pair<Int, Long>?>(null) }

    val sec = sectionOf(book, st.track, st.posMs, st.durMs)
    val inSection = (st.posMs - sec.startMs).coerceAtLeast(0)
    val secLen = (sec.endMs - sec.startMs).coerceAtLeast(1)
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val sliderValue = if (dragging) dragValue else (inSection.toFloat() / secLen).coerceIn(0f, 1f)
    val shownPos = if (dragging) (dragValue * secLen).toLong() else inSection
    val bookLeft = (book.durationMs - book.absolute(st.track, st.posMs)).coerceAtLeast(0)

    val downloadButton: @Composable () -> Unit = {
        IconButton(onClick = { if (!offline && dl?.running != true) Downloads.start(book.id) }, modifier = Modifier.size(56.dp)) {
            when {
                dl?.running == true -> CircularProgressIndicator(
                    progress = { dl!!.progress }, color = Oak.gold, trackColor = Oak.leaf,
                    modifier = Modifier.size(24.dp), strokeWidth = 3.dp,
                )
                offline -> Icon(Icons.Default.DownloadDone, stringResource(R.string.offline_available), tint = Oak.gold)
                else -> Icon(Icons.Default.Download, stringResource(R.string.download_short), tint = Oak.onDark)
            }
        }
    }
    val titles: @Composable (Boolean) -> Unit = { big ->
        Column(Modifier.fillMaxWidth()) {
            Text(
                sec.title, style = if (big) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                color = Oak.onDark, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(book.title, book.author).filter { it.isNotEmpty() }.distinct().joinToString(" · "),
                style = if (big) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                color = subOnDark(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val bookLeftText = if (book.durationMs > 0)
        stringResource(R.string.left_in_book, duration((bookLeft / st.speed.coerceAtLeast(0.5f)).toLong())) else ""
    val slider: @Composable (Boolean) -> Unit = { wide ->
        Column(Modifier.fillMaxWidth()) {
            Slider(
                value = sliderValue,
                onValueChange = { dragging = true; dragValue = it },
                onValueChangeFinished = {
                    PlayerConn.seekTo(sec.track, sec.startMs + (dragValue * secLen).toLong())
                    dragging = false
                },
                colors = SliderDefaults.colors(thumbColor = Oak.gold, activeTrackColor = Oak.gold, inactiveTrackColor = Color.White.copy(alpha = 0.18f)),
                modifier = Modifier.fillMaxWidth(),
            )
            val style = if (wide) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium
            Row(Modifier.fillMaxWidth()) {
                Text(clock(shownPos), style = style, color = subOnDark())
                Spacer(Modifier.weight(1f))
                if (wide && bookLeftText.isNotEmpty()) {
                    Text(bookLeftText, style = style, color = Oak.outline)
                    Spacer(Modifier.weight(1f))
                }
                Text(stringResource(R.string.left_in_section, clock(secLen - shownPos)), style = style, color = subOnDark())
            }
            if (!wide && book.durationMs > 0) {
                // Ganzes Buch: Leiste mit Kapitel-Strichen
                BookBar(book, st.track, st.posMs, Modifier.padding(top = 10.dp))
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    if (sec.count > 1) Text(
                        stringResource(if (book.chapters.isNotEmpty()) R.string.chapter_of else R.string.part_of, sec.index + 1, sec.count),
                        style = MaterialTheme.typography.labelSmall, color = Oak.outline,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(bookLeftText, style = MaterialTheme.typography.labelSmall, color = Oak.outline)
                }
            }
        }
    }
    val controls: @Composable (Float) -> Unit = { k ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { jumpSection(book, sec, -1, st.posMs) }, modifier = Modifier.size(48.dp * k)) {
                Icon(Icons.Default.SkipPrevious, stringResource(R.string.prev_chapter), tint = Oak.onDark, modifier = Modifier.size(30.dp * k))
            }
            RoundButton(backIcon(Settings.skipBackSec), stringResource(R.string.skip_back, Settings.skipBackSec), k) { PlayerConn.back() }
            Button(
                onClick = { PlayerConn.toggle() }, shape = RoundedCornerShape(28.dp * k), contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Oak.gold, contentColor = Oak.forest),
                modifier = Modifier.size(84.dp * k),
            ) {
                if (st.buffering && !st.playing) CircularProgressIndicator(Modifier.size(32.dp * k), color = Oak.forest, strokeWidth = 3.dp)
                else Icon(
                    if (st.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    stringResource(if (st.playing) R.string.pause else R.string.play), Modifier.size(40.dp * k),
                )
            }
            RoundButton(forwardIcon(Settings.skipForwardSec), stringResource(R.string.skip_forward, Settings.skipForwardSec), k) { PlayerConn.forward() }
            IconButton(onClick = { jumpSection(book, sec, 1, st.posMs) }, modifier = Modifier.size(48.dp * k)) {
                Icon(Icons.Default.SkipNext, stringResource(R.string.next_chapter), tint = Oak.onDark, modifier = Modifier.size(30.dp * k))
            }
        }
    }
    val actions: @Composable (Boolean) -> Unit = { wide ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (wide) 10.dp else 8.dp)) {
            val sleepLeft = if (st.sleepAt > 0) (st.sleepAt - System.currentTimeMillis()).coerceAtLeast(0) else 0
            ActionTile(null, speedLabel(st.speed), stringResource(R.string.speed), Modifier.weight(1f), wide = wide) { showSpeed = true }
            ActionTile(
                Icons.Default.Bedtime, if (st.sleepAt > 0) clock(sleepLeft) else null,
                stringResource(R.string.sleep_timer), Modifier.weight(1f), active = st.sleepAt > 0, wide = wide,
            ) { showSleep = true }
            ActionTile(Icons.AutoMirrored.Filled.List, null, stringResource(R.string.chapters), Modifier.weight(1f), wide = wide) { openChapters() }
            ActionTile(Icons.Default.BookmarkBorder, null, stringResource(R.string.bookmark_add), Modifier.weight(1f), wide = wide) {
                bookmarkAt = st.track to st.posMs
            }
        }
    }

    BoxWithConstraints(
        // Hintergrund (Farben, unscharfes Cover) reicht bis unter die Leisten des Systems; nur der Inhalt hält Abstand
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, lerp(top, bottom, 0.45f), bottom)))
    ) {
        val wideLayout = maxWidth > maxHeight * 1.3f
        // Querformat: das Cover verschwommen als ganzer Hintergrund (Unschärfe gibt es erst ab Android 12)
        if (wideLayout && !sleeping && coverFile != null && Build.VERSION.SDK_INT >= 31) {
            AsyncImage(
                model = coverFile, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.15f; scaleY = 1.15f }.blur(46.dp),
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(listOf(Color(0x400A0E16), Color(0xA00A0E16), Color(0xB80A0E16)))
                )
            )
        }
        if (sleeping) SleepSky(Modifier.fillMaxSize())

        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        // Querformat (z. B. Auto-Display): Cover links über die ganze Höhe, Steuerung rechts
        if (wideLayout) {
            Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Box(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true)) {
                    cover(Modifier.fillMaxSize())
                    if (onClose != null) IconButton(
                        onClick = onClose, modifier = Modifier.align(Alignment.TopStart).padding(10.dp).size(52.dp),
                        colors = IconButtonDefaults.iconButtonColors(containerColor = Color(0x990F1F18), contentColor = Oak.onDark),
                    ) { Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.close), Modifier.size(30.dp)) }
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.now_playing).uppercase(),
                                style = MaterialTheme.typography.labelLarge, color = Oak.outline,
                            )
                            Box(Modifier.graphicsLayer { alpha = dim }) { titles(true) }
                        }
                        downloadButton()
                    }
                    Box(Modifier.graphicsLayer { alpha = dim }) { slider(true) }
                    Box(Modifier.graphicsLayer { alpha = dim }) { controls(1.25f) }
                    actions(true)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onClose != null) IconButton(onClick = onClose) {
                        Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.close), tint = Oak.onDark)
                    } else Spacer(Modifier.width(48.dp))
                    Text(
                        stringResource(R.string.now_playing).uppercase(), modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium, color = Oak.outline,
                    )
                    downloadButton()
                }
                Spacer(Modifier.height(8.dp))
                cover(Modifier.weight(1f, fill = false).widthIn(max = 420.dp).aspectRatio(1f))
                Spacer(Modifier.height(24.dp))
                Box(Modifier.graphicsLayer { alpha = dim }) { titles(false) }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.graphicsLayer { alpha = dim }) { slider(false) }
                Spacer(Modifier.height(16.dp))
                Box(Modifier.graphicsLayer { alpha = dim }) { controls(1f) }
                Spacer(Modifier.height(24.dp))
                Box(Modifier.padding(bottom = 16.dp)) { actions(false) }
            }
        }
        }
    }

    if (showSpeed) SpeedDialog(st.speed, onDismiss = { showSpeed = false })
    if (showSleep) SleepDialog(
        chapterLeftMs = ((sec.endMs - st.posMs) / st.speed.coerceAtLeast(0.5f)).toLong(),
        active = st.sleepAt > 0, onDismiss = { showSleep = false },
    )
    bookmarkAt?.let { (t, p) ->
        BookmarkDialog(
            title = stringResource(R.string.bookmark_at, clock(book.absolute(t, p))), initial = "",
            onDismiss = { bookmarkAt = null },
            onSave = { note -> Progress.addBookmark(Bookmark(bookId = book.id, track = t, posMs = p, note = note)); bookmarkAt = null },
        )
    }
}

/** Zum vorigen/nächsten Kapitel. Zurück: erst an den Anfang des aktuellen, wenn schon > 3 s gehört. */
internal fun jumpSection(b: Book, sec: Section, dir: Int, pos: Long) {
    if (b.chapters.isEmpty()) {
        val t = (sec.track + dir).coerceIn(0, b.tracks.lastIndex)
        if (dir < 0 && pos - sec.startMs > 3000) PlayerConn.seekTo(sec.track, 0) else PlayerConn.seekTo(t, 0)
        return
    }
    if (dir < 0 && pos - sec.startMs > 3000) { PlayerConn.seekTo(sec.track, sec.startMs); return }
    val c = b.chapters.getOrNull((sec.index + dir).coerceIn(0, b.chapters.lastIndex)) ?: return
    PlayerConn.seekTo(c.track, c.startMs)
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, k: Float = 1f, onClick: () -> Unit) {
    IconButton(
        onClick = onClick, modifier = Modifier.size(60.dp * k),
        colors = IconButtonDefaults.iconButtonColors(containerColor = Color.White.copy(alpha = 0.13f), contentColor = Oak.onDark),
    ) { Icon(icon, label, Modifier.size(30.dp * k)) }
}

@Composable
private fun ActionTile(
    icon: ImageVector?, big: String?, label: String, modifier: Modifier,
    active: Boolean = false, wide: Boolean = false, onClick: () -> Unit,
) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(18.dp),
        color = Color.White.copy(alpha = if (active) 0.22f else 0.10f), contentColor = Oak.onDark,
        modifier = modifier.heightIn(min = 64.dp),
    ) {
        // Breit: Symbol und Beschriftung nebeneinander (größer, gut im Auto zu treffen)
        if (wide) Row(
            Modifier.padding(horizontal = 8.dp, vertical = 14.dp), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (big != null) Text(big, style = MaterialTheme.typography.titleMedium, color = if (active) Oak.gold else Oak.onDark)
            else if (icon != null) Icon(icon, null, Modifier.size(24.dp))
            Spacer(Modifier.size(10.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Column(
            Modifier.padding(vertical = 10.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (big != null) Text(big, style = MaterialTheme.typography.titleSmall, color = if (active) Oak.gold else Oak.onDark)
            else if (icon != null) Icon(icon, null, Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedDialog(current: Float, onDismiss: () -> Unit) {
    val options = listOf(0.8f, 0.9f, 1.0f, 1.1f, 1.2f, 1.3f, 1.5f, 1.75f, 2.0f)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.speed)) },
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { s ->
                    FilterChip(
                        selected = kotlin.math.abs(current - s) < 0.01f,
                        onClick = { PlayerConn.setSpeed(s); onDismiss() },
                        label = { Text(speedLabel(s)) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SleepDialog(chapterLeftMs: Long, active: Boolean, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sleep_timer)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15, 30, 45, 60, 90).forEach { m ->
                        FilterChip(selected = false, onClick = { PlayerConn.sleep(m); onDismiss() }, label = { Text(stringResource(R.string.minutes, m)) })
                    }
                }
                if (chapterLeftMs > 0) FilterChip(
                    selected = false, onClick = { PlayerConn.sleepFor(chapterLeftMs + 1500); onDismiss() },
                    label = { Text(stringResource(R.string.sleep_end_of_chapter)) },
                )
            }
        },
        confirmButton = {
            if (active) TextButton(onClick = { PlayerConn.sleep(0); onDismiss() }) { Text(stringResource(R.string.sleep_off)) }
            else TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
fun BookmarkDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var note by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.note_optional)) }, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = { TextButton(onClick = { onSave(note.trim()) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Kapitel und Lesezeichen des laufenden Buchs. */
@Composable
fun ChaptersScreen(onBack: () -> Unit) {
    TickWhileVisible()
    val st by PlayerConn.state.collectAsStateLifecycle()
    val books by Library.books.collectAsStateLifecycle()
    val progress by Progress.data.collectAsStateLifecycle()
    val book = books.firstOrNull { it.id == st.bookId }
    if (book == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    var tab by rememberSaveable { mutableStateOf(0) }
    var edit by remember { mutableStateOf<Bookmark?>(null) }
    val marks = progress.bookmarks.filter { it.bookId == book.id && !it.deleted }.sortedWith(compareBy({ it.track }, { it.posMs }))
    val sections: List<Section> = if (book.chapters.isNotEmpty()) book.chapters.indices.map { i ->
        val c = book.chapters[i]
        val (_, end) = book.chapterEnd(i)
        Section(c.title.ifEmpty { stringResource(R.string.chapter_n, i + 1) }, i, book.chapters.size, c.track, c.startMs, end)
    } else book.tracks.mapIndexed { i, t -> Section(t.title, i, book.tracks.size, i, 0, t.durationMs) }
    val currentIdx = sectionOf(book, st.track, st.posMs, st.durMs).index
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentIdx - 2).coerceAtLeast(0))

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            Text(book.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            SegmentedButton(selected = tab == 0, onClick = { tab = 0 }, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
                Text(stringResource(R.string.chapters))
            }
            SegmentedButton(selected = tab == 1, onClick = { tab = 1 }, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
                Text(stringResource(R.string.bookmarks_n, marks.size))
            }
        }
        Spacer(Modifier.height(8.dp))
        if (tab == 0) {
            if (sections.size <= 1 && book.chapters.isEmpty()) {
                Text(
                    stringResource(R.string.no_chapters), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp),
                )
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                itemsIndexed(sections) { i, s ->
                    val done = i < currentIdx
                    val now = i == currentIdx
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable { PlayerConn.seekTo(s.track, s.startMs); onBack() }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
                                .background(if (now) Oak.gold else if (done) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) { Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = if (now) Oak.forest else MaterialTheme.colorScheme.onSurfaceVariant) }
                        Spacer(Modifier.size(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.title, style = MaterialTheme.typography.bodyLarge, fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                when {
                                    now -> stringResource(R.string.chapter_playing, clock(st.posMs - s.startMs), clock(s.endMs - s.startMs))
                                    done -> stringResource(R.string.chapter_done)
                                    else -> stringResource(R.string.chapter_open)
                                },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (s.endMs > s.startMs) Text(clock(s.endMs - s.startMs), style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        } else {
            if (marks.isEmpty()) Text(
                stringResource(R.string.no_bookmarks), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp),
            )
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(marks, key = { _, m -> m.id }) { _, m ->
                    BookmarkCard(book, m, onClick = { PlayerConn.seekTo(m.track, m.posMs); onBack() }, onEdit = { edit = m })
                }
            }
        }
    }
    edit?.let { m ->
        BookmarkDialog(
            title = stringResource(R.string.bookmark_at, clock(book.absolute(m.track, m.posMs))), initial = m.note,
            onDismiss = { edit = null }, onSave = { Progress.editBookmark(m.id, it); edit = null },
        )
    }
}

@Composable
fun BookmarkCard(book: Book, m: Bookmark, onClick: () -> Unit, onEdit: () -> Unit) {
    val ci = book.chapterAt(m.track, m.posMs)
    Surface(onClick = onClick, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Bookmark, null, tint = Oak.trunk, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(
                        (if (ci >= 0) stringResource(R.string.chapter_n, ci + 1) + " · " else "") + clock(book.absolute(m.track, m.posMs)),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (m.note.isNotEmpty()) Text(m.note, style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, stringResource(R.string.edit)) }
            IconButton(onClick = { Progress.deleteBookmark(m.id) }) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
        }
    }
}
