package io.github.ridgebackattack.oaktales

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.work.WorkManager
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(addFolder: () -> Unit, onLogout: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val account by Settings.accountFlow.collectAsStateLifecycle()
    val folders by Settings.foldersFlow.collectAsStateLifecycle()
    val scanning by Library.scanning.collectAsStateLifecycle()
    val syncError by Progress.syncError.collectAsStateLifecycle()
    val dlChanged by Downloads.changed.collectAsState()
    val used = remember(dlChanged) { Downloads.usedBytes() }
    var back by remember { mutableIntStateOf(Settings.skipBackSec) }
    var fwd by remember { mutableIntStateOf(Settings.skipForwardSec) }
    var resume by remember { mutableIntStateOf(Settings.rewindOnResumeSec) }
    val offLabel = stringResource(R.string.off)
    val autoLabel = stringResource(R.string.auto)
    var online by remember { mutableStateOf(Settings.onlineCovers) }
    var saveCovers by remember { mutableStateOf(Settings.saveCoversToCloud) }
    var notifyNew by remember { mutableStateOf(Settings.notifyNew) }
    var autoDl by remember { mutableStateOf(Settings.autoDownload) }
    var dlNext by remember { mutableStateOf(Settings.downloadNext) }
    var wifiOnly by remember { mutableStateOf(Settings.wifiOnly) }
    var removeDays by remember { mutableIntStateOf(Settings.removeFinishedDays) }
    var autoNext by remember { mutableStateOf(Settings.autoNext) }
    val neverLabel = stringResource(R.string.never)
    val afterDays = stringResource(R.string.after_days)
    var updates by remember { mutableStateOf(UpdateChecker.enabled(ctx)) }
    val available by UpdateChecker.available.collectAsStateLifecycle()
    val checking by UpdateChecker.checking.collectAsStateLifecycle()
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineSmall)

        SectionLabel(stringResource(R.string.set_look), Modifier.padding(top = 8.dp))
        Card {
            val theme by Settings.themeFlow.collectAsStateLifecycle()
            Text(stringResource(R.string.theme), style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(
                    Settings.THEME_AUTO to R.string.theme_auto, Settings.THEME_DAY to R.string.theme_day,
                    Settings.THEME_NIGHT to R.string.theme_night,
                ).forEachIndexed { i, (v, label) ->
                    SegmentedButton(
                        selected = theme == v, onClick = { Settings.theme = v },
                        shape = SegmentedButtonDefaults.itemShape(i, 3),
                    ) { Text(stringResource(label), maxLines = 1) }
                }
            }
            Text(stringResource(R.string.theme_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionLabel(stringResource(R.string.set_account), Modifier.padding(top = 8.dp))
        Card {
            Text(account?.user ?: "", style = MaterialTheme.typography.titleMedium)
            Text(account?.server ?: "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            syncError?.let { Text(stringResource(R.string.sync_error, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            TextButton(onClick = { confirmLogout = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Text(stringResource(R.string.logout))
            }
        }

        SectionLabel(stringResource(R.string.set_library), Modifier.padding(top = 8.dp))
        Card {
            Text(stringResource(R.string.audiobook_folders), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            folders.forEach { f ->
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("/$f", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (folders.size > 1) IconButton(onClick = {
                        Settings.removeFolder(f)
                        scope.launch { Library.scan() }
                    }) { Icon(Icons.Default.Close, stringResource(R.string.remove_folder)) }
                }
            }
            TextButton(onClick = addFolder, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.add_folder))
            }
            TextButton(
                onClick = { scope.launch { Library.scan() } }, enabled = !scanning,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
            ) { Text(stringResource(if (scanning) R.string.scanning else R.string.rescan)) }
            SwitchRow(stringResource(R.string.online_covers), stringResource(R.string.online_covers_explain), online) {
                online = it; Settings.onlineCovers = it
            }
            if (online) SwitchRow(stringResource(R.string.save_covers), stringResource(R.string.save_covers_explain), saveCovers) {
                saveCovers = it; Settings.saveCoversToCloud = it
            }
            SwitchRow(stringResource(R.string.notify_new), stringResource(R.string.notify_new_explain), notifyNew) {
                notifyNew = it; Settings.notifyNew = it; ScanWorker.schedule(ctx)
            }
        }

        SectionLabel(stringResource(R.string.set_stock), Modifier.padding(top = 8.dp))
        Card {
            SwitchRow(stringResource(R.string.auto_download), stringResource(R.string.auto_download_explain), autoDl) {
                autoDl = it; Settings.autoDownload = it
            }
            SwitchRow(stringResource(R.string.download_next), stringResource(R.string.download_next_explain), dlNext) {
                dlNext = it; Settings.downloadNext = it
            }
            SwitchRow(stringResource(R.string.wifi_only), stringResource(R.string.wifi_only_explain), wifiOnly) {
                wifiOnly = it; Settings.wifiOnly = it
            }
            Text(stringResource(R.string.remove_finished), style = MaterialTheme.typography.labelLarge)
            Choices(listOf(0, 7, 30), removeDays, { if (it == 0) neverLabel else afterDays.format(it) }) {
                removeDays = it; Settings.removeFinishedDays = it
                Stock.cleanup()
            }
        }

        SectionLabel(stringResource(R.string.set_book_end), Modifier.padding(top = 8.dp))
        Card {
            SwitchRow(stringResource(R.string.auto_next), stringResource(R.string.auto_next_explain), autoNext) {
                autoNext = it; Settings.autoNext = it
            }
        }

        SectionLabel(stringResource(R.string.set_playback), Modifier.padding(top = 8.dp))
        Card {
            Text(stringResource(R.string.skip_back_setting), style = MaterialTheme.typography.labelLarge)
            Choices(listOf(10, 15, 30, 60), back, { "$it s" }) { back = it; Settings.skipBackSec = it }
            Text(stringResource(R.string.skip_forward_setting), style = MaterialTheme.typography.labelLarge)
            Choices(listOf(10, 15, 30, 60), fwd, { "$it s" }) { fwd = it; Settings.skipForwardSec = it }
            Text(stringResource(R.string.rewind_on_resume), style = MaterialTheme.typography.labelLarge)
            Choices(listOf(Settings.AUTO_REWIND, 0, 3, 5, 10), resume, {
                when (it) { Settings.AUTO_REWIND -> autoLabel; 0 -> offLabel; else -> "$it s" }
            }) {
                resume = it; Settings.rewindOnResumeSec = it
            }
            Text(stringResource(R.string.buttons_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionLabel(stringResource(R.string.set_storage), Modifier.padding(top = 8.dp))
        Card {
            Text(stringResource(R.string.storage_used, bytes(used), bytes(Downloads.freeBytes())), style = MaterialTheme.typography.bodyMedium)
            if (used > 0) TextButton(onClick = { confirmDelete = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Text(stringResource(R.string.delete_all_downloads))
            }
        }

        SectionLabel(stringResource(R.string.set_updates), Modifier.padding(top = 8.dp))
        Card {
            SwitchRow(stringResource(R.string.update_auto), stringResource(R.string.update_auto_explain), updates) {
                updates = it; UpdateChecker.setEnabled(ctx, it)
            }
            Text(
                when {
                    checking -> stringResource(R.string.update_checking)
                    available != null -> stringResource(R.string.update_available, available!!.version)
                    else -> stringResource(R.string.update_none, BuildConfig.VERSION_NAME)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Row {
                TextButton(onClick = { scope.launch { UpdateChecker.check(ctx, force = true) } }, enabled = !checking,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(stringResource(R.string.update_check_now)) }
                if (available != null) {
                    Spacer(Modifier.size(16.dp))
                    TextButton(onClick = { UpdateInstaller.start(ctx, available!!) },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(stringResource(R.string.update_now)) }
                }
            }
        }

        SectionLabel(stringResource(R.string.set_about), Modifier.padding(top = 8.dp))
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppLogo(40.dp)
                Spacer(Modifier.size(12.dp))
                Column {
                    Text("OakTales ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.license_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (confirmLogout) AlertDialog(
        onDismissRequest = { confirmLogout = false },
        title = { Text(stringResource(R.string.logout)) },
        text = { Text(stringResource(R.string.logout_explain)) },
        confirmButton = {
            TextButton(onClick = {
                confirmLogout = false
                WorkManager.getInstance(ctx).cancelAllWorkByTag("download")
                PlayerConn.sleep(0)
                Settings.logout()
                Library.clear()
                Progress.clear()
                onLogout()
            }) { Text(stringResource(R.string.logout)) }
        },
        dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.delete_all_downloads)) },
        text = { Text(stringResource(R.string.delete_all_explain)) },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                Downloads.deleteAll()
            }) { Text(stringResource(R.string.delete)) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun SwitchRow(title: String, explain: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(explain, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.size(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(values: List<Int>, selected: Int, label: (Int) -> String, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { v -> FilterChip(selected = v == selected, onClick = { onPick(v) }, label = { Text(label(v)) }) }
    }
}
