package com.falah.pulse

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URL

data class Update(val build: Int, val name: String, val url: String)

/** Checks the repo's GitHub Releases (tag build-N). Each Actions run publishes one, signed with the same key, so it installs over the old app. */
object Updater {
    val available = MutableStateFlow<Update?>(null)
    val status = MutableStateFlow("")

    suspend fun check(): Boolean = withContext(Dispatchers.IO) {
        if (BuildConfig.UPDATE_REPO.isBlank()) { status.value = "Update source not set (build via GitHub Actions)"; return@withContext false }
        try {
            val j = JSONObject(Api.get("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest"))
            val n = j.getString("tag_name").removePrefix("build-").toInt()
            val assets = j.getJSONArray("assets")
            var url = ""
            for (i in 0 until assets.length()) assets.getJSONObject(i).let { if (it.getString("name").endsWith(".apk")) url = it.getString("browser_download_url") }
            if (n > BuildConfig.VERSION_CODE && url.isNotEmpty()) {
                available.value = Update(n, j.optString("name", "1.$n"), url); status.value = "Update 1.$n available"; true
            } else { available.value = null; status.value = "You're on the latest version"; false }
        } catch (e: Exception) { status.value = "Couldn't check for updates"; false }
    }

    suspend fun install(c: Context, u: Update) {
        if (!c.packageManager.canRequestPackageInstalls()) {
            c.startActivity(Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            status.value = "Allow installs from Finora, then tap Update again"; return
        }
        status.value = "Downloading…"
        val f = File(c.cacheDir, "update.apk")
        try {
            withContext(Dispatchers.IO) { URL(u.url).openStream().use { i -> f.outputStream().use { o -> i.copyTo(o) } } }
            val uri = FileProvider.getUriForFile(c, "${c.packageName}.fp", f)
            c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            status.value = ""
        } catch (e: Exception) { status.value = "Download failed" }
    }
}
