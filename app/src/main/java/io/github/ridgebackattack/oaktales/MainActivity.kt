package io.github.ridgebackattack.oaktales

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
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
enum class Overlay { NONE, PLAYER, CHAPTERS, FOLDER }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { OakTheme { Root() } }
        lifecycleScope.launch { runCatching { PlayerConn.connect(this@MainActivity) } }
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
    LaunchedEffect(Unit) {
        if (Library.books.value.isEmpty() || Library.outdated() || System.currentTimeMillis() - Library.scannedAt > 6 * 3600_000L) Library.scan()
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    var tab by rememberSaveable { mutableStateOf(Tab.LIBRARY) }
    var overlay by rememberSaveable { mutableStateOf(Overlay.NONE) }
    BackHandler(enabled = overlay != Overlay.NONE || tab != Tab.LIBRARY) {
        overlay = when (overlay) {
            Overlay.CHAPTERS -> Overlay.PLAYER
            Overlay.NONE -> { tab = Tab.LIBRARY; Overlay.NONE }
            else -> Overlay.NONE
        }
    }

    when (overlay) {
        Overlay.PLAYER -> { PlayerScreen(onClose = { overlay = Overlay.NONE }, openChapters = { overlay = Overlay.CHAPTERS }); return }
        Overlay.CHAPTERS -> { ChaptersScreen(onBack = { overlay = Overlay.PLAYER }); return }
        Overlay.FOLDER -> {
            FolderPickerScreen(Settings.folder, onBack = { overlay = Overlay.NONE }, onPick = {
                val changed = it != Settings.folder
                Settings.setFolder(it)
                if (changed) {
                    Library.clear()
                    App.scope.launch { Library.scan(); Progress.sync(force = true) }
                }
                overlay = Overlay.NONE
                tab = Tab.LIBRARY
            })
            return
        }
        Overlay.NONE -> Unit
    }

    Scaffold(
        bottomBar = {
            Column {
                MiniPlayer(onOpen = { overlay = Overlay.PLAYER })
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                    NavigationBarItem(
                        selected = tab == Tab.LIBRARY, onClick = { tab = Tab.LIBRARY },
                        icon = { Icon(Icons.AutoMirrored.Filled.LibraryBooks, null) }, label = { Text(stringResource(R.string.tab_library)) },
                    )
                    NavigationBarItem(
                        selected = tab == Tab.BOOKMARKS, onClick = { tab = Tab.BOOKMARKS },
                        icon = { Icon(Icons.Default.Bookmarks, null) }, label = { Text(stringResource(R.string.tab_bookmarks)) },
                    )
                    NavigationBarItem(
                        selected = tab == Tab.SETTINGS, onClick = { tab = Tab.SETTINGS },
                        icon = { Icon(Icons.Default.Settings, null) }, label = { Text(stringResource(R.string.tab_settings)) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (tab) {
                Tab.LIBRARY -> LibraryScreen(openPlayer = { overlay = Overlay.PLAYER })
                Tab.BOOKMARKS -> AllBookmarksScreen(openPlayer = { overlay = Overlay.PLAYER })
                Tab.SETTINGS -> SettingsScreen(changeFolder = { overlay = Overlay.FOLDER }, onLogout = { ready = false })
            }
        }
    }
}

/** Leiste über der Navigation, solange etwas geladen ist. */
@Composable
private fun MiniPlayer(onOpen: () -> Unit) {
    val st by PlayerConn.state.collectAsStateLifecycle()
    val books by Library.books.collectAsStateLifecycle()
    val book = books.firstOrNull { it.id == st.bookId } ?: return
    TickWhileVisible()
    val frac = if (book.durationMs > 0) (book.absolute(st.track, st.posMs).toFloat() / book.durationMs).coerceIn(0f, 1f) else 0f
    Surface(onClick = onOpen, color = Oak.forest, contentColor = Oak.onDark) {
        Column {
            LinearProgressIndicator(
                progress = { frac }, color = Oak.gold, trackColor = Oak.leaf,
                modifier = Modifier.fillMaxWidth().height(3.dp), drawStopIndicator = {},
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BookCover(book, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        sectionOf(book, st.track, st.posMs, st.durMs).title, style = MaterialTheme.typography.bodySmall,
                        color = Oak.mintLight, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { PlayerConn.toggle() }) {
                    Icon(
                        if (st.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        stringResource(if (st.playing) R.string.pause else R.string.play), tint = Oak.gold,
                    )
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
    var edit by androidx.compose.runtime.remember { mutableStateOf<Pair<Book, Bookmark>?>(null) }
    val groups = progress.bookmarks.filter { !it.deleted }.groupBy { it.bookId }
        .mapNotNull { (id, l) -> books.firstOrNull { it.id == id }?.let { it to l.sortedWith(compareBy({ m -> m.track }, { m -> m.posMs })) } }
        .sortedWith(compareBy<Pair<Book, List<Bookmark>>, String>(naturalOrder) { it.first.title })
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
