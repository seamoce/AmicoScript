package org.amicoscript.phase0

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How long the line stands still, at most, for the test of a new model. */
internal const val MODEL_TEST_MS = 10 * 60 * 1000L

/** What the queue reads from the disk to choose. Never called on the main thread, except [deleted]. */
internal interface QueueFacts {
    /** False when there is nothing left to do for it, and null when that cannot be told now. */
    fun useful(entry: Waiting): Boolean?
    fun ready(model: String): Boolean
    /** Not for a recording that cannot be read. */
    fun deleted(clip: String): Boolean
}

/** What Android must do when the turn changes. Called on the main thread. */
internal interface TurnChanges {
    /** The line stands still for a model to be tested, for [limitMs] at most. */
    fun resting(limitMs: Long)
    fun took(turn: Turn)
}

/** One recording at work. [id] holds the transcription slot. */
internal data class Turn(val id: String, val request: Waiting)

/**
 * The only one that decides which recording is transcribed, and when. With nothing running, only a visible app can [start] the Android
 * service. From then on the service goes through the line by itself with its [QueueRun], and needs no new start, which Android refuses in
 * the background.
 *
 * [start] and [testing] are asked each time: whether the service could be started for a turn, and whether a downloaded model waits for its test.
 */
internal class TranscriptionQueue(private val line: RecordingQueue, private val slots: WorkSlots, private val facts: QueueFacts,
                                  private val start: (String) -> Boolean, private val testing: () -> Flow<Boolean>, private val freed: () -> Unit,
                                  private val main: CoroutineDispatcher = Dispatchers.Main.immediate, private val disk: CoroutineDispatcher = Dispatchers.IO) {
    enum class Answer { Started, /** In line behind something else, or held by the pause. */ InLine, /** The line could not be saved. */ Refused }

    val state: StateFlow<QueueState> get() = line.state
    /** Claimed, but not yet in the hands of the service. */
    private var claimed: Turn? = null

    fun add(request: Waiting) = line.add(request)
    fun drop(clip: String) = line.drop(clip)
    fun choose(model: String, clip: String? = null) = line.choose(model, clip)

    /** Starts now if it can, or goes in line. [starting] comes before the service, so the person is there when the new version appears. */
    fun ask(request: Waiting, visible: Boolean, starting: () -> Unit = {}): Answer {
        val turn = if (visible && state.value.startsNow(request.clip, running = !slots.canTranscribe)) claim(request) else null
        if (turn == null) return if (line.add(request)) Answer.InLine else Answer.Refused
        starting()
        if (launch(turn)) line.resume()
        return Answer.Started
    }

    /** Goes on from where the user paused, and then with the rest of the line. */
    fun resume() {
        if (slots.transcription.value != null) return
        val turn = state.value.unfinished?.let(::claim)
        if (turn == null || launch(turn)) line.resume()
    }

    /** Starts what waits whenever the app is visible and nothing else is in the way. [changes] says that the library or the models may have changed. */
    suspend fun watch(visibility: StateFlow<Boolean>, changes: Flow<*>) {
        var visiting = false
        combine(visibility, slots.operation, slots.transcription, changes, state) { visible, _, _, _, _ -> visible }.collect { visible ->
            // Only on the way in: in the background the service still goes by what it already tried.
            if (visible && !visiting) line.tried.clear()
            visiting = visible
            if (!visible || !slots.canTranscribe || state.value.waiting.isEmpty()) return@collect
            val next = withContext(disk) { firstReady() } ?: return@collect
            if (!visibility.value) return@collect
            val turn = claim(next) ?: return@collect
            // A failed start should not loop on the release signal. Try again on the next visit.
            line.tried += next.clip
            launch(turn)
        }
    }

    /** For the service just started with [id]. Null if that turn is over, or already taken. */
    @Synchronized fun take(id: String): QueueRun? {
        val turn = claimed?.takeIf { it.id == id && slots.transcription.value?.id == id } ?: return null
        claimed = null
        return QueueRun(turn)
    }

    @Synchronized private fun claim(request: Waiting): Turn? = slots.claimTranscription(request)?.let { Turn(it, request) }?.also { claimed = it }

    private fun launch(turn: Turn): Boolean = start(turn.id).also { if (!it) release(turn.id) }

    private fun release(id: String) { slots.releaseTranscription(id); freed() }

    /** A recording that cannot be read now stays in line without stopping the others. */
    private fun firstReady(): Waiting? = runCatching {
        line.next({ entry -> runCatching { facts.useful(entry) }.getOrNull() }, facts::ready)
    }.getOrNull()

    /** One service on its way through the line, from its start until [end]. What it says here decides what a pause leaves to resume. */
    inner class QueueRun internal constructor(first: Turn) {
        @Volatile var turn = first
            private set
        private val reason = MutableStateFlow<String?>(null)
        /** Why the current recording must stop. */
        val stopped: String? get() = reason.value
        /** What is left to do for the current recording, if it stops now. */
        private var unfinished: Waiting? = first.request
        private var parked: Waiting? = null // Put in front of the line by a pause.

        /** What the screens show. Once it is stopping, nothing else is worth showing. */
        fun update(change: Transcription.() -> Transcription) =
            slots.transcription.update { if (it?.id == turn.id && !it.pausing) it.change() else it }

        /** [version] is on disk and owns recovery from here on, manual or automatic. Null when only its voices were missing. */
        @Synchronized fun started(version: String?) {
            val request = turn.request
            line.started(request)
            unfinished = version?.let { Waiting(request.clip, request.model, Waiting.Kind.Resume, it) }
            if (version != null) update { copy(run = version) }
        }

        /** The transcript is whole. */
        @Synchronized fun completed() { unfinished = null }

        /** Deleted, or transcribed in the meantime. */
        @Synchronized fun skip() { line.drop(turn.request.clip); unfinished = null }

        /** Not tried again by itself. What was saved can be resumed from the recording. */
        fun failed() { line.tried += turn.request.clip }

        /** False when it was already stopping. A pause is saved now: Android can close the app before the decoder lets go. */
        @Synchronized fun stop(why: String): Boolean {
            if (stopsQueue(stopped) || stopped != null && !stopsQueue(why)) return false
            reason.value = why
            if (stopsQueue(why)) {
                parked = unfinished
                line.pause(parked)
            }
            return true
        }

        /** What to do once this recording has let go of its model. Null when the service must end. */
        suspend fun next(changes: TurnChanges): Turn? {
            if (!stopsQueue(stopped)) {
                synchronized(this) { if (!stopsQueue(stopped)) unfinished = null }
                letTheNewModelIn(changes)
            }
            val following = if (stopsQueue(stopped)) null else withContext(disk) { firstReady() }
            // Read outside the lock: a pause on the main thread must not wait for the disk.
            if (turn.request.clip.let(facts::deleted)) completed()
            // On the main thread, like every pause: a tap finds either the old turn or the new one, never half of each.
            return withContext(main) { pass(following)?.also(changes::took) }
        }

        @Synchronized private fun pass(following: Waiting?): Turn? {
            if (stopsQueue(stopped)) {
                // Before the claim ends, so nothing else can start in between. The decoder may have gone further since the pause.
                val rest = unfinished
                parked?.takeIf { it != rest }?.let(line::forget)
                line.pause(rest)
                return null
            }
            val id = slots.passTranscription(turn.id, following ?: return null) ?: return null
            reason.value = null
            unfinished = following
            return Turn(id, following).also { turn = it }
        }

        /** A downloaded model waits for its test while anything runs. A long line must not keep it waiting, and some of the line may need it. */
        private suspend fun letTheNewModelIn(changes: TurnChanges) {
            if (!testing().first() || slots.operation.value != null) return
            withContext(main) { changes.resting(MODEL_TEST_MS) }
            slots.pauseBetween(turn.id)
            withTimeoutOrNull(MODEL_TEST_MS) { testing().combine(reason) { test, why -> !test || stopsQueue(why) }.first { it } }
        }

        /** Gives the slot back. The service has nothing more to do. */
        fun end() = release(turn.id)
    }
}
