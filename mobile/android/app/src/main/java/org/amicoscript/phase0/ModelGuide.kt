package org.amicoscript.phase0

import androidx.annotation.StringRes

// Presentation order only. Editing models.json would invalidate installed packs and paused runs.
internal enum class ModelGuide(
    val id: String, val displayName: String, @StringRes val useCase: Int, @StringRes val limit: Int,
    /** One minute of audio on the Redmi 10 in BENCHMARKS.md. */
    @StringRes val time: Int,
    /** The closed row in Models. */
    @StringRes val brief: Int,
    /** The open row in Models, under [brief]. */
    @StringRes val detail: Int = useCase, @StringRes val detailLimit: Int = limit,
    /** One more line in the open row. */
    @StringRes val detailNote: Int? = null,
    val shortName: String = displayName,
    /** The version that brought it, which marks it as new. */
    val release: Int? = null,
) {
    Base("whisper-base-q5_1", "Whisper Base", R.string.guide_base, R.string.guide_base_limit, R.string.guide_base_time, R.string.guide_base_brief),
    Tiny("tinyasr-en-es-it-pt", "TinyASR", R.string.guide_tiny, R.string.guide_tiny_limit, R.string.guide_tiny_time, R.string.guide_tiny_brief,
        detailLimit = R.string.guide_tiny_detail_limit, detailNote = R.string.guide_tiny_note, release = 30),
    Small("whisper-small-q5_1", "Whisper Small", R.string.guide_small, R.string.guide_small_limit, R.string.guide_small_time, R.string.guide_small_brief,
        R.string.guide_small_detail, R.string.guide_small_detail_limit),
    Parakeet("parakeet-v3-int8", "Parakeet", R.string.guide_parakeet, R.string.guide_parakeet_limit, R.string.guide_parakeet_time, R.string.guide_parakeet_brief),
    Cohere("cohere-transcribe-2-nano-q4", "Cohere Transcribe 2 Nano", R.string.guide_cohere, R.string.guide_cohere_limit, R.string.guide_cohere_time,
        R.string.guide_cohere_brief, shortName = "Cohere Transcribe 2");

    companion object {
        fun forId(id: String) = entries.firstOrNull { it.id == id }
    }
}

internal fun recommendedModelGuide(totalBytes: Long, freeBytes: Long, baseBytes: Long, parakeetBytes: Long): ModelGuide {
    // Android excludes reserved RAM; 7 GB reported leaves room for 8 GB phones without including 6 GB phones.
    if (totalBytes < 7_000_000_000L) return ModelGuide.Base
    return if (hasModelSpace(freeBytes, baseBytes) && !hasModelSpace(freeBytes, parakeetBytes)) ModelGuide.Base else ModelGuide.Parakeet
}

internal fun List<Model>.inGuideOrder() = sortedBy { it.guide?.ordinal ?: Int.MAX_VALUE }
/** What to download, with the models [version] brought on top. */
internal fun List<Model>.newestFirst(version: Int) = sortedByDescending { it.isNew(version) }
internal fun Model.isNew(version: Int) = guide?.release == version
internal val Model.guide get() = ModelGuide.forId(id)
internal val Model.displayName get() = guide?.displayName ?: label
