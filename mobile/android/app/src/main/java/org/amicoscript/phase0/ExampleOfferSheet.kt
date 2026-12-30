package org.amicoscript.phase0

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
            Button(onClick = accept, enabled = !answering, modifier = Modifier.fillMaxWidth().heightIn(min = if (wide) 48.dp else 56.dp),
                colors = cobaltButton()) { Text(stringResource(R.string.example_offer_add)) }
            TextButton(onClick = decline, enabled = !answering, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.example_offer_no))
            }
        }
    }
}
