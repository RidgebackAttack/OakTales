package io.github.ridgebackattack.oaktales

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * „Teilen → OakTales“: Hörbuch-Dateien aus einer anderen App in den Hörbuch-Ordner der Nextcloud legen.
 * Die Dateien werden erst in den App-Speicher kopiert (die Freigabe der anderen App gilt nur kurz)
 * und dann im Hintergrund hochgeladen – das Fenster kann sofort zu.
 */
class ShareActivity : ComponentActivity() {
    private data class Shared(val uri: Uri, val name: String, val size: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        val files = uris.map { u ->
            var name = u.lastPathSegment?.substringAfterLast('/') ?: "audio"
            var size = 0L
            runCatching {
                contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.let { name = it }
                        size = c.getLong(1)
                    }
                }
            }
            Shared(u, name, size)
        }
        // Vorschlag für den Unterordner: Autor aus dem ID3-Tag der ersten MP3
        val artist = files.firstOrNull { it.name.ext() == "mp3" }?.let { f ->
            runCatching {
                contentResolver.openInputStream(f.uri)?.use { input ->
                    val head = input.readNBytesCompat(256 * 1024)
                    Id3.parse(head, f.size).artist
                }
            }.getOrNull()
        } ?: ""
        setContent {
            OakTheme {
                if (Settings.account == null || files.isEmpty()) {
                    LaunchedEffect(Unit) { finish() }
                } else ShareSheet(files, artist)
            }
        }
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val buf = ByteArray(max)
        var n = 0
        while (n < max) {
            val r = read(buf, n, max - n)
            if (r < 0) break
            n += r
        }
        return buf.copyOf(n)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ShareSheet(files: List<Shared>, artist: String) {
        val scope = rememberCoroutineScope()
        val folders = Settings.folders
        var folder by remember { mutableStateOf(folders.first()) }
        var sub by remember { mutableStateOf(artist) }
        var copied by remember { mutableStateOf(-1f) }
        val target = listOf(folder, sub.trim().trim('/')).filter { it.isNotEmpty() }.joinToString("/")
        ModalBottomSheet(onDismissRequest = { finish() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.share_title), style = MaterialTheme.typography.titleLarge)
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        files.take(5).forEach { f ->
                            Row {
                                Text(f.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                if (f.size > 0) {
                                    Spacer(Modifier.width(12.dp))
                                    Text(bytes(f.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (files.size > 5) Text(stringResource(R.string.share_more, files.size - 5), style = MaterialTheme.typography.bodySmall)
                    }
                }
                SectionLabel(stringResource(R.string.audiobook_folder))
                if (folders.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    folders.forEach { f -> FilterChip(selected = f == folder, onClick = { folder = f }, label = { Text("/$f") }) }
                } else Text("/$folder", style = MaterialTheme.typography.bodyLarge)
                OutlinedTextField(
                    sub, { sub = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.share_subfolder)) },
                )
                Text(
                    stringResource(R.string.share_target, "/$target/"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (copied >= 0) LinearProgressIndicator(progress = { copied }, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        copied = 0f
                        scope.launch {
                            val staged = withContext(Dispatchers.IO) { stage(files) { copied = it } }
                            Uploads.start(this@ShareActivity, staged, target)
                            finish()
                        }
                    },
                    enabled = copied < 0,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface),
                ) {
                    Icon(Icons.Default.CloudUpload, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.share_upload))
                }
            }
        }
    }

    /** In den App-Speicher kopieren; gibt die kopierten Dateien zurück. */
    private fun stage(files: List<Shared>, onProgress: (Float) -> Unit): List<File> {
        val dir = File(cacheDir, "upload/" + System.currentTimeMillis()).apply { mkdirs() }
        val total = files.sumOf { it.size }.coerceAtLeast(1)
        var done = 0L
        return files.mapNotNull { f ->
            val out = File(dir, f.name.replace('/', '_'))
            runCatching {
                contentResolver.openInputStream(f.uri)?.use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            done += n
                            onProgress((done.toFloat() / total).coerceAtMost(1f))
                        }
                    }
                }
                out
            }.getOrNull()
        }
    }
}

object Uploads {
    fun start(ctx: Context, files: List<File>, target: String) {
        if (files.isEmpty()) return
        val req = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(workDataOf("files" to files.map { it.path }.toTypedArray(), "target" to target))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("up-" + files.first().parentFile?.name, ExistingWorkPolicy.KEEP, req)
    }
}

class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val files = inputData.getStringArray("files").orEmpty().map { File(it) }
    private val target = inputData.getString("target") ?: ""

    private fun info(p: Float): ForegroundInfo {
        val n = NotificationCompat.Builder(applicationContext, Downloads.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(applicationContext.getString(R.string.uploading))
            .setContentText("/$target")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(1000, (p * 1000).toInt(), false)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(2999, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(2999, n)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info(0f)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val dav = Settings.webDav() ?: return@withContext Result.failure()
        runCatching { setForeground(info(0f)) }
        val total = files.sumOf { it.length() }.coerceAtLeast(1)
        var before = 0L
        var lastPct = -1
        try {
            dav.mkdirs(target)
            for (f in files.filter { it.exists() }) {
                dav.putFile("$target/${f.name}", f) { sent ->
                    val pct = ((before + sent) * 100 / total).toInt()
                    if (pct != lastPct) { lastPct = pct; runCatching { setForegroundAsync(info(pct / 100f)) } }
                }
                before += f.length()
                f.delete()
            }
            files.firstOrNull()?.parentFile?.delete()
            Library.scan()
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 3) Result.retry() else {
                files.firstOrNull()?.parentFile?.deleteRecursively()
                Result.failure()
            }
        }
    }
}
