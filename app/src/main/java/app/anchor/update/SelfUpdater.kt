package app.anchor.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import app.anchor.BuildConfig
import app.anchor.data.Store
import app.anchor.protection.Policies
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

enum class UpdateResult { UP_TO_DATE, INSTALLING, FAILED, UNAVAILABLE }

/**
 * Installs new releases from GitHub without adb or sideloading, which a locked phone has neither of.
 * Only a device owner may install silently, and Android only accepts an update signed with the same
 * key as the installed app, so nothing but a real Anchor release can get in this way.
 */
object SelfUpdater {
    const val LATEST_URL = "https://api.github.com/repos/bassepeder/anchor/releases/latest"
    private const val DOWNLOAD_PREFIX = "https://github.com/bassepeder/anchor/releases/download/"
    private const val TAG = "Anchor"
    private const val FILE = "anchor-update.apk"
    private const val MAX_APK_BYTES = 200L * 1024 * 1024
    private const val INTERVAL_MS = 12L * 60 * 60_000
    private const val K_CHECKED_AT = "update_checked_at"
    private val VERSION = Regex("^v?(\\d+)\\.(\\d{1,2})\\.(\\d{1,2})$")

    data class Release(val version: String, val apkUrl: String)

    /** Debug builds are signed with another key than the releases, so they could never take one. */
    fun available(ctx: Context) = BuildConfig.STRICT && Policies.isDeviceOwner(ctx)

    fun checkedAt(ctx: Context) = Store.long(ctx, K_CHECKED_AT)

    /** Same numbering as versionCode in the build file: 1.2.3 -> 10203. */
    fun versionCode(version: String): Int? {
        val (major, minor, patch) = VERSION.matchEntire(version.trim())?.destructured ?: return null
        return major.toInt() * 10_000 + minor.toInt() * 100 + patch.toInt()
    }

    fun isNewer(candidate: String, installed: String): Boolean {
        val new = versionCode(candidate) ?: return false
        val old = versionCode(installed) ?: return false
        return new > old
    }

    /** Reads GitHub's "latest release" answer. Null unless it names a version and an APK from this repo. */
    fun parseRelease(json: String): Release? = try {
        val root = JSONObject(json)
        val version = root.getString("tag_name").removePrefix("v")
        val assets = root.getJSONArray("assets")
        val apkUrl = (0 until assets.length())
            .map { assets.getJSONObject(it).getString("browser_download_url") }
            .firstOrNull { it.startsWith(DOWNLOAD_PREFIX) && it.endsWith(".apk") }
        if (versionCode(version) != null && apkUrl != null) Release(version, apkUrl) else null
    } catch (e: JSONException) {
        null
    }

    /** Checks in the background, at most twice a day. Safe to call often. */
    fun checkIfDue(ctx: Context) {
        val app = ctx.applicationContext
        if (!available(app) || System.currentTimeMillis() - checkedAt(app) < INTERVAL_MS) return
        thread(name = "anchor-self-update") { update(app) }
    }

    @Synchronized
    fun update(ctx: Context): UpdateResult {
        if (!available(ctx)) return UpdateResult.UNAVAILABLE
        Store.edit(ctx) { putLong(K_CHECKED_AT, System.currentTimeMillis()) }
        val file = File(ctx.cacheDir, FILE)
        return try {
            val release = parseRelease(fetchText(LATEST_URL)) ?: return UpdateResult.FAILED
            if (!isNewer(release.version, BuildConfig.VERSION_NAME)) return UpdateResult.UP_TO_DATE
            download(release.apkUrl, file)
            if (!isOwnNewerApk(ctx, file)) return UpdateResult.FAILED
            install(ctx, file)
            UpdateResult.INSTALLING
        } catch (e: Exception) {
            Log.w(TAG, "Self-update failed", e)
            // The install may have lifted Freeze apps; put it back.
            Policies.applyAll(ctx)
            UpdateResult.FAILED
        } finally {
            file.delete()
        }
    }

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("User-Agent", "Anchor")
        conn.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
        return conn
    }

    private fun fetchText(url: String): String {
        val conn = open(url)
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun download(url: String, target: File) {
        val conn = open(url)
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_APK_BYTES) throw IOException("Update is too large")
                        output.write(buffer, 0, n)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /** A cheap check before handing the file over. The signature check is Android's, at install time. */
    private fun isOwnNewerApk(ctx: Context, file: File): Boolean {
        val pm = ctx.packageManager
        val apk = pm.getPackageArchiveInfo(file.path, 0) ?: return false
        val installed = pm.getPackageInfo(ctx.packageName, 0)
        return apk.packageName == ctx.packageName && apk.longVersionCode > installed.longVersionCode
    }

    private fun install(ctx: Context, file: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        params.setSize(file.length())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        // Freeze apps stops a device owner's installs too, so it's lifted until the result comes back.
        Policies.allowInstalls(ctx)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("anchor.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // Mutable, because the installer adds the result to the intent.
            val result = PendingIntent.getBroadcast(
                ctx, id, Intent(ctx, UpdateReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(result.intentSender)
        }
    }
}
