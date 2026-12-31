package org.amicoscript.phase0

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

internal enum class ExampleOfferPresentation { Hidden, Asking, Waiting, Closing }
internal enum class ExampleReaderLoad { Loading, Ready, Failed, Replaced }

/** A successful store write isn't a loaded reader. Only the snapshot for this selection can finish the handoff. */
internal fun ExampleAnswer.Opening.readerLoad(snapshot: Selection, clip: String?, run: String?, loadFailed: Boolean,
                                              replaced: Boolean = false): ExampleReaderLoad = when {
    replaced -> ExampleReaderLoad.Replaced
    snapshot != selection -> ExampleReaderLoad.Loading
    loadFailed || clip != selection.clip || run != selection.run -> ExampleReaderLoad.Failed
    else -> ExampleReaderLoad.Ready
}

internal data class ExampleOfferWindow(val eligible: Boolean, val welcomed: Boolean, val empty: Boolean,
                                       val library: Boolean, val interrupted: Boolean) {
    val available get() = eligible && welcomed && empty && library && !interrupted

    fun presentation(opened: Boolean, answer: ExampleAnswer, reader: ExampleReaderLoad? = null): ExampleOfferPresentation = when (answer) {
        ExampleAnswer.Awaiting, ExampleAnswer.Failed -> if (opened && available) ExampleOfferPresentation.Asking else ExampleOfferPresentation.Hidden
        ExampleAnswer.Saving -> ExampleOfferPresentation.Waiting
        is ExampleAnswer.Opening -> if (reader == null || reader == ExampleReaderLoad.Loading)
            ExampleOfferPresentation.Waiting else ExampleOfferPresentation.Closing
        ExampleAnswer.Declined -> ExampleOfferPresentation.Closing
        ExampleAnswer.Answered -> ExampleOfferPresentation.Hidden
    }

    /** Network transfer can carry on behind the library; local setup must finish first. */
    fun ready(libraryFree: Boolean, calm: Boolean, preparation: Preparation?) = available && libraryFree && calm &&
        (preparation !is Preparation.Working || preparation.online && !preparation.loading && !preparation.canceling)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExampleOfferSheet(italianAudio: Boolean, presentation: ExampleOfferPresentation, failed: Boolean,
                               decline: () -> Unit, accept: () -> Unit, closed: () -> Unit, notice: @Composable (Modifier) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val answering = presentation != ExampleOfferPresentation.Asking
    var accepted by rememberSaveable { mutableStateOf(false) }
    val adding = accepted && answering // "No, thanks" saves too, but adds nothing.
    val waiting by rememberUpdatedState(presentation == ExampleOfferPresentation.Waiting)
    val latestClosed by rememberUpdatedState(closed)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !waiting })
    LaunchedEffect(presentation, failed) {
        if (presentation == ExampleOfferPresentation.Closing) {
            // A gesture or anchor change may interrupt hide(). Still remove the dialog, unless the screen itself was disposed.
            supervisorScope { launch { sheet.hide() }.join() }
            latestClosed()
        } else if (failed && !sheet.isVisible) {
            // Android can have slid the sheet away before it asks us to save a dismissal.
            sheet.show()
        }
    }
    ModalBottomSheet(onDismissRequest = { if (!answering) decline() }, sheetState = sheet,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !answering),
        containerColor = colors.surface, scrimColor = colors.scrim.copy(alpha = .32f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        SheetBars()
        Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                Text(stringResource(R.string.example_offer_title), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(if (italianAudio) R.string.example_offer_interview else R.string.example_offer_call),
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.example_offer_offline), Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            // The sheet has its own window. Keep notices above the words, not under its scrim or over the buttons.
            notice(Modifier.matchParentSize().clipToBounds())
        }
        val wide = phoneLandscape()
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = if (wide) 12.dp else 20.dp,
            bottom = if (wide) 8.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val add = cobaltButton()
            Button(onClick = { accepted = true; accept() }, enabled = !answering, modifier = Modifier.fillMaxWidth().heightIn(min = if (wide) 48.dp else 56.dp),
                colors = if (adding) add.copy(disabledContainerColor = add.containerColor, disabledContentColor = add.contentColor) else add) {
                Crossfade(adding, animationSpec = tween(200), label = "Adding the example") { AddExampleLabel(it) }
            }
            TextButton(onClick = { accepted = false; decline() }, enabled = !answering, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.example_offer_no))
            }
        }
    }
}

/** The audio takes a few seconds to prepare. The ring shows that the tap was heard; without animations the words say it alone. */
@Composable
private fun AddExampleLabel(adding: Boolean) {
    val still by produceState(true) { value = motionOff() }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (adding && !still) CircularProgressIndicator(Modifier.size(20.dp).clearAndSetSemantics { }, color = LocalContentColor.current, strokeWidth = 2.dp)
        Text(stringResource(if (adding) R.string.example_offer_adding else R.string.example_offer_add),
            if (adding) Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite } else Modifier, textAlign = TextAlign.Center)
    }
}
