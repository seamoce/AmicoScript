package org.amicoscript.phase0

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Foreground, explicit requests only. Shares the existing model/audio operation lock. */
internal class LocalVoiceIdentity(private val app: PhaseApp) {
    private val profiles by lazy { VoiceProfiles(app.noBackupFilesDir) }
    private val model get() = app.models.get(SPEAKER_MODEL).identityRevision()

    sealed interface Result {
        data class Suggested(val profile: VoiceProfile) : Result
        data object Remembered : Result
        data object Neutral : Result
        data object Failed : Result
    }

    suspend fun compare(clip: Clip, labels: SpeakerLabels, voice: String): Result = request {
        if (voice in labels.names) return@request Result.Neutral
        val revision = model
        val candidates = profiles.candidates(revision)
        if (candidates.isEmpty()) return@request Result.Neutral
        val evidence = app.models.identityEvidence(clip, labels, voice)
        val match = suggestIdentity(evidence, candidates, revision, IdentityPolicy.experimental)
        if (match == null || !labels.canSuggestIdentity(voice, match.name)) Result.Neutral else Result.Suggested(match)
    }

    suspend fun remember(clip: Clip, labels: SpeakerLabels, voice: String): Result = request {
        val name = labels.names[voice]?.takeIf(String::isNotBlank) ?: return@request Result.Neutral
        val evidence = app.models.identityEvidence(clip, labels, voice) ?: return@request Result.Neutral
        currentCoroutineContext().ensureActive()
        if (!app.visible) return@request Result.Neutral
        profiles.enroll(name, model, evidence)
        Result.Remembered
    }

    suspend fun roster(): List<VoiceProfile>? = manage { profiles.roster() }
    suspend fun rename(profile: VoiceProfile, name: String): Boolean = manage { profiles.rename(profile.id, name) } != null
    suspend fun forget(profile: VoiceProfile): Boolean = manage { profiles.forget(profile.id) } != null
    fun compatible(profile: VoiceProfile): Boolean = profile.model == model

    private suspend fun <T> manage(action: () -> T): T? = withContext(Dispatchers.IO) {
        if (!BuildConfig.VOICE_IDENTITY_PROTOTYPE) return@withContext null
        try { action() } catch (_: Exception) { null }
    }

    private suspend fun request(action: suspend () -> Result): Result {
        if (!BuildConfig.VOICE_IDENTITY_PROTOTYPE || !app.visible) return Result.Failed
        val token = app.claim("voice-identity", app.getString(R.string.identity_working)) ?: return Result.Failed
        return try {
            withContext(Dispatchers.IO) { action() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.Failed
        } catch (_: LinkageError) {
            Result.Failed
        } finally { app.release(token) }
    }
}
