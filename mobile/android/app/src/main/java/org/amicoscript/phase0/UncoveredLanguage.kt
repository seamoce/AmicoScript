package org.amicoscript.phase0

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import org.json.JSONObject
import java.util.Locale

/** A phrase in the audio of a window, with its seconds of [voice]. [unknown] is a language the model does not have. */
internal data class HeardPhrase(val start: Double, val end: Double, val voice: Double, val unknown: String? = null, val sure: Boolean = false)

/** Only the part the window owns: its neighbours hear the seconds around it too, and would count them again. */
internal fun heardVoice(phrases: List<HeardPhrase>, window: Window): HeardVoice? = phrases.mapNotNull { phrase ->
    val inside = minOf(window.readStart + phrase.end, window.end) - maxOf(window.readStart + phrase.start, window.start)
    if (inside <= 0) return@mapNotNull null
    val seconds = phrase.voice * inside / (phrase.end - phrase.start)
    HeardVoice(seconds, if (phrase.unknown == null) emptyMap() else mapOf(phrase.unknown to ForeignVoice(seconds, if (phrase.sure) seconds else 0.0)))
}.reduceOrNull(HeardVoice::plus)

/** Seconds that sound like one language, and those among them where the detector is almost certain. */
internal data class ForeignVoice(val seconds: Double, val sure: Double) {
    operator fun plus(other: ForeignVoice) = ForeignVoice(seconds + other.seconds, sure + other.sure)
}

/** Seconds of voice long enough to name a language, and those in each language the model does not have. */
internal data class HeardVoice(val seconds: Double, val unknown: Map<String, ForeignVoice> = emptyMap()) {
    operator fun plus(other: HeardVoice) = HeardVoice(seconds + other.seconds, (unknown.keys + other.unknown.keys)
        .associateWith { listOfNotNull(unknown[it], other.unknown[it]).reduce(ForeignVoice::plus) })

    fun json() = JSONObject().put("seconds", seconds).put("foreign", JSONObject(unknown.mapValues { (_, voice) ->
        JSONObject().put("seconds", voice.seconds).put("sure", voice.sure)
    }))

    companion object {
        fun of(json: JSONObject) = HeardVoice(json.getDouble("seconds"), json.getJSONObject("foreign").let { found ->
            found.keys().asSequence().associateWith { code -> found.getJSONObject(code).let { ForeignVoice(it.getDouble("seconds"), it.getDouble("sure")) } }
        })
    }
}

/** A language the model does not have, spoken in some of the recording or in most of it. */
internal data class UncoveredLanguage(val code: String, val most: Boolean)

/** Only certain seconds show the notice: English with an accent can sound like German for whole sentences. */
private const val ENOUGH_SECONDS = 8.0

internal fun uncoveredLanguage(voice: HeardVoice?): UncoveredLanguage? {
    val (code, foreign) = voice?.unknown?.maxByOrNull { it.value.sure } ?: return null
    return if (foreign.sure < ENOUGH_SECONDS) null else UncoveredLanguage(code, most = foreign.seconds >= voice.seconds / 2)
}

/** The first of these models that reads [language]. Parakeet only where the app recommends it, because of its memory. */
internal fun modelReading(language: String, models: List<String>, roomy: Boolean): String? =
    listOfNotNull(ModelGuide.Parakeet.takeIf { roomy }, ModelGuide.Small, ModelGuide.Base).map(ModelGuide::id)
        .firstOrNull { it in models && language in if (it == ModelGuide.Parakeet.id) parakeetLanguages else supportedSpokenLanguages(it) }

// The 25 languages of parakeet-tdt-0.6b-v3's model card. It picks them by itself, so they are not a choice for the user.
private val parakeetLanguages = "bg hr cs da nl en et fi fr de el hu it lv lt mt pl pt ro sk sl es sv ru uk".split(' ')

@Composable
internal fun languageNotice(found: UncoveredLanguage, accept: () -> Unit, dismiss: () -> Unit): ReaderInvite {
    val locale = LocalConfiguration.current.locales[0]
    // In a sentence Italian writes languages in lower case, English does not. Java gives each its own form.
    val name = Locale.forLanguageTag(found.code).getDisplayLanguage(locale)
    return ReaderInvite(stringResource(if (found.most) R.string.language_notice_most else R.string.language_notice_some, name),
        stringResource(if (found.most) R.string.language_notice_most_detail else R.string.language_notice_some_detail),
        stringResource(R.string.language_notice_action), stringResource(R.string.model_invite_dismiss), accept, dismiss)
}
