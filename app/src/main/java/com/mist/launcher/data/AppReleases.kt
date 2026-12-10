package com.mist.launcher.data

import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

class ApkFile(val name: String, val url: String)

/** [published] is when it came out, in milliseconds; 0 if the source does not say. */
class Release(val version: String, val files: List<ApkFile>, val published: Long = 0) {
    /** The file that fits this device, as far as the names tell. */
    val best: ApkFile = pick(files)

    private fun pick(all: List<ApkFile>): ApkFile {
        fun narrow(list: List<ApkFile>, keep: (String) -> Boolean) = list.filter { keep(it.name.lowercase()) }.ifEmpty { list }
        var left = narrow(all) { "x86" !in it && "armeabi" !in it && "armv7" !in it }
        // Builds named for an Android version: the newest this device can run.
        val sdk = Regex("sdk(\\d+)")
        val fits = left.mapNotNull { f -> sdk.find(f.name.lowercase())?.groupValues?.get(1)?.toInt()?.let { f to it } }
            .filter { it.second <= Build.VERSION.SDK_INT }
        fits.maxByOrNull { it.second }?.let { return it.first }
        left = narrow(left) { "standard" in it }
        // Special-purpose builds give way to the plain one.
        val special = listOf("-xr", "fdroid", "legacy", "chromeos", "optimized", "antutu", "ludashi", "pubg", "debug")
        left = narrow(left) { n -> special.none { it in n } }
        return left.minBy { it.name.length }
    }
}

/** Finds an app's newest release the way its Obtainium rules say: GitHub, Forgejo/Codeberg or a download page. */
object AppReleases {
    private const val AGENT = "Mist"

    fun resolve(entry: Obtainium.Entry): Release {
        val uri = URI(entry.url)
        require(uri.scheme == "https") { "Only https addresses are used." }
        val host = uri.host.orEmpty().removePrefix("www.")
        val parts = uri.path.orEmpty().trim('/').split('/')
        val kind = entry.source
        val settings = entry.settings
        return when {
            (kind == "GitHub" || kind == null && host == "github.com") && parts.size >= 2 ->
                releases("https://api.github.com/repos/${parts[0]}/${parts[1]}/releases?per_page=15", settings)
            (kind == "Codeberg" || kind == "Forgejo" || kind == null && host == "codeberg.org") && parts.size >= 2 ->
                releases("https://$host/api/v1/repos/${parts[0]}/${parts[1]}/releases?limit=15", settings)
            else -> page(entry.url, settings)
        }
    }

    private fun fetch(url: String, headers: Map<String, String> = emptyMap()): Pair<String, String> {
        require(url.startsWith("https://")) { "Only https addresses are used." }
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("User-Agent", AGENT)
        headers.forEach { connection.setRequestProperty(it.key, it.value) }
        try {
            val code = connection.responseCode
            if (code == 403 && "api.github.com" in url) throw IllegalStateException("GitHub's hourly limit is reached. Try again later.")
            if (code !in 200..299) throw IllegalStateException("The source answered HTTP $code.")
            return connection.url.toString() to connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun releases(api: String, settings: JSONObject): Release {
        val list = JSONArray(fetch(api).second)
        val title = settings.optString("filterReleaseTitlesByRegEx").takeIf { it.isNotEmpty() }?.let(::Regex)
        for (i in 0 until list.length()) {
            val r = list.getJSONObject(i)
            if (r.optBoolean("draft")) continue
            if (r.optBoolean("prerelease") && !settings.optBoolean("includePrereleases")) continue
            if (title != null && !title.containsMatchIn(r.optString("name"))) continue
            val assets = r.optJSONArray("assets") ?: JSONArray()
            val files = filtered(
                (0 until assets.length()).map { assets.getJSONObject(it) }
                    .map { ApkFile(it.getString("name"), it.getString("browser_download_url")) }
                    .filter { it.name.endsWith(".apk", ignoreCase = true) },
                settings,
            )
            if (files.isNotEmpty()) return Release(version(r.getString("tag_name"), settings), files, time(r.optString("published_at")))
            if (!settings.optBoolean("fallbackToOlderReleases", true)) break
        }
        throw IllegalStateException("No installable file in the releases.")
    }

    private fun time(text: String) = runCatching { java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrDefault(0)

    /** A plain download has no release date, but the server usually says when the file was put there. */
    private fun fileTime(url: String): Long = runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "HEAD"
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("User-Agent", AGENT)
        try {
            connection.lastModified
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(0)

    private fun filtered(files: List<ApkFile>, settings: JSONObject): List<ApkFile> {
        val filter = settings.optString("apkFilterRegEx").takeIf { it.isNotEmpty() }?.let(::Regex) ?: return files
        val invert = settings.optBoolean("invertAPKFilter")
        return files.filter { filter.containsMatchIn(it.name) != invert }
    }

    /** The version as the rules pull it out of [text]; the text itself if they say nothing. */
    private fun version(text: String, settings: JSONObject): String {
        val pattern = settings.optString("versionExtractionRegEx").takeIf { it.isNotEmpty() } ?: return text
        val match = Regex(pattern).find(text) ?: return text
        val groups = settings.optString("matchGroupToUse")
        if (groups.isEmpty()) return match.value
        return Regex("\\$(\\d+)").replace(groups) { match.groupValues.getOrElse(it.groupValues[1].toInt()) { "" } }
    }

    /** Compares runs of digits as numbers, so 1.9 comes before 1.10. */
    private val natural = Comparator<String> { a, b ->
        val chunk = Regex("\\d+|\\D+")
        val x = chunk.findAll(a).map { it.value }.toList()
        val y = chunk.findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val left = x[i].toBigIntegerOrNull()
            val right = y[i].toBigIntegerOrNull()
            val order = if (left != null && right != null) left.compareTo(right) else x[i].compareTo(y[i])
            if (order != 0) return@Comparator order
        }
        x.size - y.size
    }

    /** The newest link on [page] that matches the rule's filter. */
    private fun latest(page: String, base: String, rule: JSONObject, fallback: String): String {
        val filter = Regex(rule.optString("customLinkFilterRegex").ifEmpty { fallback })
        var links = Regex("href\\s*=\\s*[\"']([^\"'#]+)[\"']", RegexOption.IGNORE_CASE).findAll(page)
            .mapNotNull { runCatching { URI(base).resolve(it.groupValues[1].replace(" ", "%20")).toString() }.getOrNull() }
            .filter { filter.containsMatchIn(it) }.toList()
        if (!rule.optBoolean("skipSort")) {
            val key: (String) -> String =
                if (rule.optBoolean("sortByLastLinkSegment")) ({ it.trimEnd('/').substringAfterLast('/') }) else ({ it })
            links = links.sortedWith(compareBy(natural, key))
        }
        if (rule.optBoolean("reverseSort")) links = links.reversed()
        return links.lastOrNull() ?: throw IllegalStateException("The download page has no matching file.")
    }

    private fun page(url: String, settings: JSONObject): Release {
        val headers = HashMap<String, String>()
        settings.optJSONArray("requestHeader")?.let { list ->
            for (i in 0 until list.length()) {
                val line = list.getJSONObject(i).optString("requestHeader")
                if (':' in line) headers[line.substringBefore(':').trim()] = line.substringAfter(':').trim()
            }
        }
        var (base, body) = fetch(url, headers)
        // Some sites are reached through folders: a version, then a platform, then the file.
        val steps = settings.optJSONArray("intermediateLink") ?: JSONArray()
        for (i in 0 until steps.length()) {
            val got = fetch(latest(body, base, steps.getJSONObject(i), "."), headers)
            base = got.first
            body = got.second
        }
        val link = latest(body, base, settings, "\\.apk($|\\?)")
        val name = link.substringBefore('?').substringAfterLast('/')
        val extract = settings.optString("versionExtractionRegEx").isNotEmpty()
        return Release(version(if (extract) link else name, settings), listOf(ApkFile(name, link)), fileTime(link))
    }
}
