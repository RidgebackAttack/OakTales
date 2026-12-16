package io.github.ridgebackattack.oaktales

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.filled.ViewWeek
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.RadioButton
import androidx.compose.material.icons.automirrored.filled.Sort
import kotlinx.coroutines.launch

enum class Filter { ALL, STARTED, NEW, OFFLINE }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(openPlayer: () -> Unit, openSeries: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val books by Library.books.collectAsStateLifecycle()
    val scanning by Library.scanning.collectAsStateLifecycle()
    val error by Library.error.collectAsStateLifecycle()
    val scanProgress by Library.progress.collectAsStateLifecycle()
    val progress by Progress.data.collectAsStateLifecycle()
    val player by PlayerConn.state.collectAsStateLifecycle()
    val playingId = if (player.playing) player.bookId else null
    val dlChanged by Downloads.changed.collectAsState()
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Book?>(null) }
    var sortSheet by remember { mutableStateOf(false) }
    val sort by Sorting.options.collectAsStateLifecycle()

    val offline = remember(books, dlChanged) { books.filter { Downloads.isOffline(it) }.map { it.id }.toSet() }
    // Filtern und Sortieren nur, wenn sich etwas davon ändert – der Hörstand ändert sich beim Hören alle paar Sekunden
    val shown = remember(books, progress.books, offline, filter, query) {
        books.filter { b ->
            val p = progress.books[b.id]
            val st = statusOf(b, p)
            val f = when (filter) {
                Filter.ALL -> true
                Filter.STARTED -> st.started && !st.finished
                Filter.NEW -> Library.isNew(b, p)
                Filter.OFFLINE -> b.id in offline
            }
            f && (query.isBlank() || b.title.contains(query, true) || b.author.contains(query, true))
        }
    }
    val rows = remember(shown, sort, progress.books) { arrange(shown, sort, progress.books) }
    val newCount = remember(books, progress.books) { books.count { Library.isNew(it, progress.books[it.id]) } }
    val current = remember(books, progress.books) {
        progress.books.entries.filter { !it.value.finished && it.value.updatedAt > 0 }
            .sortedByDescending { it.value.updatedAt }
            .firstNotNullOfOrNull { e -> Library.book(e.key) }
    }
    // Zuletzt gehört: die letzten Bücher (auch beendete), ohne das aus „Weiterhören“
    val recent = remember(books, progress.books, current) {
        progress.books.entries.filter { it.value.updatedAt > 0 && it.key != current?.id }
            .sortedByDescending { it.value.updatedAt }
            .mapNotNull { Library.book(it.key) }
            .take(12)
    }

    Column(Modifier.fillMaxSize()) {
        // Kopfzeile
        Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (searching) {
                OutlinedTextField(
                    query, { query = it }, singleLine = true, modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                )
                IconButton(onClick = { searching = false; query = "" }) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
            } else {
                AppLogo(34.dp)
                Spacer(Modifier.width(10.dp))
                Text("OakTales", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { searching = true }) { Icon(Icons.Default.Search, stringResource(R.string.search)) }
                ViewToggle(sort.shelf) { Sorting.set(ctx, sort.copy(shelf = it)) }
                IconButton(onClick = { sortSheet = true }) {
                    Icon(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.sort))
                }
            }
        }
        PullToRefreshBox(isRefreshing = scanning, onRefresh = { scope.launch { Library.scan() } }, modifier = Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { UpdateBanner() }
                scanProgress?.takeIf { it.total >= 3 }?.let { p ->
                    item(span = { GridItemSpan(maxLineSpan) }) { ScanBanner(p) }
                }
                if (current != null && !searching) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SectionLabel(stringResource(R.string.continue_listening))
                            ContinueCard(current, progress.books[current.id], onOpen = {
                                // Player mit diesem Buch öffnen (geladen, aber noch nicht abspielend)
                                scope.launch { PlayerConn.load(ctx, current); openPlayer() }
                            }) {
                                scope.launch { PlayerConn.play(ctx, current); openPlayer() }
                            }
                        }
                    }
                }
                if (recent.isNotEmpty() && !searching) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SectionLabel(stringResource(R.string.recently_heard))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(recent, key = { it.id }) { b -> RecentTile(b, progress.books[b.id]) { sheet = b } }
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Filter.entries.forEach { f ->
                            FilterChip(
                                selected = filter == f, onClick = { filter = f },
                                label = {
                                    Text(stringResource(when (f) {
                                        Filter.ALL -> R.string.filter_all
                                        Filter.STARTED -> R.string.filter_started
                                        Filter.NEW -> R.string.filter_new
                                        Filter.OFFLINE -> R.string.filter_offline
                                    }) + if (f == Filter.NEW && newCount > 0) " $newCount" else "")
                                },
                                leadingIcon = if (filter == f) { { Icon(Icons.Default.Check, null, Modifier.size(16.dp)) } } else null,
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
                            )
                        }
                    }
                }
                if (shown.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            Modifier.clickable { sortSheet = true }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.sorted_by, stringResource(sortLabel(sort.by))) +
                                    if (sort.descending) " ↓" else "",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (shown.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyLibrary(scanning, error, books.isEmpty())
                    }
                }
                if (sort.shelf) {
                    // Regal: je Gruppe (Autor) ein Brett mit Buchrücken
                    var i = 0
                    while (i < rows.size) {
                        val header = rows[i] as? LibItem.Header
                        if (header != null) i++
                        val group = mutableListOf<Book>()
                        while (i < rows.size && rows[i] is LibItem.Item) { group += (rows[i] as LibItem.Item).book; i++ }
                        val key = header?.title ?: "all"
                        if (header != null) item(key = "sh-h-$key", span = { GridItemSpan(maxLineSpan) }) {
                            SectionLabel(header.title.ifEmpty { stringResource(R.string.no_author) }, Modifier.padding(top = 8.dp))
                        }
                        if (group.isNotEmpty()) item(key = "sh-$key", span = { GridItemSpan(maxLineSpan) }) {
                            Shelf(group, player.bookId, progress.books) { sheet = it }
                        }
                    }
                } else rows.forEachIndexed { i, it ->
                    when (it) {
                        is LibItem.Header -> item(key = "h$i", span = { GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                SectionLabel(it.title.ifEmpty { stringResource(R.string.no_author) }, Modifier.weight(1f))
                                if (it.count >= 2 && it.author.isNotBlank()) Text(
                                    stringResource(R.string.series_open), style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.clickable { openSeries(it.author) }.padding(vertical = 6.dp, horizontal = 4.dp),
                                )
                            }
                        }
                        is LibItem.Item -> item(key = it.book.id) {
                            BookTile(it.book, progress.books[it.book.id], it.book.id in offline, sort.lastNameFirst, it.book.id == playingId) { sheet = it.book }
                        }
                    }
                }
            }
        }
    }
    sheet?.let { b -> BookSheet(b, onDismiss = { sheet = null }, openPlayer = openPlayer) }
    if (sortSheet) SortSheet(sort, onDismiss = { sortSheet = false }) { Sorting.set(ctx, it) }
}

/** Kleine Kachel für „Zuletzt gehört“: Cover mit Fortschritt (bzw. Häkchen) und Titel. */
@Composable
private fun RecentTile(b: Book, p: BookProgress?, onClick: () -> Unit) {
    val st = statusOf(b, p)
    Column(Modifier.width(64.dp).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(10.dp))) {
            BookCover(b, Modifier.fillMaxSize())
            if (st.finished) Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 7.dp).size(16.dp).background(Oak.gold, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.Check, null, Modifier.size(11.dp), tint = Oak.forest) }
            if (st.started || st.finished) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(Color(0x730F1A14))) {
                Box(Modifier.fillMaxWidth(if (st.finished) 1f else st.fraction).fillMaxHeight().background(Oak.gold))
            }
        }
        Text(b.title, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Einlesen läuft: wie weit, und welches Buch gerade dran ist. */
@Composable
private fun ScanBanner(p: Library.ScanProgress) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row {
                Text(stringResource(R.string.scanning), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(
                    stringResource(R.string.n_of_m, p.done, p.total), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinearProgressIndicator(
                progress = { p.done.toFloat() / p.total }, color = Oak.gold, trackColor = MaterialTheme.colorScheme.outlineVariant,
                drawStopIndicator = {}, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            )
            if (p.current.isNotEmpty()) Text(
                p.current, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Umschalter Raster / Regal in der Kopfzeile. */
@Composable
private fun ViewToggle(shelf: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp)) {
        listOf(false to Icons.Default.GridView, true to Icons.Default.ViewWeek).forEach { (value, icon) ->
            Box(
                Modifier.size(40.dp, 36.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (shelf == value) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { onChange(value) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon, stringResource(if (value) R.string.view_shelf else R.string.view_grid), Modifier.size(20.dp),
                    tint = if (shelf == value) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Hinweis auf eine neue Version mit Knopf zum Aktualisieren (nur sichtbar, wenn es eine gibt). */
@Composable
fun UpdateBanner() {
    val ctx = LocalContext.current
    val info by UpdateChecker.available.collectAsStateLifecycle()
    val st by UpdateInstaller.state.collectAsStateLifecycle()
    val i = info ?: return
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = Oak.forest, shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.update_available, i.version), style = MaterialTheme.typography.titleSmall)
                when (val s = st) {
                    is UpdateInstaller.State.Loading -> LinearProgressIndicator(
                        progress = { if (s.total > 0) s.done.toFloat() / s.total else 0f },
                        color = Oak.forest, trackColor = Oak.wood, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                    is UpdateInstaller.State.Failed -> Text(s.message, style = MaterialTheme.typography.bodySmall)
                    else -> Unit
                }
            }
            when (st) {
                is UpdateInstaller.State.Loading -> TextButton(onClick = { UpdateInstaller.cancel() }) {
                    Text(stringResource(R.string.cancel), color = Oak.forest)
                }
                is UpdateInstaller.State.Ready -> TextButton(onClick = { UpdateInstaller.install(ctx) }) {
                    Text(stringResource(R.string.update_install), color = Oak.forest)
                }
                else -> TextButton(onClick = { UpdateInstaller.start(ctx, i) }) {
                    Text(stringResource(R.string.update_now), color = Oak.forest)
                }
            }
        }
    }
}

fun sortLabel(by: SortBy) = when (by) {
    SortBy.TITLE -> R.string.sort_title
    SortBy.AUTHOR -> R.string.sort_author
    SortBy.RECENT -> R.string.sort_recent
    SortBy.ADDED -> R.string.sort_added
    SortBy.LENGTH -> R.string.sort_length
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SortSheet(o: SortOptions, onDismiss: () -> Unit, onChange: (SortOptions) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
            Text(stringResource(R.string.view_and_sort), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
            SectionLabel(stringResource(R.string.view))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                SegmentedButton(selected = !o.shelf, onClick = { onChange(o.copy(shelf = false)) },
                    shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.view_grid)) }
                SegmentedButton(selected = o.shelf, onClick = { onChange(o.copy(shelf = true)) },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.view_shelf)) }
            }
            Text(
                stringResource(R.string.view_shelf_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
            )
            SectionLabel(stringResource(R.string.sort_by_label))
            SortBy.entries.forEach { by ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onChange(o.copy(by = by)) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = o.by == by, onClick = { onChange(o.copy(by = by)) })
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(sortLabel(by)), style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (o.by == by) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(when (by) {
                            SortBy.TITLE -> R.string.sort_hint_az
                            SortBy.AUTHOR -> R.string.sort_hint_author
                            SortBy.LENGTH -> R.string.sort_hint_short
                            else -> R.string.sort_hint_newest
                        }),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (by == SortBy.AUTHOR && o.by == SortBy.AUTHOR || by == SortBy.AUTHOR && o.groupByAuthor) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 48.dp, bottom = 8.dp)) {
                        SegmentedButton(selected = o.lastNameFirst, onClick = { onChange(o.copy(lastNameFirst = true)) },
                            shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.name_last_first), maxLines = 1) }
                        SegmentedButton(selected = !o.lastNameFirst, onClick = { onChange(o.copy(lastNameFirst = false)) },
                            shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.name_first_last), maxLines = 1) }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SwitchLine(stringResource(R.string.sort_reverse), stringResource(R.string.sort_reverse_hint), o.descending) { onChange(o.copy(descending = it)) }
            SwitchLine(stringResource(R.string.group_by_author), stringResource(R.string.group_by_author_hint), o.groupByAuthor) { onChange(o.copy(groupByAuthor = it)) }
        }
    }
}

@Composable
private fun SwitchLine(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun EmptyLibrary(scanning: Boolean, error: String?, nothing: Boolean) {
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        AppLogo(96.dp, alpha = 0.5f)
        Spacer(Modifier.height(16.dp))
        Text(
            when {
                scanning -> stringResource(R.string.scanning)
                error != null -> stringResource(R.string.scan_error, error)
                nothing -> stringResource(R.string.no_books, Settings.folders.joinToString { "/$it" })
                else -> stringResource(R.string.no_match)
            },
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ContinueCard(b: Book, p: BookProgress?, onOpen: () -> Unit, onPlay: () -> Unit) {
    val st = statusOf(b, p)
    val chapterIdx = p?.let { b.chapterAt(it.track, it.posMs) } ?: -1
    Surface(
        color = playerBase().first, contentColor = Oak.onDark, shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            BookCover(b, Modifier.size(92.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (b.chapters.isNotEmpty() && chapterIdx >= 0) {
                    Text(
                        stringResource(R.string.chapter_of, chapterIdx + 1, b.chapters.size),
                        style = MaterialTheme.typography.bodyMedium, color = subOnDark(),
                    )
                }
                if (b.durationMs > 0) Text(
                    stringResource(R.string.remaining, duration(st.remainingMs)),
                    style = MaterialTheme.typography.bodyMedium, color = subOnDark(),
                )
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { st.fraction }, color = Oak.gold, trackColor = Color.White.copy(alpha = 0.2f),
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    drawStopIndicator = {},
                )
            }
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = onPlay, shape = RoundedCornerShape(18.dp), contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Oak.gold, contentColor = Oak.forest),
                modifier = Modifier.size(56.dp),
            ) { Icon(Icons.Default.PlayArrow, stringResource(R.string.play), Modifier.size(30.dp)) }
        }
    }
}

@Composable
private fun BookTile(b: Book, p: BookProgress?, offline: Boolean, lastFirst: Boolean, playing: Boolean, onClick: () -> Unit) {
    val st = statusOf(b, p)
    Column(Modifier.clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.clip(RoundedCornerShape(18.dp))) {
            BookCover(b, Modifier.fillMaxWidth().aspectRatio(1f), offline = offline && !playing)
            if (Library.isNew(b, p)) NewBadge(Modifier.align(Alignment.TopStart).padding(8.dp))
            if (playing) EqualizerBadge(Modifier.align(Alignment.TopEnd).padding(10.dp))
            if (st.finished) HeardSeal(46.dp, Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 12.dp))
            if (st.started || st.finished) CoverProgress(if (st.finished) 1f else st.fraction, Modifier.align(Alignment.BottomCenter))
        }
        Column {
            Text(b.title, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 19.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (b.author.isNotBlank()) Text(
                authorLabel(b.author, lastFirst), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            (if (b.seriesIndex > 0) stringResource(R.string.volume_n, b.seriesIndex) + " · " else "") + when {
                st.finished -> stringResource(R.string.status_finished)
                st.started -> stringResource(R.string.status_started, (st.fraction * 100).toInt())
                b.durationMs > 0 -> stringResource(R.string.status_new_dur, duration(b.durationMs))
                else -> stringResource(R.string.status_new)
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Goldenes „NEU“ auf dem Cover. */
@Composable
fun NewBadge(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.badge_new), color = Oak.forest, fontWeight = FontWeight.Bold, fontSize = 12.sp,
        modifier = modifier.background(Oak.gold, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Details zu einem Buch: abspielen, herunterladen, als gehört markieren. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookSheet(b: Book, onDismiss: () -> Unit, openPlayer: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress by Progress.data.collectAsStateLifecycle()
    val dl by remember(b.id) { Downloads.state(b.id) }.collectAsState(null)
    val dlChanged by Downloads.changed.collectAsState()
    val offline = remember(b, dlChanged, dl) { Downloads.isOffline(b) }
    val st = statusOf(b, progress.books[b.id])
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BookCover(b, Modifier.size(96.dp), offline = offline)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(b.title, style = MaterialTheme.typography.titleLarge)
                    if (b.author.isNotEmpty()) Text(b.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        listOfNotNull(
                            if (b.durationMs > 0) duration(b.durationMs) else null,
                            bytes(b.sizeBytes),
                            if (b.tracks.size > 1) stringResource(R.string.n_files, b.tracks.size) else null,
                            if (b.chapters.isNotEmpty()) stringResource(R.string.n_chapters, b.chapters.size) else null,
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(
                onClick = { scope.launch { PlayerConn.play(ctx, b); onDismiss(); openPlayer() } },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface),
            ) {
                Icon(Icons.Default.PlayArrow, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (st.started && !st.finished) R.string.resume else R.string.play))
            }
            when {
                dl?.running == true -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.downloading_pct, (dl!!.progress * 100).toInt()), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { dl!!.progress }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { Downloads.cancel(b.id) }) { Text(stringResource(R.string.cancel_download)) }
                }
                offline -> OutlinedButton(onClick = { Downloads.delete(b.id) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.delete_download, bytes(b.sizeBytes)))
                }
                else -> OutlinedButton(onClick = { Downloads.start(b.id) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Download, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.download, bytes(b.sizeBytes)))
                }
            }
            dl?.error?.let { Text(stringResource(R.string.download_failed, it), color = MaterialTheme.colorScheme.error) }
            TextButton(onClick = { Progress.markFinished(b.id, !st.finished); scope.launch { Progress.sync() } }) {
                Text(stringResource(if (st.finished) R.string.mark_unfinished else R.string.mark_finished))
            }
        }
    }
}
