package org.amicoscript.phase0

import androidx.annotation.StringRes

// Presentation order only. Editing models.json would invalidate installed packs and paused runs.
internal enum class ModelGuide(
    val id: String, val displayName: String, @StringRes val useCase: Int, @StringRes val detail: Int,
) {
    Base("whisper-base-q5_1", "Whisper Base", R.string.guide_base, R.string.guide_base_detail),
    Small("whisper-small-q5_1", "Whisper Small", R.string.guide_small, R.string.guide_small_detail),
    Parakeet("parakeet-v3-int8", "Parakeet", R.string.guide_parakeet, R.string.guide_parakeet_detail),
    Cohere("cohere-transcribe-2-nano-q4", "Cohere Transcribe 2 Nano", R.string.guide_cohere, R.string.guide_cohere_detail);

    companion object {
        fun forId(id: String) = entries.firstOrNull { it.id == id }
    }
}

internal fun List<Model>.inGuideOrder() = sortedBy { it.guide?.ordinal ?: Int.MAX_VALUE }
internal val Model.guide get() = ModelGuide.forId(id)
internal val Model.displayName get() = guide?.displayName ?: label
