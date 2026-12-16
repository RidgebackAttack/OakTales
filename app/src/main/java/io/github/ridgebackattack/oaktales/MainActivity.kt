package io.github.ridgebackattack.oaktales

import android.Manifest
import android.os.Build
import android.app.SearchManager
import androidx.compose.foundation.basicMarquee
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.AnimatedContent
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

enum class Tab { LIBRARY, BOOKMARKS, SETTINGS }
enum class Overlay { NONE, PLAYER, CHAPTERS, FOLDER, SERIES }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val coldStart = savedInstanceState == null
        setContent {
            OakTheme {
                // Beim Kaltstart das eigene Startbild über die (schon ladende) App legen
                var intro by rememberSaveable { mutableStateOf(coldStart) }
                Box(Modifier.fillMaxSize()) {
                    Root()
                    if (intro) Intro(onDone = { intro = false })
                }
            }
        }
        lifecycleScope.launch { runCatching { PlayerConn.connect(this@MainActivity) } }
        if (savedInstanceState == null) playFromSearch(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        playFromSearch(intent)
    }

    /** Sprachbefehl „Spiele … mit OakTales“ (Assistent, Android Auto): passendes Buch oder das zuletzt gehörte. */
    private fun playFromSearch(intent: Intent?) {
        if (intent?.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH || !Settings.ready) return
        val query = intent.getStringExtra(SearchManager.QUERY).orEmpty()
        val book = Library.search(query).firstOrNull() ?: Progress.lastBook() ?: return
        lifecycleScope.launch { runCatching { PlayerConn.play(this@MainActivity, book) } }
    }

    override fun onResume() {
        super.onResume()
        if (Settings.ready) App.scope.launch { Progress.sync(force = true) }
        App.scope.launch { UpdateChecker.check(this@MainActivity) }
    }
}

@Composable
private fun Root() {
    val account by Settings.accountFlow.collectAsStateLifecycle()
    var ready by rememberSaveable { mutableStateOf(Settings.ready) }
    if (account == null || !ready) {
        SetupScreen(onDone = { ready = true })
        return
    }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        ScanWorker.schedule(ctx)
        if (Library.books.value.isEmpty() || Library.outdated() || System.currentTimeMillis() - Library.scannedAt > 6 * 3600_000L) Library.scan()
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    Main(onLogout = { ready = false })
    EndSheet()
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Main(onLogout: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(Tab.LIBRARY) }
    var overlay by rememberSaveable { mutableStateOf(Overlay.NONE) }
    var seriesAuthor by rememberSaveable { mutableStateOf("") }
    val st by PlayerConn.state.collectAsStateLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Tablet quer: Bibliothek und Player nebeneinander, sobald etwas geladen ist.
        // Nicht auf sehr breiten, flachen Bildschirmen (Auto-Display): dort hat der Player im Querformat Vorrang.
        val panel = maxWidth >= 840.dp && maxHeight >= 600.dp && maxWidth < maxHeight * 2f && st.bookId != null
        val openPlayer = { if (!panel) overlay = Overlay.PLAYER }
        BackHandler(enabled = overlay != Overlay.NONE || tab != Tab.LIBRARY) {
            overlay = when (overlay) {
                Overlay.CHAPTERS -> if (panel) Overlay.NONE else Overlay.PLAYER
                Overlay.NONE -> { tab = Tab.LIBRARY; Overlay.NONE }
                else -> Overlay.NONE
            }
        }
        // Was gerade zu sehen ist; Wechsel werden überblendet, das Cover „fliegt“ zwischen Mini-Player und Player
        val shown = if (overlay == Overlay.PLAYER && panel) Overlay.NONE else overlay
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            AnimatedContent(
                shown, modifier = Modifier.fillMaxSize(), transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(200)) }, label = "screen",
            ) { target ->
                CompositionLocalProvider(LocalSharedScope provides this@SharedTransitionLayout, LocalAnimScope provides this) {
        when (target) {
            Overlay.PLAYER ->
                PlayerScreen(onClose = { overlay = Overlay.NONE }, openChapters = { overlay = Overlay.CHAPTERS })
            Overlay.CHAPTERS -> ChaptersScreen(onBack = { overlay = if (panel) Overlay.NONE else Overlay.PLAYER })
            Overlay.SERIES -> SeriesScreen(seriesAuthor, onBack = { overlay = Overlay.NONE }, openPlayer = openPlayer)
            Overlay.FOLDER -> FolderPickerScreen(Settings.folder, onBack = { overlay = Overlay.NONE }, onPick = {
                if (it.trim('/') !in Settings.folders) {
                    Settings.addFolder(it)
                    // Bücher aus einem hinzugefügten Ordner sind nicht „neu“, nur bisher nicht eingelesen
                    App.scope.launch { Library.scan(markNew = false) }
                }
                overlay = Overlay.NONE
            })
            Overlay.NONE -> Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Tabs(tab, { tab = it }, miniPlayer = !panel, openPlayer = openPlayer,
                        openSeries = { seriesAuthor = it; overlay = Overlay.SERIES },
                        addFolder = { overlay = Overlay.FOLDER }, onLogout = onLogout)
                }
                if (panel) Box(Modifier.width(440.dp).fillMaxHeight()) {
                    PlayerScreen(onClose = null, openChapters = { overlay = Overlay.CHAPTERS })
                }
            }
        }
                }
            }
        }
        // Buch zu Ende: Eichenblätter rieseln über alles
        LeafFall()
    }
}

@Composable
private fun Tabs(
    tab: Tab, setTab: (Tab) -> Unit, miniPlayer: Boolean, openPlayer: () -> Unit,
    openSeries: (String) -> Unit, addFolder: () -> Unit, onLogout: () -> Unit,
) {
    Scaffold(
        bottomBar = {
            Column {
                if (miniPlayer) MiniPlayer(onOpen = openPlayer)
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                    NavigationBarItem(
                        selected = tab == Tab.LIBRARY, onClick = { setTab(Tab.LIBRARY) },
                        icon = { Icon(Icons.AutoMirrored.Filled.LibraryBooks, null) }, label = { Text(stringResource(R.string.tab_library)) },
                    )
                    NavigationBarItem(
                        selected = tab == Tab.BOOKMARKS, onClick = { setTab(Tab.BOOKMARKS) },
                        icon = { Icon(Icons.Default.Bookmarks, null) }, label = { Text(stringResource(R.string.tab_bookmarks)) },
                    )
                    NavigationBarItem(
                        selected = tab == Tab.SETTINGS, onClick = { setTab(Tab.SETTINGS) },
                        icon = { Icon(Icons.Default.Settings, null) }, label = { Text(stringResource(R.string.tab_settings)) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (tab) {
                Tab.LIBRARY -> LibraryScreen(openPlayer = openPlayer, openSeries = openSeries)
                Tab.BOOKMARKS -> AllBookmarksScreen(openPlayer = openPlayer)
                Tab.SETTINGS -> SettingsScreen(addFolder = addFolder, onLogout = onLogout)
            }
        }
    }
}

/** Titel zurück, −30, Play/Pause, +30, Titel vor. */
@Composable
private fun MiniControls(book: Book, sec: Section, posMs: Long, playing: Boolean, k: Float, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (k > 1f) 14.dp else 2.dp)) {
        IconButton(onClick = { jumpSection(book, sec, -1, posMs) }, modifier = Modifier.size(36.dp * k)) {
            Icon(Icons.Default.SkipPrevious, stringResource(R.string.prev_chapter), Modifier.size(24.dp * k))
        }
        IconButton(
            onClick = { PlayerConn.back() }, modifier = Modifier.size(40.dp * k),
            colors = IconButtonDefaults.iconButtonColors(containerColor = Color.White.copy(alpha = 0.13f), contentColor = Oak.onDark),
        ) { Icon(backIcon(Settings.skipBackSec), stringResource(R.string.skip_back, Settings.skipBackSec), Modifier.size(24.dp * k)) }
        Surface(
            onClick = { PlayerConn.toggle() }, modifier = Modifier.size(46.dp * k),
            shape = RoundedCornerShape(15.dp * k), color = Oak.gold, contentColor = Oak.forest,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    stringResource(if (playing) R.string.pause else R.string.play), Modifier.size(28.dp * k),
                )
            }
        }
        IconButton(
            onClick = { PlayerConn.forward() }, modifier = Modifier.size(40.dp * k),
            colors = IconButtonDefaults.iconButtonColors(containerColor = Color.White.copy(alpha = 0.13f), contentColor = Oak.onDark),
        ) { Icon(forwardIcon(Settings.skipForwardSec), stringResource(R.string.skip_forward, Settings.skipForwardSec), Modifier.size(24.dp * k)) }
        IconButton(onClick = { jumpSection(book, sec, 1, posMs) }, modifier = Modifier.size(36.dp * k)) {
            Icon(Icons.Default.SkipNext, stringResource(R.string.next_chapter), Modifier.size(24.dp * k))
        }
    }
}

/** Am Buchende: „Weiter mit Band …“ – mit Countdown, falls der nächste Band von selbst startet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EndSheet() {
    val ctx = LocalContext.current
    val offer by NextUp.offer.collectAsStateLifecycle()
    val o = offer ?: return
    var left by remember(o) { mutableIntStateOf(((o.startAt - System.currentTimeMillis() + 999) / 1000).toInt().coerceAtLeast(0)) }
    LaunchedEffect(o) {
        while (o.startAt > 0 && left > 0) {
            delay(250)
            left = ((o.startAt - System.currentTimeMillis() + 999) / 1000).toInt().coerceAtLeast(0)
        }
    }
    ModalBottomSheet(onDismissRequest = { NextUp.dismiss() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SectionLabel(
                if (o.done.seriesIndex > 0) stringResource(R.string.volume_ended, o.done.seriesIndex) else stringResource(R.string.book_ended)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                BookCover(o.next, Modifier.size(112.dp).clip(RoundedCornerShape(16.dp)))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.continue_with_volume_short, o.next.seriesIndex),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(o.next.title, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(o.next.author.ifEmpty { null }, if (o.next.durationMs > 0) duration(o.next.durationMs) else null).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(
                onClick = { NextUp.start(ctx) }, modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface),
            ) {
                Icon(Icons.Default.PlayArrow, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.play_now))
            }
            if (o.startAt > 0) Text(
                pluralStringResource(R.plurals.starts_in, left, left),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            TextButton(onClick = { NextUp.dismiss() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.not_now))
            }
        }
    }
}

/** Leiste über der Navigation, solange etwas geladen ist. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MiniPlayer(onOpen: () -> Unit) {
    val st by PlayerConn.state.collectAsStateLifecycle()
    val books by Library.books.collectAsStateLifecycle()
    val book = remember(books, st.bookId) { st.bookId?.let { Library.book(it) } } ?: return
    TickWhileVisible()
    val frac = if (book.durationMs > 0) (book.absolute(st.track, st.posMs).toFloat() / book.durationMs).coerceIn(0f, 1f) else 0f
    Surface(onClick = onOpen, color = playerBase().first, contentColor = Oak.onDark) {
        Column {
            LinearProgressIndicator(
                progress = { frac }, color = Oak.gold, trackColor = Color.White.copy(alpha = 0.2f),
                modifier = Modifier.fillMaxWidth().height(3.dp), drawStopIndicator = {},
            )
            val sec = sectionOf(book, st.track, st.posMs, st.durMs)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Breites Display (Auto): Knöpfe in der Mitte, sonst rechts neben dem Titel
                val wide = maxWidth >= 700.dp
                val info: @Composable (Modifier) -> Unit = { m ->
                    Row(m, verticalAlignment = Alignment.CenterVertically) {
                        BookCover(book, sharedCover(book.id).size(44.dp).clip(RoundedCornerShape(10.dp)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            // Zu lange Titel laufen langsam durch (nach kurzer Pause)
                            Text(
                                book.title, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2000, repeatDelayMillis = 3000),
                            )
                            Text(
                                sec.title, style = MaterialTheme.typography.bodySmall, color = subOnDark(), maxLines = 1,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2000, repeatDelayMillis = 3000),
                            )
                        }
                    }
                }
                if (wide) Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    info(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.3f))
                    MiniControls(book, sec, st.posMs, st.playing, 1.15f, Modifier.align(Alignment.Center))
                } else Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    info(Modifier.weight(1f))
                    Spacer(Modifier.width(6.dp))
                    MiniControls(book, sec, st.posMs, st.playing, 1f)
                }
            }
        }
    }
}

/** Alle Lesezeichen, nach Buch gruppiert. */
@Composable
private fun AllBookmarksScreen(openPlayer: () -> Unit) {
    val ctx = LocalContext.current
    val progress by Progress.data.collectAsStateLifecycle()
    val books by Library.books.collectAsStateLifecycle()
    var edit by remember { mutableStateOf<Pair<Book, Bookmark>?>(null) }
    val groups = remember(progress.bookmarks, books) {
        progress.bookmarks.filter { !it.deleted }.groupBy { it.bookId }
            .mapNotNull { (id, l) -> Library.book(id)?.let { it to l.sortedWith(compareBy({ m -> m.track }, { m -> m.posMs })) } }
            .sortedWith(compareBy<Pair<Book, List<Bookmark>>, String>(naturalOrder) { it.first.title })
    }
    androidx.compose.foundation.lazy.LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
    ) {
        item { Text(stringResource(R.string.tab_bookmarks), style = MaterialTheme.typography.headlineSmall) }
        if (groups.isEmpty()) item {
            Text(stringResource(R.string.no_bookmarks_all), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        groups.forEach { (book, marks) ->
            item(key = "h" + book.id) {
                SectionLabel(book.title, Modifier.padding(top = 12.dp))
            }
            marks.forEach { m ->
                item(key = m.id) {
                    BookmarkCard(book, m, onClick = {
                        App.scope.launch { PlayerConn.play(ctx, book, m.track, m.posMs); openPlayer() }
                    }, onEdit = { edit = book to m })
                }
            }
        }
    }
    edit?.let { (book, m) ->
        BookmarkDialog(
            title = stringResource(R.string.bookmark_at, clock(book.absolute(m.track, m.posMs))), initial = m.note,
            onDismiss = { edit = null }, onSave = { Progress.editBookmark(m.id, it); edit = null },
        )
    }
}
