package com.jondude1.birdnetgo.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.jondude1.birdnetgo.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tag: String,
    val build: Int,
    val name: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val sizeBytes: Long,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedAtMs: Long) : UpdateState
    data class Available(val info: ReleaseInfo) : UpdateState

    /** [progress] is 0..1, or -1 when the server did not say how big the file is. */
    data class Downloading(val info: ReleaseInfo, val progress: Float) : UpdateState

    /** Downloaded; waiting for the user to allow installs from this app. */
    data class Ready(val info: ReleaseInfo) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * Self-updater: asks the public GitHub repo for its latest release, downloads the APK and hands it to the
 * system installer. No login needed, which is why the repository has to be public.
 */
object Updater {
    const val OWNER = "Jondude1"
    const val REPO = "BirdNET-Go-Android"
    private const val QUIET_INTERVAL_MS = 30 * 60 * 1000L

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state

    @Volatile private var lastCheckMs = 0L
    @Volatile private var pending: ReleaseInfo? = null

    /** "v1.0.17" -> 17. The trailing number is the CI run number, which is also the app's versionCode. */
    fun parseBuild(tag: String): Int? = Regex("(\\d+)\\D*$").find(tag)?.groupValues?.get(1)?.toIntOrNull()

    /** @param force false = quiet background check, skipped if one ran in the last 30 minutes. */
    suspend fun check(force: Boolean) {
        val now = System.currentTimeMillis()
        val busy = _state.value
        if (busy is UpdateState.Checking || busy is UpdateState.Downloading) return
        if (!force && now - lastCheckMs < QUIET_INTERVAL_MS) return
        lastCheckMs = now
        if (force) _state.value = UpdateState.Checking
        try {
            val info = withContext(Dispatchers.IO) { fetchLatest() }
            _state.value = when {
                info == null -> UpdateState.UpToDate(now)
                info.build > BuildConfig.VERSION_CODE -> UpdateState.Available(info)
                else -> UpdateState.UpToDate(now)
            }
        } catch (t: Throwable) {
            _state.value = if (force) UpdateState.Failed(t.message ?: "Update check failed") else UpdateState.Idle
        }
    }

    fun dismiss() {
        if (_state.value is UpdateState.Available) _state.value = UpdateState.Idle
    }

    suspend fun downloadAndInstall(context: Context, info: ReleaseInfo) {
        try {
            _state.value = UpdateState.Downloading(info, 0f)
            val file = withContext(Dispatchers.IO) { download(context, info) }
            pending = info
            install(context, file, info)
        } catch (t: Throwable) {
            _state.value = UpdateState.Failed(t.message ?: "Download failed")
        }
    }

    /** Called again after the user granted "install unknown apps". */
    fun installPending(context: Context) {
        val info = pending ?: return
        val file = File(updatesDir(context), info.apkName)
        if (file.isFile) install(context, file, info)
    }

    private fun install(context: Context, file: File, info: ReleaseInfo) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.Ready(info)
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        _state.value = UpdateState.Ready(info)
    }

    // ------------------------------------------------------------------ network

    private fun fetchLatest(): ReleaseInfo? {
        val c = URL("https://api.github.com/repos/$OWNER/$REPO/releases/latest").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "BirdNETGoAndroid/${BuildConfig.VERSION_NAME}")
        try {
            when (c.responseCode) {
                200 -> Unit
                404 -> throw IOException("No release found. The GitHub repo must be public and have a release.")
                else -> throw IOException("GitHub answered HTTP ${c.responseCode}")
            }
            val json = JSONObject(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
            val tag = json.optString("tag_name")
            val build = parseBuild(tag) ?: return null
            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                    return ReleaseInfo(
                        tag = tag,
                        build = build,
                        name = json.optString("name").ifBlank { tag },
                        notes = json.optString("body"),
                        apkUrl = a.getString("browser_download_url"),
                        apkName = a.getString("name"),
                        sizeBytes = a.optLong("size", -1),
                    )
                }
            }
            return null
        } finally {
            c.disconnect()
        }
    }

    private fun updatesDir(context: Context) = File(context.cacheDir, "updates").apply { mkdirs() }

    private fun download(context: Context, info: ReleaseInfo): File {
        val dir = updatesDir(context)
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, info.apkName)
        val tmp = File(dir, info.apkName + ".part")

        // GitHub redirects release downloads to a CDN on another host, so follow redirects by hand.
        var url = URL(info.apkUrl)
        var conn: HttpURLConnection? = null
        for (hop in 0..8) {
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "BirdNETGoAndroid/${BuildConfig.VERSION_NAME}")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without a location")
                c.disconnect()
                url = URL(url, loc)
                continue
            }
            if (code != 200) {
                c.disconnect()
                throw IOException("Download failed: HTTP $code")
            }
            conn = c
            break
        }
        val c = conn ?: throw IOException("Too many redirects")
        try {
            val total = c.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes
            var done = 0L
            var lastReport = 0L
            c.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport > 200) {
                            lastReport = now
                            _state.value = UpdateState.Downloading(info, if (total > 0) done.toFloat() / total else -1f)
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("Download was cut off ($done of $total bytes)")
        } finally {
            c.disconnect()
        }
        if (!tmp.renameTo(target)) throw IOException("Could not save the update")
        return target
    }
}
