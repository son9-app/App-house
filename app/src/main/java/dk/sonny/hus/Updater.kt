package dk.sonny.hus

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks GitHub Releases for a newer build and hands it to Android's installer. */
object Updater {
    private const val REPO = "son9-app/App-house"
    const val TOKEN = "gh_token" // only needed while the repository is private

    data class Release(val build: Int, val assetUrl: String)

    fun currentBuild(context: Context): Int = runCatching {
        PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0)).toInt()
    }.getOrDefault(0)

    private fun headers(store: Store): Map<String, String> = buildMap {
        put("Accept", "application/vnd.github+json")
        put("User-Agent", "Hus")
        store.get(TOKEN).takeIf { it.isNotBlank() }?.let { put("Authorization", "Bearer $it") }
    }

    /** Newest release, or null if none has an app file. */
    fun latest(store: Store): Release? {
        val (code, text) = Http.request("https://api.github.com/repos/$REPO/releases/latest", headers = headers(store))
        if (code == 404 || code == 401) throw ApiException("Can't reach the builds on GitHub. Add a GitHub token in Settings, or make the repository public.")
        if (code !in 200..299) throw ApiException("GitHub: HTTP $code")
        val j = JSONObject(text)
        val build = j.optString("tag_name").removePrefix("build-").toIntOrNull() ?: return null
        val assets = j.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk")) return Release(build, a.getString("url"))
        }
        return null
    }

    /** Downloads the app file into the app's cache. Follows GitHub's redirect without sending the token on. */
    fun download(store: Store, release: Release, dir: File): File {
        var url = release.assetUrl
        var h = headers(store) + ("Accept" to "application/octet-stream")
        repeat(5) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 60_000
                h.forEach { (k, v) -> c.setRequestProperty(k, v) }
                val code = c.responseCode
                if (code in 300..399) {
                    url = c.getHeaderField("Location") ?: throw ApiException("Download failed: no redirect address")
                    h = mapOf("User-Agent" to "Hus")
                    return@repeat
                }
                if (code !in 200..299) throw ApiException("Download failed: HTTP $code")
                val file = File(dir, "update.apk")
                c.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
                return file
            } finally {
                c.disconnect()
            }
        }
        throw ApiException("Download failed: too many redirects")
    }

    /** Opens Android's own install screen for the downloaded file. */
    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
