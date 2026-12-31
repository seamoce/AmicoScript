package org.amicoscript.phase0

import java.text.Collator
import java.util.Locale

// whisper.cpp 96ec4d9's g_lang, in token order. Both pinned GGML headers have n_vocab=51865
// (99 languages); Cantonese (token index 99) is only in the newer 100-language vocabulary.
private val whisperLanguages = ("en zh de es ru ko fr ja pt tr pl ca nl ar sv it id hi fi vi he uk el ms cs " +
    "ro da hu ta no th ur hr bg lt la mi ml cy sk te fa lv bn sr az sl kn et mk br eu is hy ne mn bs kk " +
    "sq sw gl mr pa si km sn yo so af oc ka be tg sd gu am yi lo uz fo ht ps tk nn mt sa lb my bo tl mg as tt haw ln ha ba jw su").split(' ')

// The 14 codes in Cohere Nano d99838e's chat template, with IDs from ONNX 772ddbc's tokenizer.json.
private val cohereLanguageTokens = mapOf(
    "ar" to 28, "de" to 76, "el" to 77, "en" to 62, "es" to 169, "fr" to 69, "it" to 97,
    "ja" to 98, "ko" to 110, "nl" to 60, "pl" to 148, "pt" to 149, "vi" to 194, "zh" to 50,
)

// The four languages of the en-es-it-pt weights, also in tinyasr_window.h.
private val tinyLanguages = listOf("en", "it", "es", "pt")

internal fun supportedSpokenLanguages(model: String?): List<String> = when (model) {
    ModelGuide.Base.id, ModelGuide.Small.id -> whisperLanguages
    ModelGuide.Cohere.id -> cohereLanguageTokens.keys.toList()
    ModelGuide.Tiny.id -> tinyLanguages
    else -> emptyList()
}

/** Null is automatic. A model change discards an unsupported choice, not just its display. */
internal fun spokenLanguageFor(model: String?, language: String?): String? =
    language?.takeIf { it in supportedSpokenLanguages(model) }

/** ▁ <|startofcontext|> <|startoftranscript|> <|pnc|> <|verbatim|>, then the language token. */
internal fun coherePrompt(language: String?) =
    intArrayOf(13764, 7, 4, 5, 221, if (language == null) 21 /* <|unklang|> */ else cohereLanguageTokens.getValue(language))

internal fun spokenLanguageName(code: String, locale: Locale): String =
    Locale.forLanguageTag(if (code == "jw") "jv" else code).getDisplayLanguage(locale)
        .replaceFirstChar { it.titlecase(locale) }

internal fun orderedSpokenLanguages(codes: List<String>, locale: Locale): List<String> {
    val preferred = listOf(if (locale.language == "jv") "jw" else locale.language, "it", "en").distinct().filter { it in codes }
    val order = Collator.getInstance(locale)
    return preferred + (codes - preferred.toSet()).sortedWith(compareBy(order) { spokenLanguageName(it, locale) })
}
