package dev.jett.lmuschedule.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * In-app updater (JETT Garage pattern): checks the app's own PUBLIC
 * GitHub repo for the latest release and offers the APK asset.
 *
 * - Anonymous, unauthenticated: GET /repos/s1mpdown/LMU-Scheduler/
 *   releases/latest — works only because the repo is public.
 * - The automatic check is throttled to at most once per ~6 h, riding
 *   the schedule refresh cadence. The UPDATE button (v1.2) checks
 *   immediately via [checkNow]. No other GitHub contact.
 * - Asset selection is BY EXTENSION: the release may also carry the
 *   Windows widget .exe later — the updater takes the .apk asset
 *   (preferring the LMU-Scheduler-*.apk name) and ignores the rest.
 * - Install goes through the system package installer (FileProvider +
 *   ACTION_VIEW); the user taps Install there — an Android rule.
 */
object UpdateChecker {

    private const val LATEST_URL =
        "https://api.github.com/repos/s1mpdown/LMU-Scheduler/releases/latest"
    private const val PREFS = "updates"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val THROTTLE_MS = 6 * 60 * 60 * 1000L
    private const val USER_AGENT = "LMU-Scheduler-App (in-app update check)"

    data class Update(val version: String, val apkUrl: String, val assetName: String)

    /** Outcome of a manual (button) check — the button must always answer. */
    sealed class CheckResult {
        data class Available(val update: Update) : CheckResult()
        object Current : CheckResult()
        object Failed : CheckResult()
    }

    fun installedVersion(context: Context): String = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"
    } catch (e: Exception) {
        "0"
    }

    /** Checks at most once per throttle window; calls back on a background thread. */
    fun checkIfDue(context: Context, onUpdate: (Update) -> Unit) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_LAST_CHECK, 0) < THROTTLE_MS) return
        prefs.edit().putLong(KEY_LAST_CHECK, now).apply()

        thread(name = "update-check") {
            val update = fetchLatest(context) ?: return@thread
            if (isNewer(update.version, installedVersion(context))) {
                onUpdate(update)
            }
        }
    }

    /**
     * Manual check for the UPDATE button (v1.2): runs IMMEDIATELY,
     * bypassing the throttle (and refreshing the throttle timestamp, so
     * the automatic check doesn't pile on right after). The result
     * always answers — newer version, already current, or the check
     * itself failed — because a silent no-op reads as a broken button.
     * Callback fires on a background thread.
     */
    fun checkNow(context: Context, onResult: (CheckResult) -> Unit) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
        thread(name = "update-check-manual") {
            val outcome = fetchLatestDetailed(context)
            val result = when {
                outcome == null -> CheckResult.Failed
                outcome.update == null -> CheckResult.Current
                isNewer(outcome.update.version, installedVersion(context)) ->
                    CheckResult.Available(outcome.update)
                else -> CheckResult.Current
            }
            onResult(result)
        }
    }

    private fun fetchLatest(context: Context): Update? =
        fetchLatestDetailed(context)?.update

    /** Wrapper so "request failed" (null) is distinguishable from
     *  "request fine, but no APK asset in the release" (update = null). */
    private class FetchOutcome(val update: Update?)

    private fun fetchLatestDetailed(context: Context): FetchOutcome? {
        return try {
            val conn = URL(LATEST_URL).openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val version = json.getString("tag_name").removePrefix("v").trim()
            val assets = json.getJSONArray("assets")
            var fallback: Update? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.getString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                val u = Update(version, a.getString("browser_download_url"), name)
                if (name.startsWith("LMU-Scheduler")) return FetchOutcome(u)
                if (fallback == null) fallback = u
            }
            FetchOutcome(fallback)
        } catch (e: Exception) {
            null
        }
    }

    /** Dotted numeric compare: is [remote] strictly newer than [local]? */
    private fun isNewer(remote: String, local: String): Boolean {
        val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val l = local.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    /**
     * Downloads the APK to the cache dir and hands it to the system
     * installer. [onStatus] is called on the calling thread with
     * progress/error text — invoke from the UI via the Activity.
     */
    fun downloadAndInstall(
        activity: Activity,
        update: Update,
        onStatus: (String) -> Unit
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            onStatus("Allow “install unknown apps” for LMU Scheduler, then tap the update again.")
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
            )
            return
        }
        onStatus("Downloading v${update.version}…")
        thread(name = "update-download") {
            try {
                val target = File(activity.cacheDir, "update.apk")
                if (target.exists()) target.delete()
                val conn = URL(update.apkUrl).openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.connectTimeout = 20000
                conn.readTimeout = 60000
                conn.inputStream.use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
                activity.runOnUiThread {
                    val uri = FileProvider.getUriForFile(
                        activity, "${activity.packageName}.fileprovider", target
                    )
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(intent)
                }
            } catch (e: Exception) {
                activity.runOnUiThread { onStatus("Update download failed — try again later.") }
            }
        }
    }
}
