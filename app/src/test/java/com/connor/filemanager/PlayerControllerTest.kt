package com.connor.filemanager

import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.play.FocusController
import com.connor.filemanager.play.MediaEngine
import com.connor.filemanager.play.PlayerController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PlayerController state machine against a fake engine: replace-track,
 *  pause/resume, seek, stop-on-delete, error surfacing, focus loss, and the
 *  position ticker. Pure JVM, no MediaPlayer. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerControllerTest {

    private class FakeMediaEngine : MediaEngine {
        var duration = 5_000L
        var failWith: String? = null
        var released = false
        var prepares = 0
        var starts = 0
        var pauses = 0
        val seeks = mutableListOf<Long>()
        var position = 0L
        override var onCompletion: (() -> Unit)? = null

        // Like AndroidMediaEngine, a prepare after release starts a fresh
        // playback session (the controller drops the engine between tracks).
        override fun prepare(
            path: String,
            onReady: (durationMs: Long) -> Unit,
            onError: (message: String) -> Unit,
        ) {
            prepares++
            failWith?.let { onError(it); return }
            onReady(duration)
        }

        override fun start() { starts++ }
        override fun pause() { pauses++ }
        override fun currentPositionMs(): Long = position
        override fun seekTo(ms: Long) { seeks += ms; position = ms }
        override fun release() { released = true }
    }

    private class FakeFocus : FocusController {
        var requests = 0
        var abandons = 0
        override var onLoss: (() -> Unit)? = null
        override fun request(): Boolean { requests++; return true }
        override fun abandon() { abandons++ }
    }

    private fun entry(name: String) = FsEntry(
        name = name, path = "/Music/$name", dir = false,
        size = 100, mtimeMs = 0,
    )

    // Unconfined scope + dispatcher: play() runs its whole prepare inline, so
    // state assertions need no scheduler pump; only the ticker needs explicit
    // advanceTimeBy (advanceUntilIdle would spin on the delay loop forever).
    private fun TestScope.controller(
        engine: FakeMediaEngine,
        focus: FakeFocus? = null,
        errors: MutableList<String> = mutableListOf(),
    ): PlayerController {
        val d = UnconfinedTestDispatcher(testScheduler)
        return PlayerController(
            // backgroundScope: the position ticker stays alive while a track
            // "plays" and must not block runTest completion.
            scope = backgroundScope + d,
            engine = engine,
            focus = focus,
            onError = { errors += it },
            prepareDispatcher = d,
            resolvePath = { it },
        )
    }

    @Test
    fun `play prepares and starts the track`() = runTest {
        val engine = FakeMediaEngine()
        val ctrl = controller(engine)
        assertNull(ctrl.state.value)

        ctrl.play(entry("a.wav"))
        val s = ctrl.state.value!!
        assertTrue(s.playing)
        assertFalse(s.preparing)
        assertEquals("/Music/a.wav", s.path)
        assertEquals(5_000L, s.durationMs)
        assertEquals(1, engine.starts)
    }

    @Test
    fun `togglePause pauses and resumes`() = runTest {
        val engine = FakeMediaEngine()
        val ctrl = controller(engine)
        ctrl.play(entry("a.wav"))

        ctrl.togglePause()
        assertFalse(ctrl.state.value!!.playing)
        assertEquals(1, engine.pauses)

        ctrl.togglePause()
        assertTrue(ctrl.state.value!!.playing)
        assertEquals(2, engine.starts)
    }

    @Test
    fun `playing another file replaces the track`() = runTest {
        val engine = FakeMediaEngine()
        val ctrl = controller(engine)
        ctrl.play(entry("a.wav"))
        assertEquals(1, engine.prepares)

        ctrl.play(entry("b.wav"))
        val s = ctrl.state.value!!
        assertEquals("/Music/b.wav", s.path)
        assertEquals("b.wav", s.name)
        assertTrue(s.playing)
        assertEquals(0L, s.positionMs)
        assertEquals(2, engine.prepares)
        // The old track's engine was dropped before preparing the new one.
        assertTrue(engine.released)
    }

    @Test
    fun `seek clamps to the track and updates position`() = runTest {
        val engine = FakeMediaEngine()
        val ctrl = controller(engine)
        ctrl.play(entry("a.wav"))

        ctrl.seekTo(2_000)
        assertEquals(listOf(2_000L), engine.seeks)
        assertEquals(2_000L, ctrl.state.value!!.positionMs)

        ctrl.seekTo(99_000)
        assertEquals(5_000L, ctrl.state.value!!.positionMs)
    }

    @Test
    fun `ticker advances position from the engine while playing`() = runTest {
        val engine = FakeMediaEngine()
        val ctrl = controller(engine)
        ctrl.play(entry("a.wav"))

        engine.position = 1_200
        advanceTimeBy(501)
        assertEquals(1_200L, ctrl.state.value!!.positionMs)

        // Paused: the ticker stops, position freezes at the engine value.
        ctrl.togglePause()
        engine.position = 4_000
        advanceTimeBy(2_000)
        assertEquals(1_200L, ctrl.state.value!!.positionMs)
    }

    @Test
    fun `stop dismisses the player and abandons focus`() = runTest {
        val engine = FakeMediaEngine()
        val focus = FakeFocus()
        val ctrl = controller(engine, focus)
        ctrl.play(entry("a.wav"))

        ctrl.stop()
        assertNull(ctrl.state.value)
        assertTrue(engine.released)
        assertEquals(1, focus.abandons)
    }

    @Test
    fun `stopIfPlaying matches only the playing path`() = runTest {
        val engine = FakeMediaEngine()
        val ctrl = controller(engine)
        ctrl.play(entry("a.wav"))

        ctrl.stopIfPlaying(listOf("/Music/other.wav"))
        assertNotNull(ctrl.state.value)

        ctrl.stopIfPlaying(listOf("/Music/a.wav"))
        assertNull(ctrl.state.value)
        assertTrue(engine.released)
    }

    @Test
    fun `prepare failure surfaces an error and dismisses the player`() = runTest {
        val engine = FakeMediaEngine().apply { failWith = "corrupt" }
        val errors = mutableListOf<String>()
        val ctrl = controller(engine, errors = errors)
        ctrl.play(entry("a.wav"))

        assertNull(ctrl.state.value)
        assertEquals(listOf("Can't play \"a.wav\": corrupt"), errors)
    }

    @Test
    fun `focus loss pauses playback`() = runTest {
        val engine = FakeMediaEngine()
        val focus = FakeFocus()
        val ctrl = controller(engine, focus)
        ctrl.play(entry("a.wav"))
        assertTrue(ctrl.state.value!!.playing)

        focus.onLoss?.invoke()
        assertFalse(ctrl.state.value!!.playing)
    }

    @Test
    fun `natural track end stops the ticker at full duration`() = runTest {
        val engine = FakeMediaEngine()
        val ctrl = controller(engine)
        ctrl.play(entry("a.wav"))

        engine.onCompletion?.invoke()
        val s = ctrl.state.value!!
        assertFalse(s.playing)
        assertEquals(5_000L, s.positionMs)
    }

    @Test
    fun `rename keeps playback alive under the new identity`() = runTest {
        val engine = FakeMediaEngine()
        val ctrl = controller(engine)
        ctrl.play(entry("a.wav"))

        ctrl.onEntryRenamed("/Music/a.wav", "/Music/b.wav", "b.wav")
        val s = ctrl.state.value!!
        assertTrue(s.playing)
        assertEquals("/Music/b.wav", s.path)
        assertEquals("b.wav", s.name)
    }
}
