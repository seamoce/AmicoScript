package org.amicoscript.phase0

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalDragOrCancellation
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

private const val BARS = 39
private const val NIB = .8f
/** The scenes are drawn 312 by 250 dp, then scaled to the room the text leaves. */
private const val SCENE_WIDTH = 312f
private const val SCENE_HEIGHT = 250f
private val levels = List(BARS) { i ->
    ((abs(sin(i * .9f) * .6f + sin(i * 2.3f + 1) * .4f) * (.35f + .65f * abs(sin(i * .21f + .35f)))) * 1.25f).coerceIn(.07f, 1f)
}

/** Places in pixels. [middle] is the centre of the scene. */
private class Stage(val left: Float, val middle: Float, val scale: Float, val dp: Float, val mark: Offset, val markScale: Float) {
    val unit = dp * scale
    val width = SCENE_WIDTH * unit
    fun y(offset: Float) = middle + offset * unit
    /** The wave moves between recording, reading and downloading. */
    fun waveY(at: Float) = if (at <= 1f) y(lerp(-50f, -94f, at)) else y(lerp(-94f, -60f, at - 1))
}

/** The blue, from the whole window down to Record. */
internal fun Introduction.blue(width: Float, height: Float, button: Rect?): Rect =
    if (button == null || timeline[Part.Close] == 0f) Rect(0f, 0f, width, height) else splashShape(width, height, button, timeline[Part.Close])

@OptIn(ExperimentalLayoutApi::class, ExperimentalAnimationApi::class)
@Composable
internal fun Onboarding(
    intro: Introduction, palette: ReadingPalette, revisit: Boolean, model: Model?, preparation: Preparation?, downloadable: Boolean,
    record: () -> Rect?, download: () -> Unit, cancel: () -> Unit, dismiss: () -> Unit, others: () -> Unit, leave: () -> Unit,
    preparationOnly: Boolean = false, active: Boolean = true, readyModelName: String? = null, smallestModelBytes: Long? = null,
    mobileData: () -> Unit = {},
    /** The recording whose voices wait for this model. Its text stays one tap away. */ voicesOf: String? = null,
) {
    val time = intro.timeline
    val step = intro.step
    val destination = intro.navigationStep
    val swiping = intro.swiping
    val controls = active && !swiping
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val density = LocalDensity.current
    val dp = density.density
    val failed = (preparation as? Preparation.Failed)?.takeIf { step == Step.Download }
    val working = preparation as? Preparation.Working
    val waiting = working?.waitingForWifi == true && !working.canceling && step == Step.Download
    val meanwhile = voicesOf != null && working != null && step == Step.Download
    val name = model?.title().orEmpty()
    val bytes = model?.let {
        stringResource(R.string.intro_bytes, Formatter.formatShortFileSize(context, working?.bytes ?: it.bytes), Formatter.formatShortFileSize(context, it.bytes))
    }.orEmpty()
    val status = when {
        working?.canceling == true -> stringResource(R.string.download_canceling)
        working?.loading == true -> stringResource(R.string.model_testing)
        waiting -> null
        working?.stalled == true || working?.queued == true && working.bytes > 0 -> stringResource(R.string.download_notice_queued)
        working?.online == true && working.bytes == 0L -> stringResource(R.string.model_connecting)
        else -> null
    }
    val last = if (revisit) Step.Reread else Step.Model
    fun next() { if (destination in Step.Welcome until last) intro.go(destination + 1) else if (revisit && destination == last) leave() }
    fun previous() {
        when {
            destination == Step.Download -> when {
                failed != null -> dismiss()
                working == null -> intro.go(Step.Model)
                working.online -> leave()
                !working.canceling -> cancel()
            }
            destination == Step.Ready -> leave()
            destination in Step.Record..Step.Model -> intro.go(destination - 1)
            revisit -> leave()
        }
    }
    BackHandler(active && !preparationOnly && (destination >= Step.Record || revisit)) { previous() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { intro.cancelPassage() }

    val scene = remember { SceneLayout() }
    var modelCard by remember { mutableStateOf(Rect.Zero) }
    var welcomeHeight by remember { mutableIntStateOf(0) }
    var messageHeight by remember { mutableIntStateOf(0) }
    var downloadHeight by remember { mutableIntStateOf(0) }
    var footHeight by remember { mutableIntStateOf(0) }
    var actionsHeight by remember { mutableIntStateOf(0) }
    var modelActionsHeight by remember { mutableIntStateOf(0) }

    BoxWithConstraints(Modifier.fillMaxSize()
        .graphicsLayer { alpha = 1 - time[Part.Gone] }
        .drawBehind {
            val close = time[Part.Close]
            val shape = intro.blue(size.width, size.height, record())
            drawRoundRect(lerp(palette.field, cobalt, close), shape.topLeft, shape.size, CornerRadius(if (close == 0f) 0f else shape.minDimension / 2))
        }
        .then(if (preparationOnly || !active) Modifier else Modifier.onboardingSwipe(intro, last))) {
        val safe = WindowInsets.safeDrawing.asPaddingValues()
        val direction = LocalLayoutDirection.current
        val top = safe.calculateTopPadding()
        val bottom = safe.calculateBottomPadding()
        val start = safe.calculateLeftPadding(direction)
        val end = safe.calculateRightPadding(direction)
        val beside = maxWidth > maxHeight && maxHeight < 480.dp
        val room = maxWidth - start - end
        // On its side the phone has the scene on the left and the words on the right.
        val paneWidth = if (beside) room / 2 - 36.dp else minOf(room - 48.dp, 420.dp)
        val paneLeft = if (beside) start + room / 2 + 12.dp else start + (room - paneWidth) / 2
        val under = bottom + if (beside) 8.dp else 24.dp
        val gap = if (beside) 12.dp else 32.dp
        val foot = under + with(density) { footHeight.toDp() } + gap
        val bar = if (preparationOnly) 0.dp else 48.dp
        // After a failure, Later sits between the message and Retry. While waiting for Wi-Fi, mobile data takes its place.
        val later = if (failed != null || waiting || meanwhile) with(density) { actionsHeight.toDp() } else 0.dp
        val tallest = (maxHeight - top - bar - foot).coerceAtLeast(48.dp)
        val messageMin = if (beside) 0.dp else 176.dp
        val words = if (step >= Step.Download) maxOf(messageMin.value * dp, downloadHeight + later.value * dp) else messageHeight.toFloat()

        val sceneTop = (top + if (beside) 0.dp else bar).value * dp
        val sceneBottom = if (beside) (maxHeight - bottom).value * dp else (maxHeight - foot).value * dp - words
        val sceneLeft = if (beside) (start + 24.dp).value * dp else paneLeft.value * dp
        val sceneWidth = paneWidth.value * dp
        val sceneHeight = sceneBottom - sceneTop
        val scale = minOf(1.2f, sceneWidth / (SCENE_WIDTH * dp), sceneHeight / (SCENE_HEIGHT * dp)).coerceAtLeast(.3f)
        val markRoom = if (beside) sceneHeight else (maxHeight - foot).value * dp - welcomeHeight - top.value * dp
        val markScale = (markRoom / (190 * dp)).coerceIn(.3f, 1f)
        val stage = Stage(sceneLeft + (sceneWidth - SCENE_WIDTH * dp * scale) / 2, (sceneTop + sceneBottom) / 2, scale, dp,
            mark = if (beside) Offset(sceneLeft + sceneWidth / 2, (sceneTop + sceneBottom) / 2)
                else Offset(sceneLeft + 68 * dp * markScale, top.value * dp + minOf(140 * dp, markRoom / 2)), markScale)
        // Very large text leaves no room for a picture.
        val drawn = sceneHeight > 90 * dp

        // The local test after the download can take ten seconds: a swell keeps running through the full wave.
        val testing = step == Step.Download && working?.loading == true && !working.canceling
        var swell by remember { mutableFloatStateOf(-1f) }
        LaunchedEffect(testing) {
            swell = -1f
            if (!testing || motionOff()) return@LaunchedEffect
            val from = withFrameNanos { it }
            while (true) withFrameNanos { swell = ((it - from) / 1.8e9f) % 1f * 1.4f - .2f }
        }
        // Keeps its last state while the scene goes, when the preparation is already gone.
        var tested by remember { mutableStateOf(working?.loading == true) }
        var stopping by remember { mutableStateOf(working?.canceling == true) }
        LaunchedEffect(working?.loading, working?.canceling) { working?.let { tested = it.loading; stopping = it.canceling } }
        // A small surprise for the wait: the wave answers a finger. With animations off it stays still.
        val touch = remember { WaveTouch() }
        var playable by remember { mutableStateOf(false) }
        LaunchedEffect(touch) { playable = !motionOff(); if (playable) touch.run() }
        val haptics = LocalHapticFeedback.current
        val context = LocalContext.current
        val feel = remember(context) { WaveHaptics(context) }
        val pulses = remember(feel) { DragPulses(.25f) { from, to -> feel.pulse(levels.tallest(from, to)) } }
        var filling by remember { mutableStateOf(false) }
        LaunchedEffect(working?.bytes) {
            if (working == null || model == null) return@LaunchedEffect
            if (filling && working.bytes >= model.bytes) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            filling = working.bytes < model.bytes
        }
        val phrase by animateFloatAsState(if (tested) 1f else 0f, tween(200), label = "test phrase")
        val resistance = Modifier.graphicsLayer { translationX = -intro.edgePull * 40 * dp }
        if (drawn) Spacer(Modifier.fillMaxSize().then(resistance).drawBehind {
            val reading = if (intro.swiping) time[Part.WaveY].coerceIn(0f, 1f) else if (destination in Step.Write..Step.Download) 1f else 0f
            drawWave(time, stage, reading, swell, touch)
            if (!preparationOnly) drawCard(time, stage, scene, modelCard, colors.surfaceContainerLow, colors.primaryContainer)
        }) else if (!preparationOnly) Spacer(Modifier.fillMaxSize().then(resistance).drawBehind {
            if (time[Part.Model] > .5f) drawCard(time, stage, scene, modelCard, colors.surfaceContainerLow, colors.primaryContainer)
        })
        if (!preparationOnly) Icon(painterResource(R.drawable.ic_amico_mark), null, Modifier.size(160.dp).graphicsLayer {
            val up = time[Part.MarkUp]
            val gather = time[Part.MarkGather]
            val from = Offset(lerp(this@BoxWithConstraints.constraints.maxWidth / 2f, stage.mark.x, up), lerp(this@BoxWithConstraints.constraints.maxHeight / 2f, stage.mark.y, up))
            translationX = lerp(from.x, stage.left + stage.width * NIB, gather) - size.width / 2 - intro.edgePull * 40 * dp
            translationY = lerp(from.y, stage.waveY(0f), gather * gather) - size.height / 2
            lerp(lerp(1f, stage.markScale, up), .06f, gather).let { scaleX = it; scaleY = it }
            alpha = ((1 - gather) * 5).coerceIn(0f, 1f)
        }, tint = Color.White)

        // The picture tells nothing the words do not, so it keeps its proportions and stays out of TalkBack.
        if (drawn) CompositionLocalProvider(LocalDensity provides Density(dp, 1f)) {
            Box(Modifier.then(resistance).offset { IntOffset(stage.left.toInt(), stage.middle.toInt()) }.size(SCENE_WIDTH.dp, 0.dp).wrapContentHeight(Alignment.Top, unbounded = true)
                .graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, 0f) }.clearAndSetSemantics { }) {
                val digits = TextStyle(fontFamily = plexMono, fontWeight = FontWeight.Medium, fontSize = 68.sp, lineHeight = 76.sp, color = Color.White, textAlign = TextAlign.Center)
                if (!preparationOnly) {
                    val seconds by remember { derivedStateOf { (time[Part.Seconds] + .001f).toInt() } }
                    BasicText("0:0$seconds", Modifier.fillMaxWidth().offset(y = 28.dp).graphicsLayer {
                        val at = time[Part.Clock]
                        alpha = 1 - abs(at - 1); translationY = (1 - at) * 20 * dp
                    }, style = digits)
                    Transcript(time, scene, palette, Modifier.offset(y = (-44).dp).fillMaxWidth())
                }
                if (step >= Step.Download) {
                    val percent by remember { derivedStateOf { (time[Part.Heard] * 100).toInt() } }
                    Column(Modifier.fillMaxWidth().offset(y = 14.dp).graphicsLayer { alpha = if (failed != null) 0f else time[Part.Percent] * (1 - phrase) }) {
                        BasicText("$percent%", Modifier.fillMaxWidth(), style = digits)
                        BasicText(status ?: bytes, Modifier.fillMaxWidth(), style = TextStyle(fontFamily = plexSans, fontWeight = FontWeight.Medium,
                            fontSize = 14.sp, lineHeight = 19.sp, color = palette.onFieldMuted, textAlign = TextAlign.Center))
                    }
                    // Centred where the percentage was.
                    if (tested || phrase > 0f) Box(Modifier.fillMaxWidth().offset(y = 14.dp).height(76.dp)
                        .graphicsLayer { alpha = if (failed != null) 0f else time[Part.Percent] * phrase }, contentAlignment = Alignment.Center) {
                        TestPhrase(stopping) { if (swell < -.2f) null else (swell + .2f) / 1.4f }
                    }
                    Box(Modifier.align(Alignment.TopCenter).offset(y = 36.dp).size(76.dp).graphicsLayer {
                        val shown = time[Part.Check]
                        alpha = shown
                        scaleX = lerp(.85f, 1f, shown); scaleY = scaleX
                    }.background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                        CompositionLocalProvider(LocalContentColor provides cobalt) { NotebookIcon(Glyph.Check, Modifier.size(36.dp)) }
                    }
                }
            }
            if (!preparationOnly) Spacer(Modifier.fillMaxSize().then(resistance).drawBehind {
                val shown = time[Part.Ring]
                if (shown == 0f) return@drawBehind
                val radius = 21.dp.toPx() * scale * lerp(1.5f, 1f, shown) * (1 - .18f * time[Part.Press])
                val center = Offset(stage.left + 286 * stage.unit, stage.y(-44f) + scene.row.center.y * scale + 6 * stage.unit)
                drawCircle(palette.accent.copy(alpha = .2f * shown), radius, center)
                drawCircle(palette.accent.copy(alpha = shown), radius, center, style = Stroke(2.dp.toPx()))
            })
        }

        val pane = Modifier.offset(x = paneLeft).width(paneWidth)
        // Welcome, then the three scenes, which share one height so their titles line up.
        if (!preparationOnly) Box(Modifier.align(Alignment.BottomStart).then(pane).padding(bottom = foot).heightIn(max = tallest).onSizeChanged { welcomeHeight = it.height }) {
            Message(intro, 1, R.string.intro_welcome, stringResource(R.string.intro_welcome_detail), palette, MaterialTheme.typography.displayLarge)
        }
        if (!preparationOnly) Box(Modifier.align(Alignment.BottomStart).then(pane).padding(bottom = foot).heightIn(min = messageMin, max = maxOf(tallest, 176.dp))
            .onSizeChanged { messageHeight = it.height }) {
            Message(intro, 2, R.string.intro_record, stringResource(R.string.intro_record_detail), palette)
            Message(intro, 3, R.string.intro_write, stringResource(R.string.intro_write_detail), palette)
            Message(intro, 4, R.string.intro_reread, stringResource(R.string.intro_reread_detail), palette)
        }
        if (!revisit && !preparationOnly && model != null) {
            val card: @Composable (Modifier, Modifier) -> Unit = { modifier, scroll ->
                ModelCard(model, modifier.onGloballyPositioned { modelCard = it.boundsInRoot() }
                    .graphicsLayer {
                        alpha = ramp((time[Part.Model] - .2f) * 2) * (1 - time[Part.Thin] * 4).coerceIn(0f, 1f) * time[Part.Card]
                        translationX = -intro.edgePull * 40 * dp
                    }.then(scroll)
                    .then(if (step == Step.Model) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }))
            }
            val above = foot - gap + 16.dp + with(density) { modelActionsHeight.toDp() }
            // The shared vertical viewport leaves 30 dp of room on each side, more than either horizontal shift.
            Column(Modifier.then(pane).padding(top = top + if (beside) 16.dp else 64.dp).heightIn(max = (maxHeight - top - above - if (beside) 16.dp else 64.dp).coerceAtLeast(48.dp))
                .verticalScroll(rememberScrollState(), enabled = step == Step.Model && !swiping)) {
                Message(intro, 5, R.string.intro_model, stringResource(R.string.intro_model_detail), palette, scrolls = false)
                if (!beside) { Spacer(Modifier.height(32.dp)); card(Modifier.fillMaxWidth(), Modifier) }
            }
            if (beside) Box(Modifier.offset(x = start + 24.dp).width(paneWidth).fillMaxHeight().padding(top = top, bottom = bottom), contentAlignment = Alignment.Center) {
                val scroll = if (model.guide == ModelGuide.Parakeet) Modifier.verticalScroll(rememberScrollState(), enabled = step == Step.Model && !swiping) else Modifier
                card(Modifier.fillMaxWidth(), scroll)
            }
        }
        if (!revisit) {
            Box(Modifier.align(Alignment.BottomStart).then(pane).padding(bottom = foot + later)
                .heightIn(max = (tallest - later).coerceAtLeast(48.dp)).onSizeChanged { downloadHeight = it.height }) {
                if (model != null) {
                    val title = when {
                        failed != null -> if (failed.stoppedArriving) R.string.model_download_stopped else R.string.model_preparation_failed
                        working?.loading == true -> R.string.model_testing_named
                        working?.online == false -> R.string.model_verifying_named
                        waiting -> R.string.download_wifi
                        voicesOf != null -> R.string.voices_downloading
                        else -> R.string.intro_downloading
                    }
                    val detail = if (meanwhile && working.loading != true && !waiting) stringResource(R.string.voices_downloading_detail, voicesOf.orEmpty()) else stringResource(when {
                        failed != null -> failed.reason
                        working?.loading == true -> if (working.online) R.string.model_testing_detail else R.string.model_testing_detail_file
                        working?.online == false -> R.string.pack_privacy
                        waiting -> R.string.download_wifi_detail
                        else -> R.string.intro_downloading_detail
                    })
                    val caption = status ?: bytes
                    Message(intro, Step.Download, title, if (!drawn && working != null) "$caption\n\n$detail" else detail, palette, name = name.takeIf { failed == null },
                        modifier = if (working == null || step != Step.Download) Modifier else Modifier.semantics {
                            progressBarRangeInfo = if (status != null) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(working.fractionOf(model), 0f..1f)
                            if (drawn) stateDescription = caption
                        })
                }
                if (step >= Step.Ready) Message(intro, Step.Ready, if (preparationOnly) R.string.model_ready else R.string.intro_ready,
                    if (preparationOnly) name else stringResource(R.string.intro_ready_detail, readyModelName ?: name), palette)
            }
        }

        // Above the words: those of the other steps are invisible, but would still take the touch.
        if (drawn && playable && step == Step.Download && working != null) Spacer(Modifier
            .offset { IntOffset(stage.left.toInt(), (stage.waveY(2f) - 60 * stage.unit).toInt()) }
            .size((SCENE_WIDTH * scale).dp, (120 * scale).dp)
            .pointerInput(touch, pulses) { touchWave(touch, BARS, pulses) { feel.tick(levels[it]) } })

        // Three short bars, and a way past them.
        val passSteps = Step.Record..(if (revisit) Step.Write else Step.Reread)
        val passing = destination in passSteps
        if (!preparationOnly) Row(Modifier.then(pane).padding(top = top).heightIn(min = bar).graphicsLayer {
            alpha = time[Part.Segments]; translationX = -intro.edgePull * 40 * dp
        }, verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(112.dp, 4.dp).drawBehind {
                for (i in 0..2) {
                    val at = Offset(i * 40.dp.toPx(), 0f)
                    val size = Size(32.dp.toPx(), size.height)
                    drawRoundRect(Color.White.copy(alpha = .38f), at, size, CornerRadius(size.height / 2))
                    val full = (time[Part.Segment] - i).coerceIn(0f, 1f)
                    if (full > 0f) drawRoundRect(Color.White, at, size.copy(width = size.width * full), CornerRadius(size.height / 2))
                }
            })
            Spacer(Modifier.weight(1f))
            if (passing || swiping) TextButton(onClick = { if (revisit) leave() else intro.go(Step.Model) },
                Modifier.offset(x = 12.dp).heightIn(min = 48.dp).graphicsLayer { alpha = intro.swipeVisibility(passSteps) }
                    .then(if (step in passSteps && !swiping) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }),
                enabled = controls && time[Part.Segments] == 1f,
                colors = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color.White)) {
                Text(stringResource(if (revisit) R.string.done else R.string.intro_skip))
            }
        }

        Column(Modifier.align(Alignment.BottomStart).then(pane).padding(bottom = under)) {
            val action = Modifier.heightIn(min = 48.dp).then(if (beside) Modifier else Modifier.fillMaxWidth())
            val maxActions = if (beside) 2 else 1
            // Measure these before Model is reached, so the card already knows where it opens to.
            if (!revisit && !preparationOnly && step in Step.Welcome..Step.Model) FlowRow(
                Modifier.fillMaxWidth().onSizeChanged { modelActionsHeight = it.height }.padding(bottom = 8.dp)
                    .graphicsLayer { alpha = time[Part.Actions]; translationY = (1 - alpha) * 16 * dp; translationX = -intro.edgePull * 40 * dp }
                    .then(if (step == Step.Model && !swiping) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }),
                horizontalArrangement = Arrangement.Center, verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = maxActions,
            ) {
                val enabled = controls && step == Step.Model && destination == Step.Model && time[Part.Actions] == 1f
                val white = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color.White)
                TextButton(onClick = others, action, enabled = enabled, colors = white) {
                    val label = if (model?.guide == ModelGuide.Parakeet && smallestModelBytes != null)
                        stringResource(R.string.intro_compare_models, Formatter.formatShortFileSize(context, smallestModelBytes))
                    else stringResource(R.string.intro_other_models)
                    Text(label, style = MaterialTheme.typography.labelLarge)
                }
                TextButton(onClick = leave, action, enabled = enabled, colors = white) {
                    Text(stringResource(R.string.later), style = MaterialTheme.typography.labelLarge)
                }
            }
            if (failed != null || waiting || meanwhile) FlowRow(Modifier.fillMaxWidth().onSizeChanged { actionsHeight = it.height }.padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.Center, verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = maxActions) {
                if (meanwhile) Button(onClick = leave, Modifier.fillMaxWidth().heightIn(min = if (beside) 48.dp else 56.dp), enabled = active, shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = cobalt)) {
                    Text(stringResource(R.string.voices_read_meanwhile), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
                }
                if (!meanwhile || waiting) TextButton(onClick = if (waiting) mobileData else leave, action, enabled = active,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
                    Text(stringResource(if (waiting) R.string.download_mobile_data else R.string.later), style = MaterialTheme.typography.labelLarge)
                }
            }
            if (preparationOnly && step == Step.Ready) return@Column
            val hollow = step == Step.Download && failed == null
            val fill by animateColorAsState(if (hollow) Color.White.copy(alpha = 0f) else Color.White, tween(320), label = "intro button")
            val ink by animateColorAsState(if (hollow) Color.White else cobalt, tween(320), label = "intro label")
            val label = when {
                destination <= Step.Welcome -> stringResource(R.string.start)
                revisit && destination == last -> stringResource(R.string.done)
                destination < Step.Model -> stringResource(R.string.intro_next)
                destination == Step.Model -> stringResource(R.string.download_model_named, model?.displayName.orEmpty())
                failed != null -> stringResource(R.string.retry)
                step >= Step.Ready -> stringResource(R.string.intro_library)
                else -> stringResource(R.string.cancel)
            }
            val labelChange = updateTransition(label, label = "intro label")
            val available = when (destination) {
                Step.Launch, Step.Leave -> false
                Step.Model -> step == destination && downloadable
                Step.Download -> failed != null || (working != null && !working.canceling)
                else -> true
            }
            Button(onClick = {
                when {
                    destination < Step.Model -> next()
                    step == Step.Model || failed != null -> download()
                    step == Step.Download -> cancel()
                    step == Step.Ready -> leave()
                }
            }, enabled = controls && available && time[Part.Main] == 1f && labelChange.currentState == label && !labelChange.isRunning,
                modifier = Modifier.fillMaxWidth().onSizeChanged { footHeight = it.height }
                    .graphicsLayer { alpha = time[Part.Main]; translationY = (1 - alpha) * 20 * dp; translationX = -intro.edgePull * 40 * dp }
                    // Move the whole button, including the size animation's clip.
                    .then(if (step in Step.Welcome..Step.Model) Modifier.animateContentSize(tween(200)) else Modifier)
                    .heightIn(min = if (meanwhile) 48.dp else 56.dp)
                    .then(if (step == destination) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }),
                shape = CircleShape, border = BorderStroke(1.dp, Color.White).takeUnless { meanwhile },
                colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = ink, disabledContainerColor = fill,
                    disabledContentColor = if (active && (available || step != destination)) ink else ink.copy(alpha = .6f))) {
                labelChange.Crossfade(animationSpec = tween(200)) { shown ->
                    Text(shown, Modifier.fillMaxWidth().then(if (shown == label) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }),
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private fun Modifier.onboardingSwipe(intro: Introduction, last: Int) = pointerInput(intro, last) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!intro.canSwipe(last)) return@awaitEachGesture
        var overSlop = 0f
        val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
            if (intro.canSwipe(last)) { change.consume(); overSlop = over }
        } ?: return@awaitEachGesture
        if (!intro.beginSwipe(last)) return@awaitEachGesture

        val distance = (size.width * .55f).coerceIn(180.dp.toPx(), 360.dp.toPx())
        val tracker = VelocityTracker()
        if (start.id == down.id) tracker.addPointerInputChange(down)
        tracker.addPointerInputChange(start)
        try {
            intro.dragBy(-overSlop / distance)
            var id = start.id
            while (true) {
                val change = awaitHorizontalDragOrCancellation(id) ?: break
                if (change.id != id) tracker.resetTracking()
                tracker.addPointerInputChange(change)
                if (change.changedToUpIgnoreConsumed()) {
                    intro.releaseSwipe(-tracker.calculateVelocity().x / distance, 650.dp.toPx() / distance, 60.dp.toPx() / distance)
                    return@awaitEachGesture
                }
                intro.dragBy(-change.positionChange().x / distance)
                change.consume()
                id = change.id
            }
        } catch (cancelled: CancellationException) {
            intro.cancelSwipe()
            throw cancelled
        }
        intro.cancelSwipe()
    }
}

@Composable
private fun Message(intro: Introduction, own: Int, title: Int, detail: String, palette: ReadingPalette, style: TextStyle = MaterialTheme.typography.headlineMedium,
                    scrolls: Boolean = true, name: String? = null, modifier: Modifier = Modifier) {
    val current = intro.step == own
    val part = Part.message(own)
    val first = remember { title }
    val changed = remember(title) { Animatable(if (title == first) 1f else 0f) }
    LaunchedEffect(changed) { changed.animateTo(1f, tween(200)) }
    Column(Modifier.fillMaxWidth().graphicsLayer {
        val at = intro.timeline[part]
        alpha = (1 - abs(at - 1)).coerceIn(0f, 1f) * changed.value
        translationX = intro.messageShift(own) * 24.dp.toPx()
        translationY = intro.messageVertical(own) * (if (at > 1) 16 else 28).dp.toPx()
    }.then(if (scrolls) Modifier.verticalScroll(rememberScrollState(), enabled = current && !intro.swiping) else Modifier)
        .then(if (current) modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(if (name != null) stringResource(title, name) else stringResource(title), Modifier.semantics {
            heading()
            if (current) liveRegion = LiveRegionMode.Polite
        }, color = Color.White, style = style)
        Text(detail, color = palette.onFieldMuted, fontSize = 18.sp, lineHeight = 27.sp)
    }
}

/** Playful lines while the model is tried out. [beat] runs from 0 to 1 and moves the dots; it is null when nothing should move. */
@Composable
private fun TestPhrase(stopping: Boolean, beat: () -> Float?) {
    val phrases = stringArrayResource(R.array.model_test_phrases)
    val order = remember { listOf(0) + (1 until phrases.size).shuffled() }
    var turn by remember { mutableIntStateOf(0) }
    LaunchedEffect(stopping) {
        if (stopping || motionOff()) return@LaunchedEffect
        while (true) { delay(2_200); turn++ }
    }
    val style = MaterialTheme.typography.headlineSmall.copy(color = Color.White, textAlign = TextAlign.Center)
    val text = if (stopping) null else phrases[order[turn % order.size]]
    AnimatedContent(text, Modifier.wrapContentWidth(unbounded = true), transitionSpec = { fadeIn(tween(200, 120)) togetherWith fadeOut(tween(120)) },
        contentAlignment = Alignment.Center, label = "test phrase") { shown ->
        if (shown == null) BasicText(stringResource(R.string.download_canceling), Modifier.width(SCENE_WIDTH.dp), style = style)
        else Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(shown, style = style, softWrap = false, maxLines = 1)
            for (dot in 0..2) Spacer(Modifier.padding(bottom = 10.dp).size(5.dp).drawBehind {
                val pulse = beat()?.let { cos((it - dot * .16f) * 2 * Math.PI.toFloat()) } ?: 1f
                drawCircle(Color.White.copy(alpha = .7f + .3f * pulse))
            })
        }
    }
}

@Composable
private fun ModelCard(model: Model, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val parakeet = model.guide == ModelGuide.Parakeet
    Column(modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(if (parakeet) R.string.guide_recommended_phone else R.string.guide_start), style = MaterialTheme.typography.titleSmall, color = colors.primary)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(model.displayName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Text(Formatter.formatShortFileSize(LocalContext.current, model.bytes), fontFamily = plexMono, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = colors.onSurfaceVariant)
        }
        Text(stringResource(if (parakeet) R.string.intro_parakeet_detail else R.string.intro_model_size), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Measured places inside the scene, before scaling. */
private class SceneLayout {
    var coordinates: LayoutCoordinates? = null
    var height by mutableFloatStateOf(0f)
    /** The tapped line, from the top of the card. */
    var row by mutableStateOf(Rect.Zero)
}

/** Three lines whose words come down from the wave, and then rest on a card. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Transcript(time: Timeline, scene: SceneLayout, palette: ReadingPalette, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val texts = listOf(stringResource(R.string.intro_line_1), stringResource(R.string.intro_line_2), stringResource(R.string.intro_line_3))
    val lines = remember(texts) { texts.map { it.split(' ') } }
    val count = lines.sumOf { it.size }
    fun landed(word: Int) = ((time[Part.Words] * (count + 2) - word) / 2.4f).coerceIn(0f, 1f)
    Column(modifier.onPlaced { scene.coordinates = it }.onSizeChanged { scene.height = it.height.toFloat() }.graphicsLayer {
        alpha = time[Part.Lines] * (1 - time[Part.Model] * 4).coerceIn(0f, 1f)
    }.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        var before = 0
        lines.forEachIndexed { index, words ->
            val first = before
            before += words.size
            Row(Modifier.fillMaxWidth().onPlaced { row ->
                val card = scene.coordinates
                if (index == 1 && card?.isAttached == true) scene.row = Rect(card.localPositionOf(row, Offset.Zero), Size(row.size.width.toFloat(), row.size.height.toFloat()))
            }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BasicText("0:0${index * 4}", Modifier.width(36.dp).graphicsLayer { alpha = (landed(first) * 2).coerceAtMost(1f) },
                    style = TextStyle(fontFamily = plexMono, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 22.sp),
                    color = ColorProducer {
                        val ink = lerp(palette.onFieldMuted, colors.onSurfaceVariant, time[Part.Ink])
                        val row = time[Part.Row]
                        when { index != 1 || row == 0f -> ink; row == 1f -> palette.accent; else -> lerp(ink, palette.accent, row) }
                    })
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    words.forEachIndexed { i, word ->
                        val number = first + i
                        var place by remember { mutableStateOf(Offset.Zero) }
                        BasicText(word, Modifier.onPlaced { own ->
                            val card = scene.coordinates
                            if (card?.isAttached == true) place = card.localPositionOf(own, Offset.Zero)
                        }.graphicsLayer {
                            val progress = landed(number)
                            val rest = (1 - progress).let { it * it * it }
                            // From the bar being read, 36 dp above the card.
                            translationX = ((number + 1f) / count * SCENE_WIDTH.dp.toPx() - place.x - size.width / 2) * rest
                            translationY = (-36.dp.toPx() - place.y) * rest
                            lerp(1f, .5f, rest).let { scaleX = it; scaleY = it }
                            alpha = (progress * 2.5f).coerceAtMost(1f)
                        }, style = TextStyle(fontFamily = plexSans, fontSize = 16.sp, lineHeight = 22.sp),
                            color = ColorProducer { lerp(Color.White, colors.onSurface, time[Part.Ink]) })
                    }
                }
            }
        }
    }
}

/** While recording the bars leave the dot; then the whole recording comes into view, as in RecordedWave. */
private fun DrawScope.drawWave(time: Timeline, stage: Stage, reading: Float, testing: Float, touch: WaveTouch) {
    val visible = time[Part.Wave]
    if (visible == 0f) return
    val zoom = time[Part.Zoom]
    val y = stage.waveY(time[Part.WaveY])
    val nib = stage.left + stage.width * lerp(NIB, 1f, zoom)
    val gap = lerp(12 * stage.unit, stage.width / BARS, zoom)
    val shown = time[Part.Shown] * BARS
    val heard = time[Part.Heard]
    val line = time[Part.Line]
    if (line > 0f) drawLine(Color.White.copy(alpha = .38f * visible * (line * 3).coerceAtMost(1f)), Offset(nib, y), Offset(lerp(nib, stage.left + stage.width, line), y), 2.dp.toPx(), StrokeCap.Round)
    val reach = lerp(32f, 60f, time[Part.Reach]) * stage.unit * .95f
    val swellAmount = if (heard > 0f && heard < 1f) reading else 0f
    for (i in 0 until BARS) {
        if (i > shown) break
        val x = nib - (shown - i - .5f * zoom) * gap
        if (x < stage.left - 2.dp.toPx()) continue
        val at = (i + .5f) / BARS
        val near = (at - heard) * BARS / 2.2f
        val passing = (at - testing) * BARS / 4
        val swell = if (swellAmount > 0f) exp(-near * near) * swellAmount else if (testing > -.2f) -exp(-passing * passing) else 0f
        val grown = lerp(ramp((shown - i) / 2.2f) * ramp((x - stage.left) / (64 * stage.unit)), 1f, zoom) * ramp(time[Part.Open] * 1.6f - .6f * abs(i - 19) / 19f)
        val solid = lerp(.38f, 1f, ramp((heard * 1.02f - at) * BARS + .5f))
        bar(x, y, touch.height(i, levels[i]) * reach * grown * (1 + .28f * swell * (1 - touch.grip)), Color.White.copy(alpha = visible * solid * (grown * 8 + zoom).coerceAtMost(1f)))
    }
    val dot = time[Part.Dot]
    if (dot > 0f) {
        val voice = if (shown > 0f && shown < BARS) levels[shown.toInt().coerceAtMost(BARS - 1)] else 0f
        drawCircle(Color.White.copy(alpha = visible * dot), (5 + voice * 3.5f).dp.toPx() * dot, Offset(nib, y))
    }
    val head = time[Part.Head]
    if (head > 0f) drawRoundRect(Color.White.copy(alpha = visible * head), Offset(stage.left + heard * stage.width - 1.25.dp.toPx(), y - 24 * stage.unit * head),
        Size(2.5.dp.toPx(), 48 * stage.unit * head), CornerRadius(2.dp.toPx()))
}

/** One card: under the lines, then around the model, then as thin as the wave it opens into. */
private fun DrawScope.drawCard(time: Timeline, stage: Stage, scene: SceneLayout, model: Rect, surface: Color, highlight: Color) {
    val shown = time[Part.Card]
    if (shown == 0f) return
    val lines = Rect(Offset(stage.left, stage.y(-44f)), Size(stage.width, scene.height * stage.scale))
    var card = androidx.compose.ui.geometry.lerp(lines, model, time[Part.Model])
    val thin = time[Part.Thin]
    if (thin > 0f) {
        val y = stage.waveY(2f)
        card = androidx.compose.ui.geometry.lerp(card, Rect(stage.left, y - 1.5.dp.toPx(), stage.left + stage.width, y + 1.5.dp.toPx()), thin)
    } else if (shown < 1f) card = card.deflate(card.width * .03f * (1 - shown))
    val alpha = (shown * 1.6f).coerceAtMost(1f)
    drawRoundRect(lerp(surface, Color.White, thin).copy(alpha = alpha), card.topLeft, card.size, CornerRadius(minOf(16.dp.toPx(), card.height / 2)))
    val row = time[Part.Row]
    if (row > 0f) drawRoundRect(highlight.copy(alpha = row * alpha), Offset(lines.left + 8 * stage.unit, lines.top + (scene.row.top - 8 * stage.dp) * stage.scale),
        Size(lines.width - 16 * stage.unit, (scene.row.height + 16 * stage.dp) * stage.scale), CornerRadius(12.dp.toPx()))
}
