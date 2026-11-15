package com.connor.filemanager

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import androidx.core.content.FileProvider
import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.fs.FsRegistry
import com.connor.filemanager.fs.LocalFs
import com.connor.filemanager.fs.Location
import com.connor.filemanager.play.isAudioFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/** External opening. Tap opens a file with the system's
 *  handler for its real MIME type (ACTION_VIEW + FileProvider content URI,
 *  mirroring the reference external-open path).
 *  Audio and text stay in-app (player / text viewer); the reference routes
 *  image/music/video/text to its own viewers unless a user association says
 *  otherwise. The manual "Open with" sheet (see ui/OpenWithSheet.kt) mirrors
 *  The reference sheet: pick a specific app, or "Open as…" a different type
 *  (the reference re-resolves handlers against the overridden MIME). */

/** File extensions the in-app text viewer claims. Extension-based, like
 *  the reference's text-sniffing; unknown extensions go external. */
private val TEXT_EXTENSIONS = setOf(
    "txt", "text", "md", "markdown", "log", "json", "xml", "yaml", "yml",
    "csv", "tsv", "ini", "cfg", "conf", "properties", "toml", "env",
    "sh", "bash", "zsh", "fish", "ps1", "bat",
    "py", "rb", "pl", "lua", "php", "js", "mjs", "cjs", "ts", "tsx", "jsx",
    "java", "kt", "kts", "gradle", "groovy", "scala", "clj",
    "c", "h", "cc", "cpp", "hpp", "cs", "m", "mm", "rs", "go", "dart", "swift",
    "sql", "html", "htm", "css", "scss", "less", "vue", "svelte",
    "org", "nix", "vim", "el", "lisp", "r", "jl", "hs", "ex", "exs", "erl",
    "diff", "patch", "srt", "vtt", "gitignore", "gitattributes", "dockerignore",
    "service", "timer", "socket", "desktop", "policy", "list", "url", "nuspec",
)

/** Extension-less names that are always text. */
private val TEXT_EXACT_NAMES = setOf("makefile", "dockerfile", "license", "readme", "changelog")

fun isTextFileName(name: String): Boolean {
    val lower = name.lowercase()
    if (lower in TEXT_EXACT_NAMES) return true
    return lower.substringAfterLast('.', "") in TEXT_EXTENSIONS
}

/** Where a tap on a regular file routes. Directories never reach this
 *  (the panel navigates first); decisions here are pure so tests own them. */
enum class OpenRoute {
    /** In-app mini player (audio, local and remote-staged). */
    PLAYER,

    /** In-app text viewer. */
    TEXT_VIEWER,

    /** System package installer (local .apk). */
    APK_INSTALL,

    /** External app via ACTION_VIEW with the file's real MIME type. */
    EXTERNAL,
}

fun openRoute(entry: FsEntry, connId: String): OpenRoute = when {
    connId == Location.LOCAL_ID && entry.name.endsWith(".apk", ignoreCase = true) -> OpenRoute.APK_INSTALL
    isAudioFileName(entry.name) -> OpenRoute.PLAYER
    isTextFileName(entry.name) -> OpenRoute.TEXT_VIEWER
    else -> OpenRoute.EXTERNAL
}

// ---- intents ----

/** Content URI for a staged local file (the same provider share uses). */
fun contentUriFor(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

/** ACTION_VIEW for a staged file, carrying its read grant, the external
 *  external-open pattern: data+type set together, FLAG_GRANT_READ. */
fun viewFileIntent(context: Context, file: File, mime: String): Intent =
    Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(contentUriFor(context, file), mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

/** Launch a specific handler (exact component, class set explicitly). */
fun handlerViewIntent(context: Context, file: File, mime: String, activity: ComponentName): Intent =
    viewFileIntent(context, file, mime).apply { component = activity }

/** Handlers for [intent], MATCH_DEFAULT_ONLY (a launcher-grade query);
 *  the subset startActivity can resolve implicitly. Junk trampolines removed
 *  (the reference does the same). Use [allViewHandlers] for the Open-with list. */
fun viewHandlers(context: Context, intent: Intent): List<ResolveInfo> {
    val pm = context.packageManager
    return pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        .filterNot { isJunkHandler(it) }
        .sortedBy { runCatching { it.loadLabel(pm).toString() }.getOrDefault("").lowercase() }
}

/** EVERY activity registered for [intent]'s type, no CATEGORY_DEFAULT filter —
 *  for the Open-with sheet: Connor's spec says list all registered handlers,
 *  and any of them is launchable via the explicit component we set. */
fun allViewHandlers(context: Context, mime: String): List<ResolveInfo> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_VIEW).apply { type = mime }
    return pm.queryIntentActivities(intent, 0)
        .filterNot { isJunkHandler(it) }
        .distinctBy { it.activityInfo.packageName to it.activityInfo.name }
        .sortedBy { runCatching { it.loadLabel(pm).toString() }.getOrDefault("").lowercase() }
}

/** "Handlers" that match everything but show nothing: wallet/deeplink
 *  trampolines (google_apis images ship one that claims octet-stream and
 *  closes without rendering) and save-to pickers. A behavior study of the
 *  showed the same defence: the reference strips such entries
 *  from the VIEW candidate list. Name-based, lowercase substring. */
private val JUNK_HANDLER_HINTS = listOf("deeplink", "savepkpass", "savetodrive", "aliassave")

fun isJunkHandler(ri: ResolveInfo): Boolean {
    val name = (ri.activityInfo?.name ?: "") + " " + (ri.activityInfo?.packageName ?: "")
    val lower = name.lowercase()
    return JUNK_HANDLER_HINTS.any { it in lower }
}

/** Result of launching the default handler for a staged file. */
enum class LaunchResult { LAUNCHED, NO_HANDLER, ERROR }

/** Try the system's default handler: decide from our own
 *  MATCH_DEFAULT_ONLY query first (startActivity's resolution can hit
 *  invisible trampoline handlers, a wallet pass-saver matches
 *  application/octet-stream on some images, that "launch" to nothing),
 *  then hand off. NO_HANDLER means "no app can open this type" and the
 *  caller shows the Open-with sheet (the empty-list state). */
fun launchExternal(context: Context, file: File, mime: String): LaunchResult {
    val intent = viewFileIntent(context, file, mime)
    if (viewHandlers(context, intent).isEmpty()) return LaunchResult.NO_HANDLER
    return try {
        context.startActivity(intent)
        LaunchResult.LAUNCHED
    } catch (e: android.content.ActivityNotFoundException) {
        LaunchResult.NO_HANDLER
    } catch (_: Exception) {
        LaunchResult.ERROR
    }
}
/** Open a file with one exact handler from the Open-with sheet. */
fun launchHandler(context: Context, file: File, mime: String, activity: ComponentName): Boolean =
    try {
        context.startActivity(handlerViewIntent(context, file, mime, activity))
        true
    } catch (_: Exception) {
        false
    }

// ---- Open as… (the pinned Open-as type list) ----

/** One reinterpretation the Open-with sheet offers. [mime] overrides the
 *  file's own type, then handlers are re-queried (the reference reloads). */
data class OpenAsType(val label: String, val mime: String)

val OPEN_AS_TYPES: List<OpenAsType> = listOf(
    OpenAsType("Image", "image/*"),
    OpenAsType("Music", "audio/*"),
    OpenAsType("Video", "video/*"),
    OpenAsType("Document", "text/*"),
    OpenAsType("Archive", "application/zip"),
    OpenAsType("Any", "*/*"),
)

/** Re-type an intent to an Open-as choice, keeping the data (the
 *  setDataAndType(data, chosenMime)). */
fun withOpenAsType(intent: Intent, mime: String): Intent =
    intent.apply { setDataAndType(data, mime) }

// ---- staging remote files ----

/** Cache dir for remote copies staged for opening/playback. */
fun openCacheDir(context: Context): File = File(context.cacheDir, "opens").apply { mkdirs() }

/** Copy a (typically remote) entry into the open cache so FileProvider can
 *  serve it and MediaPlayer can read it; null on failure. Stale copies older
 *  than a day are pruned so the cache doesn't grow unbounded. */
suspend fun cacheRemoteEntry(
    context: Context,
    registry: FsRegistry,
    connId: String,
    entry: FsEntry,
): FsEntry? = withContext(Dispatchers.IO) {
    try {
        val fs = registry.get(connId)
        val dir = openCacheDir(context)
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
        val out = File(dir, entry.name)
        fs.openRead(entry).use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        }
        FsEntry(entry.name, out.absolutePath, dir = false, size = out.length(), mtimeMs = entry.mtimeMs)
    } catch (_: Exception) {
        null
    }
}

/** The local file to hand to an external app for [entry]: itself when local,
 *  a fresh cache copy when remote; null when staging failed. */
suspend fun stageForOpen(
    context: Context,
    registry: FsRegistry,
    connId: String,
    entry: FsEntry,
): File? = withContext(Dispatchers.IO) {
    if (connId == Location.LOCAL_ID) {
        LocalFs.absFile(entry.path)
    } else {
        cacheRemoteEntry(context, registry, connId, entry)?.let { File(it.path) }
    }
}

// ---- in-app text viewer support ----

/** The viewer reads at most this many bytes; longer files get a truncation note. */
const val VIEWER_MAX_BYTES: Int = 2 * 1024 * 1024

/** Head of a stream, capped at [maxBytes], with a "there was more" flag. */
fun readTextHead(input: InputStream, maxBytes: Int = VIEWER_MAX_BYTES): Pair<ByteArray, Boolean> {
    val buffer = ArrayList<ByteArray>()
    var total = 0
    var truncated = false
    val chunk = ByteArray(64 * 1024)
    while (total < maxBytes) {
        val want = minOf(chunk.size, maxBytes - total)
        val read = input.read(chunk, 0, want)
        if (read < 0) break
        buffer.add(chunk.copyOf(read))
        total += read
        if (read < want) break
    }
    if (input.read() >= 0) truncated = true
    val bytes = ByteArray(total)
    var at = 0
    for (piece in buffer) {
        piece.copyInto(bytes, at)
        at += piece.size
    }
    return bytes to truncated
}

/** Decode file bytes as text: UTF-8, falling back to Latin-1 when the UTF-8
 *  decode produced mostly replacement characters (a legacy-encoding file). */
fun decodeText(bytes: ByteArray): String {
    val utf8 = String(bytes, Charsets.UTF_8)
    val bad = utf8.count { it == '\uFFFD' }
    return if (bad > bytes.size / 100 && bad > 0) String(bytes, Charsets.ISO_8859_1) else utf8
}
