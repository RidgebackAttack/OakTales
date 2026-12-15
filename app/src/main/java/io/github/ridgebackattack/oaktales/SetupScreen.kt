package io.github.ridgebackattack.oaktales

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI

/** Erster Start: bei Nextcloud anmelden, dann den Hörbuch-Ordner wählen. */
@Composable
fun SetupScreen(onDone: () -> Unit) {
    val account by Settings.accountFlow.collectAsStateLifecycle()
    if (account == null) LoginScreen()
    else FolderPickerScreen(
        initial = Settings.folder,
        onBack = { Settings.logout() },
        onPick = {
            Settings.setFolder(it)
            Settings.markFolderChosen()
            Library.clear()
            App.scope.launch { Library.scan(); Progress.sync(force = true) }
            onDone()
        },
    )
}

@Composable
private fun LoginScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val lanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    val msgNoNc = stringResource(R.string.no_nextcloud)
    val msgBrowser = stringResource(R.string.login_browser)
    val msgExpired = stringResource(R.string.login_expired)
    val msgFailed = stringResource(R.string.login_failed)

    fun login() {
        job?.cancel()
        job = scope.launch {
            busy = true
            info = null
            try {
                val srv = Nextcloud.normalizeServer(server)
                if (LocalNet.missing(ctx, srv)) lanLauncher.launch(LocalNet.PERMISSION)
                if (!Nextcloud.isNextcloud(srv)) { info = msgNoNc; return@launch }
                val start = Nextcloud.startLogin(srv)
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(start.loginUrl)))
                info = msgBrowser
                repeat(600) {
                    delay(2000)
                    val r = Nextcloud.poll(start)
                    if (r != null) {
                        val base = r.server.ifEmpty { srv }.trimEnd('/')
                        Settings.setAccount(Account(base, r.loginName, r.appPassword, Nextcloud.davRoot(base, r.loginName)))
                        return@launch
                    }
                }
                info = msgExpired
            } catch (e: Exception) {
                info = msgFailed + " " + (e.message ?: "")
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)
            .statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OakLogo(120.dp, net = Oak.net)
        Text("OakTales", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onSurface)
        Text(
            stringResource(R.string.tagline), style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(32.dp))
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.connect_nextcloud), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    server, { server = it.trim() }, singleLine = true,
                    label = { Text(stringResource(R.string.server_address)) },
                    placeholder = { Text("cloud.example.org") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { login() }, enabled = server.isNotBlank() && !busy,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.size(12.dp))
                        Text(stringResource(R.string.login_waiting))
                    } else {
                        Text(stringResource(R.string.login_browser_button))
                        Spacer(Modifier.size(8.dp))
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(20.dp))
                    }
                }
                info?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary) }
                Text(
                    stringResource(R.string.login_explain), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = { manual = true }) { Text(stringResource(R.string.manual_webdav)) }
    }
    if (manual) ManualDialog(onDismiss = { manual = false })
}

@Composable
private fun ManualDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manual_webdav)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.manual_explain), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(url, { url = it.trim() }, label = { Text(stringResource(R.string.webdav_url)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(user, { user = it }, label = { Text(stringResource(R.string.user)) }, singleLine = true)
                OutlinedTextField(pass, { pass = it }, label = { Text(stringResource(R.string.password)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && url.isNotBlank() && user.isNotBlank(), onClick = {
                scope.launch {
                    busy = true
                    error = null
                    val dav = Nextcloud.normalizeServer(url).trimEnd('/')
                    val server = runCatching { URI(dav).let { u -> "${u.scheme}://${u.authority}" } }.getOrDefault(dav)
                    val acc = Account(server, user.trim(), pass, dav)
                    val old = Settings.account
                    Settings.setAccount(acc)
                    val ok = withContext(Dispatchers.IO) { runCatching { WebDav(dav).list("") } }
                    ok.onFailure {
                        Settings.setAccount(old)
                        error = it.message ?: it.javaClass.simpleName
                    }
                    busy = false
                    if (ok.isSuccess) onDismiss()
                }
            }) { Text(stringResource(R.string.connect)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Hörbuch-Ordner wählen (als ganzer Bildschirm, damit auch lange Ordnerlisten gut lesbar sind). */
@Composable
fun FolderPickerScreen(initial: String, onBack: () -> Unit, onPick: (String) -> Unit) {
    var path by remember { mutableStateOf(initial.trim('/')) }
    var entries by remember { mutableStateOf<List<DavEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(path) {
        loading = true
        error = null
        withContext(Dispatchers.IO) { runCatching { Settings.webDav()!!.list(path) } }
            .onSuccess { entries = it }
            .onFailure { entries = emptyList(); error = it.message ?: it.javaClass.simpleName }
        loading = false
    }
    val folders = entries.filter { it.isDir }.sortedWith(compareBy<DavEntry, String>(naturalOrder) { it.name })
    val audioCount = entries.count { !it.isDir && it.name.ext() in setOf("mp3", "m4a", "m4b", "ogg", "opus", "flac", "aac") }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (path.isEmpty()) onBack() else path = path.substringBeforeLast('/', "") }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.choose_folder), style = MaterialTheme.typography.titleLarge)
                Text("/$path", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Text(
            stringResource(R.string.choose_folder_explain), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
                else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                    if (folders.isEmpty()) item {
                        Text(stringResource(R.string.no_subfolders), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(folders, key = { it.path }) { f ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).clip18().clickable { path = f.path }.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.size(16.dp))
                            Text(f.name, style = MaterialTheme.typography.bodyLarge)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (audioCount > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Headphones, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.audio_here, audioCount), style = MaterialTheme.typography.bodyMedium)
                }
                Button(
                    onClick = { onPick(path) }, enabled = !loading && error == null,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface),
                ) { Text(stringResource(R.string.use_this_folder)) }
            }
        }
    }
}
