package org.amicoscript.phase0

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

internal const val PHRASE_MILLIS = 7_000L

/** The plain status comes first. Pausing says only that. */
internal fun waitingPool(status: String, more: List<String>, pausing: Boolean) = if (pausing) listOf(status) else listOf(status) + more

/**
 * The status in changing words. TalkBack skips it: the wave already carries the true status, and nothing is announced.
 * With animations off it stays the plain status, and it stands still while the screen is in the background.
 */
@Composable
internal fun WaitingPhrase(status: String, pausing: Boolean, separating: Boolean, preparing: Boolean, modifier: Modifier = Modifier) {
    val preparingMore = stringArrayResource(R.array.waiting_preparing)
    val transcribingMore = stringArrayResource(R.array.waiting_transcribing)
    val separatingMore = stringArrayResource(R.array.waiting_separating)
    val pool = waitingPool(status, when {
        separating -> separatingMore
        preparing -> preparingMore
        else -> transcribingMore
    }.asList(), pausing)
    var shown by remember(pool) { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(pool, owner) {
        if (pool.size < 2 || motionOff()) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(PHRASE_MILLIS)
                shown = (shown + 1) % pool.size
            }
        }
    }
    // Every phrase takes its room unseen, so the height never changes, even with the largest text.
    val every = listOf(status, stringResource(R.string.pausing)) + preparingMore + transcribingMore + separatingMore
    Box(modifier.fillMaxWidth().clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        every.forEach { Phrase(it, Modifier.alpha(0f)) }
        Crossfade(pool[shown], animationSpec = tween(200), label = "waiting phrase") { Phrase(it) }
    }
}

@Composable
private fun Phrase(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
