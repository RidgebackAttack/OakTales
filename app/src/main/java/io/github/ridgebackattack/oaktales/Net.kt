package io.github.ridgebackattack.oaktales

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

const val USER_AGENT = "OakTales (Android)"

/** Pfad-Segmente URL-kodieren, Schrägstriche bleiben erhalten. */
fun encodePath(path: String): String = path.split("/").filter { it.isNotEmpty() }.joinToString("/") { Uri.encode(it) }

fun httpMessage(code: Int): String = when (code) {
    401 -> "Anmeldung abgelehnt (401)"
    403 -> "Kein Zugriff (403)"
    404 -> "Nicht gefunden (404)"
    429 -> "Zu viele Anfragen (429)"
    in 500..599 -> "Serverfehler ($code)"
    else -> "HTTP $code"
}

object Http {
    /**
     * Ein gemeinsamer Client. Die Anmeldung für die eigene Nextcloud wird nur für Anfragen an genau diesen
     * Server angehängt – so bekommt kein anderer Server das App-Passwort zu sehen.
     */
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request()
                val b = req.newBuilder().header("User-Agent", USER_AGENT)
                val acc = Settings.account
                if (acc != null && req.header("Authorization") == null && sameServer(req.url.toString(), acc.server)) {
                    b.header("Authorization", Credentials.basic(acc.user, acc.password))
                }
                chain.proceed(b.build())
            }
            .build()
    }

    private fun sameServer(url: String, server: String): Boolean = runCatching {
        val a = URI(url)
        val b = URI(server)
        a.scheme == b.scheme && a.host.equals(b.host, ignoreCase = true) && a.port == b.port
    }.getOrDefault(false)
}

object Nextcloud {
    fun normalizeServer(raw: String): String {
        var s = raw.trim().trimEnd('/')
        if (s.isNotEmpty() && !s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        return s
    }

    suspend fun isNextcloud(server: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            Http.client.newCall(Request.Builder().url("$server/status.php").build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching false
                val o = Json.parseToJsonElement(r.body.string()).jsonObject
                o["installed"]?.jsonPrimitive?.booleanOrNull == true
            }
        }.getOrDefault(false)
    }

    fun davRoot(server: String, user: String) = "$server/remote.php/dav/files/${Uri.encode(user)}"

    data class LoginStart(val loginUrl: String, val token: String, val endpoint: String)
    data class LoginResult(val server: String, val loginName: String, val appPassword: String)

    /** Nextcloud Login Flow v2: liefert die Anmeldeseite für den Browser und die Daten zum Abfragen. */
    suspend fun startLogin(server: String): LoginStart = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$server/index.php/login/v2").post(FormBody.Builder().build()).build()
        Http.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException(httpMessage(r.code))
            val o = Json.parseToJsonElement(r.body.string()).jsonObject
            val poll = o["poll"]!!.jsonObject
            LoginStart(
                loginUrl = o["login"]!!.jsonPrimitive.content,
                token = poll["token"]!!.jsonPrimitive.content,
                endpoint = poll["endpoint"]!!.jsonPrimitive.content,
            )
        }
    }

    /** Fragt ab, ob die Anmeldung im Browser abgeschlossen ist (sonst null). */
    suspend fun poll(start: LoginStart): LoginResult? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(start.endpoint)
                .post(FormBody.Builder().add("token", start.token).build()).build()
            Http.client.newCall(req).execute().use { r ->
                if (r.code != 200) return@runCatching null
                val o = Json.parseToJsonElement(r.body.string()).jsonObject
                LoginResult(
                    server = o["server"]?.jsonPrimitive?.content ?: "",
                    loginName = o["loginName"]!!.jsonPrimitive.content,
                    appPassword = o["appPassword"]!!.jsonPrimitive.content,
                )
            }
        }.getOrNull()
    }
}

/** Ein Eintrag aus einem WebDAV-Ordner. [path] ist relativ zum WebDAV-Stamm des Benutzers. */
data class DavEntry(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val etag: String,
)

/** WebDAV-Zugriff auf die Dateien des angemeldeten Benutzers. */
class WebDav(private val root: String) {
    private val client = Http.client
    private val rootPath = URI(root).rawPath.trimEnd('/')

    fun url(path: String): String = if (path.isEmpty()) "$root/" else "$root/${encodePath(path)}"

    private fun req(path: String) = Request.Builder().url(url(path)).header("Accept-Encoding", "identity")

    /** Inhalt eines Ordners (ohne den Ordner selbst). Fehlender Ordner = Fehler. */
    fun list(path: String): List<DavEntry> {
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:getetag/></d:prop></d:propfind>"""
        val r = client.newCall(
            Request.Builder().url(url(path).trimEnd('/') + "/").header("Depth", "1")
                .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType())).build()
        ).execute()
        val xml = r.use {
            if (!it.isSuccessful) throw IOException(httpMessage(it.code))
            it.body.string()
        }
        return parsePropfind(xml).filter { it.path.trim('/') != path.trim('/') }
    }

    private fun parsePropfind(xml: String): List<DavEntry> {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(xml.reader())
        }
        val out = mutableListOf<DavEntry>()
        var href = ""
        var size = 0L
        var isDir = false
        var modified = 0L
        var etag = ""
        var tag = ""
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    when (parser.name) {
                        "response" -> { href = ""; size = 0; isDir = false; modified = 0; etag = "" }
                        "collection" -> isDir = true
                    }
                }
                XmlPullParser.TEXT -> when (tag) {
                    "href" -> href += parser.text
                    "getcontentlength" -> size = parser.text.trim().toLongOrNull() ?: size
                    "getlastmodified" -> modified = runCatching { fmt.parse(parser.text.trim())?.time }.getOrNull() ?: modified
                    "getetag" -> etag += parser.text.trim().trim('"')
                }
                XmlPullParser.END_TAG -> {
                    tag = ""
                    if (parser.name == "response" && href.isNotEmpty()) {
                        val decoded = URLDecoder.decode(href.replace("+", "%2B"), "UTF-8")
                        val rel = decoded.removePrefix(URLDecoder.decode(rootPath.replace("+", "%2B"), "UTF-8")).trim('/')
                        val name = rel.substringAfterLast('/')
                        if (!name.startsWith(".") || rel.isEmpty()) out += DavEntry(rel, name, isDir, size, modified, etag)
                    }
                }
            }
        }
        return out
    }

    /** Liest Bytes [from]..[to] (einschließlich). Server ohne Range-Unterstützung liefern ab Anfang. */
    fun range(path: String, from: Long, to: Long): ByteArray {
        client.newCall(req(path).header("Range", "bytes=$from-$to").build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException(httpMessage(r.code))
            val src = r.body.source()
            val want = to - from + 1
            if (r.code == 200 && from > 0) src.skip(from)
            val buf = okio.Buffer()
            while (buf.size < want && src.read(buf, minOf(65536L, want - buf.size)) != -1L) Unit
            return buf.readByteArray()
        }
    }

    fun get(path: String): ByteArray? = client.newCall(req(path).build()).execute().use { r ->
        when {
            r.code == 404 -> null
            !r.isSuccessful -> throw IOException(httpMessage(r.code))
            else -> r.body.bytes()
        }
    }

    fun open(path: String, from: Long = 0): Response {
        val b = req(path)
        if (from > 0) b.header("Range", "bytes=$from-")
        return client.newCall(b.build()).execute()
    }

    fun put(path: String, data: ByteArray, type: String = "application/json") {
        client.newCall(req(path).put(data.toRequestBody(type.toMediaType())).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException(httpMessage(r.code))
        }
    }

    /** Große Datei hochladen, ohne sie in den Speicher zu laden. [onProgress]: bisher gesendete Bytes. */
    fun putFile(path: String, file: java.io.File, onProgress: (Long) -> Unit) {
        val body = object : okhttp3.RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = file.length()
            override fun writeTo(sink: okio.BufferedSink) {
                file.inputStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        sink.write(buf, 0, n)
                        sent += n
                        onProgress(sent)
                    }
                }
            }
        }
        client.newCall(req(path).put(body).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException(httpMessage(r.code))
        }
    }

    /** Ordner samt allen fehlenden Elternordnern anlegen. */
    fun mkdirs(path: String) {
        val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
        for (i in parts.indices) mkdir(parts.take(i + 1).joinToString("/"))
    }

    /** Legt einen Ordner an; „existiert schon“ (405) ist in Ordnung. */
    fun mkdir(path: String) {
        client.newCall(req(path).method("MKCOL", null).build()).execute().use { r ->
            if (r.code != 405 && !r.isSuccessful) throw IOException(httpMessage(r.code))
        }
    }
}

/**
 * Ab Android 17 brauchen Apps eine Erlaubnis, um Geräte im eigenen Netzwerk zu erreichen – etwa eine
 * Nextcloud zu Hause, deren Name auf eine 192.168…-Adresse zeigt. Gefragt wird nur in diesem Fall.
 */
object LocalNet {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    fun granted(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 37 || ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    suspend fun isLocal(url: String): Boolean = withContext(Dispatchers.IO) {
        val host = runCatching { URI(if ("://" in url) url else "https://$url").host }.getOrNull()
            ?: return@withContext false
        runCatching { InetAddress.getAllByName(host).any { isLocalAddress(it) } }.getOrDefault(false)
    }

    private fun isLocalAddress(a: InetAddress): Boolean =
        a.isSiteLocalAddress || a.isLinkLocalAddress ||
            (a is Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc)

    suspend fun missing(ctx: Context, url: String): Boolean = !granted(ctx) && isLocal(url)
}

/**
 * Das App-Passwort wird mit einem Schlüssel aus dem Android-Schlüsselspeicher verschlüsselt abgelegt.
 * Der Schlüssel verlässt das Gerät nie.
 */
object Secrets {
    private const val ALIAS = "oaktales_secrets"
    private const val PREFIX = "ks1:"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun seal(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            PREFIX + Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
        }.getOrElse {
            Log.e("OakTales", "Schlüsselspeicher nicht verfügbar", it)
            plain
        }
    }

    fun open(stored: String): String {
        if (!stored.startsWith(PREFIX)) return stored
        return runCatching {
            val all = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
            String(c.doFinal(all, 12, all.size - 12))
        }.getOrElse {
            Log.e("OakTales", "Gespeichertes Passwort nicht lesbar", it)
            ""
        }
    }
}
