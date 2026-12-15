package io.github.ridgebackattack.oaktales

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Alle Bücher eines Autors bzw. einer Reihe in Band-Reihenfolge, mit Stand und „Weiter mit Band …“. */
@Composable
fun SeriesScreen(author: String, onBack: () -> Unit, openPlayer: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by Library.books.collectAsStateLifecycle()
    val progress by Progress.data.collectAsStateLifecycle()
    val books = remember(all, author) { Library.byAuthor(author) }
    var sheet by remember { mutableStateOf<Book?>(null) }
    val states = books.map { statusOf(it, progress.books[it.id]) }
    val total = books.sumOf { it.durationMs }
    val remaining = states.sumOf { it.remainingMs }
    val finished = states.count { it.finished }
    // Weiter mit: das angefangene Buch, sonst der erste noch nicht gehörte Band
    val next = books.indices.firstOrNull { states[it].started && !states[it].finished }
        ?: books.indices.firstOrNull { !states[it].finished }

    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 0.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                Text(author, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                Text(
                    listOfNotNull(
                        pluralStringResource(R.plurals.n_books, books.size, books.size),
                        stringResource(R.string.n_finished, finished),
                        if (total > 0) stringResource(R.string.remaining, duration(remaining)) else null,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinearProgressIndicator(
                    progress = { if (total > 0) (1f - remaining.toFloat() / total).coerceIn(0f, 1f) else 0f },
                    color = Oak.gold, trackColor = MaterialTheme.colorScheme.surfaceVariant, drawStopIndicator = {},
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                )
                next?.let { i ->
                    val b = books[i]
                    Button(
                        onClick = { scope.launch { PlayerConn.play(ctx, b); openPlayer() } },
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface),
                    ) {
                        Icon(Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (b.seriesIndex > 0) stringResource(R.string.continue_with_volume, b.seriesIndex, b.title)
                            else stringResource(R.string.continue_with, b.title),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        items(books.size, key = { books[it].id }) { i ->
            val b = books[i]
            val st = states[i]
            Row(
                Modifier.fillMaxWidth().heightIn(min = 76.dp).clickable { sheet = b }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookCover(b, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    if (b.seriesIndex > 0) Text(
                        stringResource(R.string.volume_n, b.seriesIndex), style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        when {
                            st.finished -> stringResource(R.string.status_finished)
                            st.started -> stringResource(R.string.status_running, (st.fraction * 100).toInt())
                            b.durationMs > 0 -> stringResource(R.string.status_new_dur, duration(b.durationMs))
                            else -> stringResource(R.string.status_new)
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when {
                    st.finished -> Box(
                        Modifier.size(28.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Default.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                    st.started -> Text(
                        stringResource(R.string.badge_running), color = Oak.forest, fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.background(Oak.gold, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                    Library.isNew(b, progress.books[b.id]) -> NewBadge()
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
    sheet?.let { BookSheet(it, onDismiss = { sheet = null }, openPlayer = openPlayer) }
}
