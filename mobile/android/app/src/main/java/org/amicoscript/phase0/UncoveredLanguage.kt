package org.amicoscript.phase0

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import org.json.JSONObject
import java.util.Locale

/** Seconds of voice long enough to name a language, and those in each language the model does not have. */
internal data class HeardVoice(val seconds: Double, val unknown: Map<String, Double> = emptyMap()) {
    operator fun plus(other: HeardVoice) = HeardVoice(seconds + other.seconds,
        (unknown.keys + other.unknown.keys).associateWith { (unknown[it] ?: 0.0) + (other.unknown[it] ?: 0.0) })

    fun json() = JSONObject().put("seconds", seconds).put("unknown", JSONObject(unknown))

    companion object {
        fun of(json: JSONObject) = HeardVoice(json.getDouble("seconds"),
            json.getJSONObject("unknown").let { found -> found.keys().asSequence().associateWith(found::getDouble) })
    }
}

/** A language the model does not have, spoken in some of the recording or in most of it. */
internal data class UncoveredLanguage(val code: String, val most: Boolean)

/** On real Italian and English recordings the detector was wrong for at most 5 seconds in all. */
private const val ENOUGH_SECONDS = 8.0

internal fun uncoveredLanguage(voice: HeardVoice?): UncoveredLanguage? {
    val (code, seconds) = voice?.unknown?.maxByOrNull { it.value } ?: return null
    return if (seconds < ENOUGH_SECONDS) null else UncoveredLanguage(code, most = seconds >= voice.seconds / 2)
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
