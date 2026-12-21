package com.mist.launcher.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import androidx.compose.runtime.mutableStateMapOf
import com.mist.launcher.InstallReceiver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * What the Android store knows about each app: its newest release, a download under way, and
 * which apps the user added by address. Lives apart from any screen, so downloads carry on.
 */
object AndroidApps {
    sealed interface Latest {
        data object Looking : Latest
        class Found(val release: Release) : Latest
        class Failed(val why: String) : Latest
    }

    val latest = mutableStateMapOf<String, Latest>()
    /** Percent downloaded, by app; -1 while the size is unknown. */
    val progress = mutableStateMapOf<String, Int>()

    private val scope = MainScope()
    private val lookups = Semaphore(3)

    private fun prefs(context: Context) = context.getSharedPreferences("mist_obtainium", Context.MODE_PRIVATE)

    /** Where lookups are saved; set by whoever first asks with a context. */
    private var saveTo: Context? = null
    private val busy = HashSet<String>()

    fun check(entry: Obtainium.Entry) {
        if (!busy.add(entry.id)) return
        // A release already known stays on screen while it is looked up again.
        val known = latest[entry.id] is Latest.Found
        if (!known) latest[entry.id] = Latest.Looking
        scope.launch {
            try {
                val release = lookups.withPermit { withContext(Dispatchers.IO) { AppReleases.resolve(entry) } }
                latest[entry.id] = Latest.Found(release)
                saveTo?.let { remember(it, entry.id, release) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!known) latest[entry.id] = Latest.Failed(e.message ?: "Couldn't reach the source.")
            } finally {
                busy.remove(entry.id)
            }
        }
    }

    private fun remember(context: Context, id: String, release: Release) {
        val files = JSONArray()
        release.files.forEach { files.put(JSONObject().put("name", it.name).put("url", it.url)) }
        val saved = JSONObject().put("version", release.version).put("published", release.published)
            .put("files", files).put("checked", System.currentTimeMillis())
        prefs(context).edit().putString("release:$id", saved.toString()).apply()
    }

    /** Puts what was saved about [entries] back, at once and without the network. */
    fun restore(context: Context, entries: List<Obtainium.Entry>) {
        saveTo = context.applicationContext
        for (entry in entries) {
            if (entry.id in latest) continue
            runCatching {
                val saved = JSONObject(prefs(context).getString("release:${entry.id}", null) ?: return@runCatching)
                val list = saved.getJSONArray("files")
                val files = (0 until list.length()).map { list.getJSONObject(it) }.map { ApkFile(it.getString("name"), it.getString("url")) }
                latest[entry.id] = Latest.Found(Release(saved.getString("version"), files, saved.optLong("published")))
            }
        }
    }

    /** Looks up again what has not been looked at for some hours; GitHub only allows so many an hour. */
    fun refresh(context: Context, entries: List<Obtainium.Entry>, hours: Int = 6) {
        saveTo = context.applicationContext
        val since = System.currentTimeMillis() - hours * 3_600_000L
        for (entry in entries) {
            val checked = runCatching { JSONObject(prefs(context).getString("release:${entry.id}", "{}")!!).optLong("checked") }.getOrDefault(0)
            if (checked < since) check(entry)
        }
    }

    fun installedVersion(context: Context, id: String): String? = try {
        context.packageManager.getPackageInfo(id, 0).versionName.orEmpty()
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    fun hasUpdate(context: Context, entry: Obtainium.Entry): Boolean {
        val release = (latest[entry.id] as? Latest.Found)?.release ?: return false
        val installed = installedVersion(context, entry.id) ?: return false
        val put = prefs(context).getString("version:${entry.id}", null)
        if (put == release.version) return false
        // A page with no version rule has only file names to go by: compare with what Mist installed.
        val project = entry.source in setOf("GitHub", "Codeberg", "Forgejo") || "github.com" in entry.url || "codeberg.org" in entry.url
        if (!project && entry.settings.optString("versionExtractionRegEx").isEmpty()) return put != null
        fun numbers(v: String) = Regex("\\d+").findAll(v).map { it.value.toBigInteger() }.toList()
        val new = numbers(release.version)
        val old = numbers(installed)
        for (i in 0 until minOf(new.size, old.size)) if (new[i] != old[i]) return new[i] > old[i]
        return false
    }

    /**
     * Downloads [file] and hands it to Android's installer, which asks the user. [mismatch] is
     * asked before installing a file that turns out to be a different app than the one listed.
     */
    fun download(
        context: Context, entry: Obtainium.Entry, release: Release, file: ApkFile,
        say: (String) -> Unit, mismatch: (found: String, goOn: () -> Unit) -> Unit,
    ) {
        val app = context.applicationContext
        if (entry.id in progress) return
        progress[entry.id] = -1
        scope.launch {
            try {
                val target = withContext(Dispatchers.IO) { fetch(app, entry.id, file.url) { progress[entry.id] = it } }
                val found = withContext(Dispatchers.IO) { app.packageManager.getPackageArchiveInfo(target.path, 0)?.packageName }
                    ?: throw IllegalStateException("The download is not an Android app.")
                val goOn: () -> Unit = {
                    // An app added by address learns its package name from its first file.
                    learn(app, entry, found)
                    scope.launch {
                        try {
                            // A device with only the vendor temp-root fallback cannot carry an apk's bytes through it.
                            if (Root.granted(app) && Root.available()) {
                                // Still shown as busy: a large app takes a while to install.
                                progress[entry.id] = -1
                                val why = withContext(Dispatchers.IO) { Root.install(target) }
                                if (why == null) {
                                    installed(app, found, release.version)
                                    say("${entry.name} installed.")
                                } else {
                                    say("Couldn't install ${entry.name}: $why")
                                }
                                target.delete()
                                progress.remove(entry.id)
                            } else {
                                withContext(Dispatchers.IO) { install(app, target, found, release.version) }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            progress.remove(entry.id)
                            say("Couldn't install: ${e.message}")
                        }
                    }
                }
                progress.remove(entry.id)
                if (found != entry.id && !entry.id.startsWith("https://")) mismatch(found, goOn) else goOn()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                progress.remove(entry.id)
                say("${entry.name}: ${e.message ?: "download failed"}")
            }
        }
    }

    /** Installs a file already on disk, bundled rather than downloaded: silently with root, else through the system installer. */
    fun installLocal(context: Context, apk: File, id: String, name: String, version: String, say: (String) -> Unit) {
        val app = context.applicationContext
        scope.launch {
            if (Root.granted(app) && Root.available()) {
                val why = withContext(Dispatchers.IO) { Root.install(apk) }
                apk.delete()
                if (why == null) {
                    installed(app, id, version)
                    say("$name installed.")
                } else {
                    say("Couldn't install $name: $why")
                }
            } else {
                withContext(Dispatchers.IO) { install(app, apk, id, version) }
            }
        }
    }

    private fun fetch(context: Context, id: String, url: String, report: (Int) -> Unit): File {
        require(url.startsWith("https://")) { "Only https downloads are used." }
        val dir = File(context.cacheDir, "apk").apply { mkdirs() }
        // Earlier downloads have been handed to the installer, which keeps its own copy.
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
        val target = File(dir, "${id.hashCode()}.apk")
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) Mist")
        try {
            if (connection.responseCode !in 200..299) throw IllegalStateException("HTTP ${connection.responseCode}")
            val total = connection.contentLengthLong
            var done = 0L
            var shown = -1
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        val percent = if (total > 0) (done * 100 / total).toInt() else -1
                        if (percent != shown) {
                            shown = percent
                            report(percent)
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IllegalStateException("The download was cut short.")
        } finally {
            connection.disconnect()
        }
        return target
    }

    private fun install(context: Context, apk: File, name: String, version: String) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(name)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val result = Intent(context, InstallReceiver::class.java).putExtra("app", name).putExtra("version", version)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
        }
    }

    fun installed(context: Context, id: String, version: String) {
        prefs(context).edit().putString("version:$id", version).apply()
    }

    // ---- apps the user added ----

    private fun objects(context: Context): List<JSONObject> {
        val list = JSONArray(prefs(context).getString("added", "[]"))
        return (0 until list.length()).map { list.getJSONObject(it) }
    }

    private fun save(context: Context, list: List<JSONObject>) {
        prefs(context).edit().putString("added", JSONArray(list).toString()).apply()
    }

    fun added(context: Context): List<Obtainium.Entry> =
        objects(context).map { Obtainium.Entry(it.getString("id"), it.getString("name"), it.getString("url"), it) }

    /** Adds a GitHub or Codeberg project, or a page with an APK link. False, with [say] explaining, if unusable. */
    fun add(context: Context, address: String, say: (String) -> Unit): Boolean {
        var url = address.trim()
        if (url.isEmpty()) return false
        if ("://" !in url) url = "https://$url"
        val uri = runCatching { URI(url) }.getOrNull()
        val host = uri?.host
        if (uri == null || uri.scheme != "https" || host.isNullOrEmpty()) {
            say("That is not an https address.")
            return false
        }
        if (objects(context).any { it.getString("url") == url }) {
            say("It is already listed.")
            return false
        }
        val name = uri.path.orEmpty().trim('/').split('/').getOrNull(1)?.takeIf { it.isNotEmpty() } ?: host.removePrefix("www.")
        // Until the first download the address stands in for the package name.
        save(context, objects(context) + JSONObject().put("id", url).put("name", name).put("url", url).put("additionalSettings", "{}"))
        return true
    }

    private fun learn(context: Context, entry: Obtainium.Entry, found: String) {
        if (!entry.id.startsWith("https://")) return
        save(context, objects(context).onEach { if (it.getString("id") == entry.id) it.put("id", found) })
    }

    fun remove(context: Context, id: String) {
        save(context, objects(context).filter { it.getString("id") != id })
    }
}
