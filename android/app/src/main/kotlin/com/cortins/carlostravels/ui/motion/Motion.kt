package com.cortins.carlostravels.ui.motion

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.launch

/** Every duration and curve of the app, from docs/animaciones.md. Milliseconds. */
object Motion {
    const val PRESS = 120
    const val STAMP = 300
    const val STAMP_HOLD = 500
    const val PAGE = 300
    const val NOTE = 350
    const val PHOTO_OPEN = 350
    const val PHOTO_DROP = 450
    const val TICKET = 400
    const val CARD = 400
    const val MAP_FLIGHT = 700
    const val MAP_ROUTE = 1200
    const val COLLAGE = 900
    const val COLLAGE_DROP = 350
    const val FIELD_STEP = 120
    const val SCAN = 1100
    /** Between one line of a breakdown and the next, for at most [LINE_STAGGERED] of them. */
    const val LINE_STEP = 40
    const val LINE_STAGGERED = 6

    /** A spring with little bounce, with a fixed duration. */
    val bounce = CubicBezierEasing(0.3f, 1.3f, 0.6f, 1f)
    val smooth = FastOutSlowInEasing
}

/** True when the person asked the system to remove animations. */
val LocalReducedMotion = staticCompositionLocalOf { false }

fun isMotionReduced(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Read again on every return to the app, where the setting may have changed. */
@Composable
fun systemReducedMotion(): Boolean {
    val context = LocalContext.current
    var reduced by remember { mutableStateOf(isMotionReduced(context)) }
    LifecycleResumeEffect(context) {
        reduced = isMotionReduced(context)
        onPauseOrDispose {}
    }
    return reduced
}

/**
 * What has just happened and has not been shown yet. It outlives screens, so rotating, coming back
 * or scrolling never plays anything twice. Photos are announced from a background thread.
 */
class FreshItems {
    private val added: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val amounts = HashMap<String, Long>()

    /** Where on screen the photo being opened was, as fractions of the window. */
    var photoOrigin: TransformOrigin? = null

    fun add(id: String) {
        added += id
    }

    /** True once for each [add]. */
    fun take(id: String): Boolean = added.remove(id)

    fun takeOrigin(): TransformOrigin? = photoOrigin.also { photoOrigin = null }

    /** Remembers [amount] as the one now shown and returns the one shown before. */
    fun shown(key: String, amount: Long): Long? = amounts.put(key, amount)

    companion object {
        const val DONE = "done"
        const val FAMILY = "family"
    }
}

val LocalFresh = staticCompositionLocalOf { FreshItems() }

/** 0 to 1 over [millis] when [play] was true the first time; otherwise 1 from the start. */
@Composable
fun rememberPlay(play: Boolean, millis: Int, key: Any? = Unit, linear: Boolean = false): State<Float> =
    rememberProgress(play, millis, key, linear).asState()

@Composable
fun rememberProgress(
    play: Boolean,
    millis: Int,
    key: Any? = Unit,
    linear: Boolean = false,
): Animatable<Float, AnimationVector1D> {
    val reduced = LocalReducedMotion.current
    val progress = remember(key) { Animatable(if (play && !reduced) 0f else 1f) }
    LaunchedEffect(progress) {
        if (progress.value < 1f) progress.animateTo(1f, tween(millis, easing = if (linear) LinearEasing else Motion.smooth))
    }
    return progress
}

enum class Entrance(val millis: Int) {
    PHOTO(Motion.PHOTO_DROP),
    NOTE(Motion.NOTE),
    STAMP(Motion.STAMP),
    TICKET(Motion.TICKET),
    CARD(Motion.CARD),
}

/** The entrance of something just added: read [value] only while drawing. */
@Composable
fun rememberEntrance(id: String, kind: Entrance): State<Float> {
    val fresh = LocalFresh.current
    // Consumed even when motion is reduced.
    val entering = remember(id) { fresh.take(id) }
    val progress = rememberPlay(entering, kind.millis, id, linear = true)
    val haptic = LocalHapticFeedback.current
    val reduced = LocalReducedMotion.current
    LaunchedEffect(id) {
        if (entering && kind == Entrance.STAMP && !reduced) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    return progress
}

/** Position, scale, turn and opacity only. At 1 it leaves the element exactly as designed. */
fun Modifier.entering(progress: State<Float>, kind: Entrance): Modifier = graphicsLayer {
    val t = progress.value
    if (t >= 1f) return@graphicsLayer
    val moved = Motion.bounce.transform(t)
    alpha = (t * 3f).coerceAtMost(1f)
    when (kind) {
        Entrance.PHOTO -> {
            translationY = (moved - 1f) * 40.dp.toPx()
            rotationZ = (moved - 1f) * 7f
            scaleX = 1.08f - 0.08f * moved
            scaleY = scaleX
        }
        Entrance.NOTE -> {
            scaleX = 0.85f + 0.15f * moved
            scaleY = scaleX
            rotationZ = (1f - moved) * -3f
        }
        Entrance.STAMP -> {
            scaleX = 1.6f - 0.6f * moved
            scaleY = scaleX
        }
        Entrance.TICKET -> translationY = (moved - 1f) * size.height * 0.6f
        Entrance.CARD -> {
            scaleX = 0.92f + 0.08f * moved
            scaleY = scaleX
            translationY = (1f - moved) * 24.dp.toPx()
        }
    }
}

@Composable
fun Modifier.entrance(id: String, kind: Entrance): Modifier = entering(rememberEntrance(id, kind), kind)

/** A slight give under the finger. */
@Composable
fun Modifier.pressable(interaction: InteractionSource): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val scale = animateFloatAsState(if (pressed && !reduced) 0.96f else 1f, tween(Motion.PRESS), label = "press")
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** A touch anywhere inside finishes a long entrance, and still reaches what was touched. */
@Composable
fun Modifier.touchCompletes(progress: Animatable<Float, *>): Modifier {
    val scope = rememberCoroutineScope()
    return pointerInput(progress) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (progress.value < 1f) scope.launch { progress.snapTo(1f) }
        }
    }
}

/** The page of another day comes in from the side that day is on: +1 later, -1 earlier. */
fun Modifier.pageTurn(offset: Animatable<Float, *>): Modifier = graphicsLayer {
    val value = offset.value
    if (value != 0f) {
        translationX = value * size.width * 0.3f
        alpha = 1f - kotlin.math.abs(value) * 0.7f
    }
}

/**
 * An amount that counts up or down from the one shown last. It always ends on [minor], and screen
 * readers only ever hear that figure.
 */
@Composable
fun CountingAmount(
    key: String,
    minor: Long,
    format: (Long) -> String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    val fresh = LocalFresh.current
    val from = remember(key, minor) { fresh.shown(key, minor) ?: minor }
    val progress = rememberPlay(from != minor, Motion.TICKET, key to minor)
    val exact = format(minor)
    val shown = if (progress.value >= 1f) exact else format(from + ((minor - from) * progress.value.toDouble()).toLong())
    Text(
        shown,
        modifier = modifier.clearAndSetSemantics { text = AnnotatedString(exact) },
        style = style,
        color = color,
    )
}
