package com.connor.filemanager.play

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.fs.LocalFs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Audio extensions the mini player can play, via the platform decoders.
 *  Matches the formats the feature ships with (mp3, m4a/aac, ogg/opus,
 *  flac, wav); [com.connor.filemanager.iconFor] colors a subset of them. */
val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav")

fun isAudioFileName(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS

/** Seconds-style "m:ss" clock; minutes are unbounded (75:00 for a 75-minute file). */
fun formatTime(ms: Long): String {
    val totalSeconds = ms / 1000
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

/** The playback engine behind [PlayerController]: a thin seam so the state
 *  machine (replace-track, pause/resume, seek, error handling) is testable
 *  without a real MediaPlayer. One engine instance plays one file. */
interface MediaEngine {
    /** Invoked when the current track plays to its natural end. */
    var onCompletion: (() -> Unit)?

    /** [onReady] fires with the track duration once prepared; either callback
     *  fires at most once. No callbacks after [release]. */
    fun prepare(path: String, onReady: (durationMs: Long) -> Unit, onError: (message: String) -> Unit)
    fun start()
    fun pause()
    fun currentPositionMs(): Long
    fun seekTo(ms: Long)
    fun release()
}

/** Real engine over the platform MediaPlayer. [newPlayer] is injectable for
 *  tests; production uses the default MediaPlayer() constructor. */
class AndroidMediaEngine(private val newPlayer: () -> MediaPlayer = { MediaPlayer() }) : MediaEngine {

    private var player: MediaPlayer? = null

    override fun prepare(path: String, onReady: (durationMs: Long) -> Unit, onError: (message: String) -> Unit) {
        // One instance per prepare; the controller drops the engine (and this
        // player) before ever preparing a second file on the same instance.
        val mp = newPlayer()
        player = mp
        var fired = false
        val once = { f: () -> Unit -> if (!fired) { fired = true; f() } }
        mp.setOnErrorListener { _, _, _ ->
            release()
            once { onError("Can't play this file") }
            true
        }
        mp.setOnCompletionListener {
            // Track ended on its own: report position = duration, paused.
            onCompletion?.invoke()
        }
        try {
            mp.setDataSource(path)
            mp.prepare()
            once { onReady(mp.duration.toLong().coerceAtLeast(0)) }
        } catch (e: Exception) {
            release()
            once { onError(e.message ?: "Can't play this file") }
        }
    }

    override var onCompletion: (() -> Unit)? = null

    override fun start() { player?.start() }
    override fun pause() { player?.pause() }
    override fun currentPositionMs(): Long = player?.currentPosition?.toLong() ?: 0
    override fun seekTo(ms: Long) { player?.seekTo(ms.toInt().coerceIn(0, Int.MAX_VALUE)) }
    override fun release() {
        player?.let { runCatching { it.release() } }
        player = null
    }
}

/** Audio focus wrapper: requests focus on play, abandons on stop, pauses the
 *  player on loss (any non-duck loss pauses; can-duck losses let the system
 *  duck; see the audio-focus learning for the ducking trap). */
interface FocusController {
    fun request(): Boolean
    fun abandon()
    var onLoss: (() -> Unit)?
}

class AndroidAudioFocus(audioManager: AudioManager) : FocusController {
    private val audio = audioManager
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    override var onLoss: (() -> Unit)? = null
    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) onLoss?.invoke()
    }
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener(listener)
        .build()

    override fun request(): Boolean {
        val granted = audio.requestAudioFocus(request)
        return granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    override fun abandon() { audio.abandonAudioFocusRequest(request) }
}

/** What the mini player bar and the expanded sheet render. */
data class PlayerUi(
    val name: String,
    val path: String,
    val playing: Boolean,
    val preparing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
)

/** In-app audio playback for the mini player. One file at a time: tapping
 *  another audio file replaces the track. No service, no notification —
 *  playback lives only while this process is in the foreground ([pause] on
 *  ON_STOP is wired in FilesApp). All state changes happen on the scope's
 *  (main) dispatcher; only file reads/prepare run off it. */
class PlayerController(
    private val scope: CoroutineScope,
    private val engine: MediaEngine,
    private val focus: FocusController? = null,
    private val onError: (message: String) -> Unit = {},
    private val prepareDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val resolvePath: (fsPath: String) -> String = {
        LocalFs.absFile(it).absolutePath
    },
) {
    private val _state = MutableStateFlow<PlayerUi?>(null)
    val state: StateFlow<PlayerUi?> = _state

    private var currentPath: String? = null
    private var ticker: Job? = null
    private var focusHeld = false

    init {
        // Any non-duck focus loss (another player, a call) pauses playback.
        focus?.onLoss = { pause() }
    }

    /** Play [entry] from the start, replacing whatever is playing. */
    fun play(entry: FsEntry) {
        if (entry.dir) return
        drop(releaseEngine = true)
        val path = entry.path
        currentPath = path
        _state.value = PlayerUi(entry.name, path, playing = false, preparing = true, 0, 0)
        scope.launch {
            val result = withContext(prepareDispatcher) {
                val prepped = CompletableDeferred<Pair<Long, String?>>()
                engine.onCompletion = { onTrackEnded() }
                engine.prepare(
                    resolvePath(path),
                    onReady = { duration -> prepped.complete(duration to null) },
                    onError = { message -> prepped.complete(0 to message) },
                )
                prepped.await()
            }
            // A newer play() or stop() arrived while preparing, this engine
            // was already released; drop the stale result.
            if (currentPath != path) return@launch
            if (result.second != null) {
                onError("Can't play \"${entry.name}\": ${result.second}")
                drop(releaseEngine = true)
                return@launch
            }
            holdFocus()
            _state.value = _state.value?.copy(
                preparing = false, playing = true, durationMs = result.first,
            )
            engine.start()
            startTicker()
        }
    }

    fun togglePause() {
        val s = _state.value ?: return
        if (s.preparing) return
        if (s.playing) {
            engine.pause()
            _state.value = s.copy(playing = false)
            ticker?.cancel()
        } else {
            holdFocus()
            engine.start()
            _state.value = s.copy(playing = true)
            startTicker()
        }
    }

    /** Pause without tearing down the track (focus loss, app left foreground). */
    fun pause() {
        val s = _state.value ?: return
        if (s.playing && !s.preparing) {
            engine.pause()
            ticker?.cancel()
            _state.value = s.copy(playing = false)
        }
    }

    /** Scrub the track; keeps playing state as-is. */
    fun seekTo(ms: Long) {
        val s = _state.value ?: return
        val clamped = ms.coerceIn(0, s.durationMs)
        engine.seekTo(clamped)
        _state.value = s.copy(positionMs = clamped)
    }

    /** The X button: stop playback and dismiss the player. */
    fun stop() = drop(releaseEngine = true)

    /** Stop when an operation (delete/move) removes the playing file. */
    fun stopIfPlaying(paths: Collection<String>) {
        if (currentPath != null && currentPath in paths) drop(releaseEngine = true)
    }

    /** A rename moved the playing file: keep playback, refresh identity. */
    fun onEntryRenamed(oldPath: String, newPath: String, newName: String) {
        if (currentPath == oldPath) {
            currentPath = newPath
            _state.value = _state.value?.copy(path = newPath, name = newName)
        }
    }

    private fun onTrackEnded() {
        // Natural end of track: show the full duration, stop the ticker.
        ticker?.cancel()
        val s = _state.value ?: return
        _state.value = s.copy(playing = false, positionMs = s.durationMs)
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (true) {
                delay(500)
                val s = _state.value ?: break
                if (!s.playing) break
                _state.value = s.copy(positionMs = engine.currentPositionMs())
            }
        }
    }

    /** Re-request focus for a fresh or resumed track; only an abandoned-when-held
     *  focus keeps the AudioManager balanced. */
    private fun holdFocus() {
        focus?.request()
        focusHeld = true
    }

    private fun drop(releaseEngine: Boolean) {
        ticker?.cancel()
        ticker = null
        if (releaseEngine) {
            if (focusHeld) focus?.abandon()
            focusHeld = false
            engine.release()
        }
        currentPath = null
        _state.value = null
    }
}
