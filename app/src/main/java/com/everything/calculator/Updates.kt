package com.everything.calculator

import android.content.Context
import android.webkit.WebResourceResponse
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

private const val REPO = "yzquierdo17-web/everythingcalculator"

private fun get(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 8000
    c.readTimeout = 15000
    c.setRequestProperty("Accept", "application/vnd.github+json")
    return c.inputStream.bufferedReader().use { it.readText() }
}

/** New APK versions, published as GitHub releases tagged v1.N by the build workflow. */
object AppUpdates {
    data class Release(val code: Int, val name: String, val notes: String, val url: String)

    fun latest(): Release? = try {
        val j = JSONObject(get("https://api.github.com/repos/$REPO/releases/latest"))
        val tag = j.getString("tag_name")
        val run = tag.removePrefix("v").substringAfter("1.").toIntOrNull()
        val assets = j.getJSONArray("assets")
        var url: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.getString("name").endsWith(".apk")) url = a.getString("browser_download_url")
        }
        if (run == null || url == null) null else Release(run + 10, tag.removePrefix("v"), j.optString("body"), url)
    } catch (e: Exception) {
        null
    }
}

/**
 * The calculator page itself can update without a new APK: a newer index.html from the
 * repository is saved and used on the next launch. Whichever copy has the higher
 * calc-build number wins, so a newer APK always beats an older download.
 */
object WebContent {
    private const val RAW = "https://raw.githubusercontent.com/$REPO/main/app/src/main/assets/index.html"
    private val stamp = Regex("name=\"calc-build\" content=\"(\\d+)\"")

    private fun buildOf(text: String) = stamp.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    private fun head(input: InputStream) = input.bufferedReader().use { r ->
        val buf = CharArray(6000); val n = r.read(buf); if (n > 0) String(buf, 0, n) else ""
    }
    private fun cached(ctx: Context) = File(ctx.filesDir, "web/index.html")
    fun bundledBuild(ctx: Context) = buildOf(head(ctx.assets.open("index.html")))
    fun cachedBuild(ctx: Context) = cached(ctx).let { if (it.exists()) buildOf(head(it.inputStream())) else 0L }

    fun currentBuild(ctx: Context) = maxOf(bundledBuild(ctx), cachedBuild(ctx))

    fun responseIfNewer(ctx: Context): WebResourceResponse? {
        val f = cached(ctx)
        if (!f.exists() || cachedBuild(ctx) <= bundledBuild(ctx)) return null
        return WebResourceResponse("text/html", "utf-8", f.inputStream())
    }

    /** Downloads a newer page in the background. Returns true if one was saved. */
    fun refresh(ctx: Context): Boolean = try {
        val text = get(RAW)
        val b = buildOf(text)
        if (text.contains("</html>") && b > currentBuild(ctx)) {
            val f = cached(ctx); f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "index.tmp"); tmp.writeText(text); tmp.renameTo(f)
        } else false
    } catch (e: Exception) {
        false
    }
}
