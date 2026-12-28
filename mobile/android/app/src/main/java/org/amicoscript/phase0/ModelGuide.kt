package org.amicoscript.phase0

import androidx.annotation.StringRes

// Presentation order only. Editing models.json would invalidate installed packs and paused runs.
internal enum class ModelGuide(
    val id: String, val displayName: String, @StringRes val useCase: Int, @StringRes val limit: Int,
    /** One minute of audio on the Redmi 10 in BENCHMARKS.md. */
    @StringRes val time: Int,
) {
    Base("whisper-base-q5_1", "Whisper Base", R.string.guide_base, R.string.guide_base_limit, R.string.guide_base_time),
    Small("whisper-small-q5_1", "Whisper Small", R.string.guide_small, R.string.guide_small_limit, R.string.guide_small_time),
    Parakeet("parakeet-v3-int8", "Parakeet", R.string.guide_parakeet, R.string.guide_parakeet_limit, R.string.guide_parakeet_time),
    Cohere("cohere-transcribe-2-nano-q4", "Cohere Transcribe 2 Nano", R.string.guide_cohere, R.string.guide_cohere_limit, R.string.guide_cohere_time);

    companion object {
        fun forId(id: String) = entries.firstOrNull { it.id == id }
    }
}

internal fun recommendedModelGuide(totalBytes: Long, freeBytes: Long, baseBytes: Long, parakeetBytes: Long): ModelGuide {
    // Android reports usable RAM: 6 GB phones report about 5.3–5.8 GB, while 4 GB phones report less than 4 GB.
    if (totalBytes < 5_000_000_000L) return ModelGuide.Base
    return if (hasModelSpace(freeBytes, baseBytes) && !hasModelSpace(freeBytes, parakeetBytes)) ModelGuide.Base else ModelGuide.Parakeet
}

internal fun List<Model>.inGuideOrder() = sortedBy { it.guide?.ordinal ?: Int.MAX_VALUE }
internal val Model.guide get() = ModelGuide.forId(id)
internal val Model.displayName get() = guide?.displayName ?: label
