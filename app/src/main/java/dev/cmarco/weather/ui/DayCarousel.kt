package dev.cmarco.weather.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.Job
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import dev.cmarco.weather.data.DayWeather
import dev.cmarco.weather.data.Weather
import dev.cmarco.weather.data.describeWeather
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DateTextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/** How far the centred card can move from today, in days. */
private const val MaxOffset = 7

/** The centred card is this much wider than its neighbours. */
private const val CenterWeight = 1.4f

private val CardGap = 8.dp

/** Strip at each edge where the slanted back card shows past the side card. */
private val PeekWidth = 16.dp

/** Back cards turn their outer edge this far away from the viewer, shrink and dim. */
private const val BackRotation = 60f
private const val BackScale = 0.9f
private const val BackAlpha = 0.6f

/** How much of a back card's width (from its inner edge) is tucked under the side card before turning. */
private const val BackTuck = 0.2f

/**
 * Wheel friction has two parts, like a real bearing:
 *  - drag proportional to speed: the speed decays by e every [SpinTimeConstant] seconds, which
 *    dominates while spinning fast (smaller = heavier, shorter spin);
 *  - a constant braking of [SpinStopDecel] days/s², which takes over at low speed and brings the
 *    cards to a definite stop instead of a long slow drift.
 */
private const val SpinTimeConstant = 0.25f
private const val SpinStopDecel = 2.5f

/**
 * How a flick's speed becomes spin: spin = ref · (flick / ref)^curve, in days/s. With curve > 1,
 * flicks slower than [SpinReferenceSpeed] give the wheel less speed than the finger had (heavy for
 * small flicks) and faster flicks give it more (light for big ones).
 */
private const val SpinReferenceSpeed = 10f
private const val SpinCurve = 1.5f

private fun spinSpeedFor(flickSpeed: Float): Float =
    sign(flickSpeed) * SpinReferenceSpeed * (abs(flickSpeed) / SpinReferenceSpeed).pow(SpinCurve)

/** Releases slower than this (days/s) just settle on the nearest day instead of spinning. */
private const val MinSpinSpeed = 0.6f

/** Friction may be scaled by up to this factor either way so a spin rests exactly on a day. */
private const val MaxFrictionAdjust = 3f

/**
 * Coasting under the two-part friction from [speed] (> 0) with friction scaled by [k]:
 * dv/dt = -(v/τ + a), with τ = [SpinTimeConstant]/k and a = [SpinStopDecel]·k.
 */
private class Coast(val speed: Float, k: Float) {
    private val tau = SpinTimeConstant / k
    private val decel = SpinStopDecel * k
    private val c = decel * tau

    /** Time until the wheel stops. */
    val stopTime = tau * ln(1f + speed / c)

    /** Distance covered after [t] seconds (clamped to the stop). */
    fun distance(t: Float): Float {
        val tt = t.coerceAtMost(stopTime)
        return tau * (speed + c) * (1f - exp(-tt / tau)) - c * tt
    }

    val total = distance(stopTime)
}

/** Friction scale k for which a spin at [speed] (> 0) coasts exactly [travel] (> 0), or null if out of range. */
private fun frictionFor(speed: Float, travel: Float): Float? {
    var lo = 1f / MaxFrictionAdjust
    var hi = MaxFrictionAdjust
    // Distance falls as friction rises.
    if (Coast(speed, lo).total < travel || Coast(speed, hi).total > travel) return null
    repeat(30) {
        val mid = sqrt(lo * hi)
        if (Coast(speed, mid).total > travel) lo = mid else hi = mid
    }
    return sqrt(lo * hi)
}

/**
 * Day cards: one centred and larger, a smaller neighbour each side, and a slanted card tucked
 * behind each neighbour. Swipe (with momentum) or tap a card to move up to a week either way
 * from today. The position is a continuous day index, so cards slide, grow and turn smoothly
 * between slots, and a drag follows the finger exactly.
 */
@Composable
fun DayCarousel(weather: Weather, modifier: Modifier = Modifier) {
    val colors = dayColors()
    val days = weather.days
    val today = weather.todayIndex
    // The centre needs a neighbour each side, and stays within a week of today.
    val minCenter = max(1, today - MaxOffset).toFloat()
    val maxCenter = minOf(days.size - 2, today + MaxOffset).toFloat()

    val scope = rememberCoroutineScope()
    // Reset to today when the data now starts on a different date (new day, or a place in another timezone).
    var pos by remember(days.first().date) { mutableFloatStateOf(today.toFloat()) }
    val settleJob = remember { arrayOfNulls<Job>(1) }

    fun settle(target: Float, velocity: Float = 0f) {
        settleJob[0]?.cancel()
        settleJob[0] = scope.launch {
            animate(
                initialValue = pos,
                targetValue = target.coerceIn(minCenter, maxCenter),
                initialVelocity = velocity,
                animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium),
            ) { value, _ -> pos = value }
        }
    }

    /**
     * Let the cards coast like a wheel released at [speed] days/s. The resting day is whichever
     * whole day is nearest where the wheel would stop naturally; friction is scaled slightly so it
     * stops exactly there, dead, at a definite moment.
     */
    fun spin(speed: Float) {
        val direction = sign(speed)
        val v = abs(speed)
        if (v < MinSpinSpeed) {
            settle(pos.roundToInt().toFloat(), speed)
            return
        }
        val natural = pos + direction * Coast(v, 1f).total
        // Candidate resting days ahead of the motion; prefer the one needing the least change in friction.
        val plan = listOf(floor(natural), ceil(natural))
            .map { it.coerceIn(minCenter, maxCenter) }
            .distinct()
            .filter { (it - pos) * direction > 0f }
            .mapNotNull { day -> frictionFor(v, abs(day - pos))?.let { day to it } }
            .minByOrNull { (_, k) -> abs(ln(k)) }
        if (plan == null) {
            settle(natural.roundToInt().toFloat(), speed)
            return
        }
        val (target, k) = plan
        val coast = Coast(v, k)
        settleJob[0]?.cancel()
        settleJob[0] = scope.launch {
            val start = pos
            var startNanos = -1L
            var t = 0f
            while (t < coast.stopTime) {
                withFrameNanos { now ->
                    if (startNanos < 0) startNanos = now
                    t = (now - startNanos) / 1e9f
                    pos = if (t >= coast.stopTime) target else start + direction * coast.distance(t)
                }
            }
        }
    }

    // Tallest height seen so far: keeps the chart and radar below from jumping as cards of
    // different heights (today has the big current temperature) move into the centre.
    val heightFloor = remember(weather) { intArrayOf(0) }

    val centered = pos.roundToInt()
    // Cards less than three slots from the centre are on screen (or fading in/out at the back).
    val visible = (floor(pos).toInt() - 2..ceil(pos).toInt() + 2).filter { it in days.indices && abs(it - pos) < 3f }

    Layout(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .pointerInput(days, minCenter, maxCenter) {
                // Pixels the centre card travels to reach a neighbour's slot: one "day" of drag.
                val dayPx = size.width / 2f - (PeekWidth.toPx() + layoutUnit(size.width.toFloat()) / 2f)
                fun moveBy(dx: Float) {
                    pos = (pos - dx / dayPx).coerceIn(minCenter, maxCenter)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Catch the cards under the finger straight away, even mid-fling.
                    val wasMoving = settleJob[0]?.isActive == true
                    settleJob[0]?.cancel()
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)

                    var overSlop = 0f
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                        change.consume()
                        overSlop = over
                    }
                    if (drag == null) {
                        // A tap. If it stopped a fling, finish onto a day (unless the tap
                        // landed on a card, whose click has already started its own move).
                        if (wasMoving && settleJob[0]?.isActive != true) settle(pos.roundToInt().toFloat())
                        return@awaitEachGesture
                    }
                    moveBy(overSlop)
                    tracker.addPosition(drag.uptimeMillis, drag.position)
                    horizontalDrag(drag.id) { change ->
                        moveBy(change.positionChange().x)
                        tracker.addPosition(change.uptimeMillis, change.position)
                        change.consume()
                    }

                    // Release: set the wheel spinning (scaled by how hard the flick was) and coast down under friction.
                    spin(spinSpeedFor(-tracker.calculateVelocity().x / dayPx))
                }
            },
        content = {
            visible.forEach { i ->
                key(i) {
                    val offset = i - today
                    DayCard(
                        name = dayName(offset, days[i]),
                        dateText = days[i].date.format(
                            DateTimeFormatter.ofPattern(if (offset in -1..1) "EEE d MMM" else "d MMM")
                        ),
                        // Only the days drawn on the chart carry its colour key.
                        color = if (offset in -1..1) colors[offset + 1] else null,
                        day = days[i],
                        weather = weather,
                        isToday = offset == 0,
                        emphasized = i == centered,
                        onClick = if (i != centered) ({ settle(i.toFloat()) }) else null,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth.toFloat()
        val gap = CardGap.toPx()
        val peek = PeekWidth.toPx()
        val unit = layoutUnit(width)
        // Centre x of each slot from three left of centre to three right. The back slots (±2) sit
        // behind the side cards, turned so their outer part recedes into the edge strip; ±3 is the
        // same spot, where cards fade in/out.
        val back = peek + unit * BackTuck - unit / 2
        val side = peek + unit / 2
        val slotCenters = floatArrayOf(back, back, side, width / 2, width - side, width - back, width - back)
        fun centerX(r: Float): Float {
            val t = r.coerceIn(-3f, 3f) + 3f
            val k = floor(t).toInt().coerceAtMost(5)
            return lerp(slotCenters[k], slotCenters[k + 1], t - k)
        }
        fun cardWidth(r: Float) = unit * (1f + (CenterWeight - 1f) * max(0f, 1f - abs(r)))

        val placeables = measurables.mapIndexed { n, m ->
            val r = visible[n] - pos
            m.measure(Constraints.fixedWidth(cardWidth(r).roundToInt().coerceAtLeast(0))) to r
        }
        val height = max(placeables.maxOfOrNull { it.first.height } ?: 0, heightFloor[0])
        heightFloor[0] = height
        layout(constraints.maxWidth, height) {
            placeables.forEach { (p, r) ->
                // 0 for the centre and side slots, rising to 1 at the back slots.
                val turn = (abs(r) - 1f).coerceIn(0f, 1f)
                p.placeWithLayer(
                    x = (centerX(r) - p.width / 2f).roundToInt(),
                    y = (height - p.height) / 2,
                    zIndex = -abs(r),
                ) {
                    // Hinge on the inner edge (hidden under the side card) so the visible outer
                    // part swings away from the viewer and tapers in perspective.
                    transformOrigin = TransformOrigin(if (r < 0) 1f else 0f, 0.5f)
                    rotationY = BackRotation * turn * (if (r < 0) -1f else 1f)
                    scaleX = lerp(1f, BackScale, turn)
                    scaleY = scaleX
                    alpha = (3f - abs(r)).coerceIn(0f, 1f) * lerp(1f, BackAlpha, turn)
                }
            }
        }
    }
}

/** Width of a side card for a carousel this wide; the centre card is [CenterWeight] times wider. */
private fun Density.layoutUnit(width: Float): Float =
    (width - 2 * PeekWidth.toPx() - 2 * CardGap.toPx()) / (2 + CenterWeight)

private fun dayName(offset: Int, day: DayWeather): String = when (offset) {
    -1 -> "Yesterday"
    0 -> "Today"
    1 -> "Tomorrow"
    else -> day.date.dayOfWeek.getDisplayName(DateTextStyle.FULL, Locale.getDefault())
}

private fun formatPrecip(v: Double?, fahrenheit: Boolean): String = when {
    v == null -> "–"
    fahrenheit -> String.format(Locale.getDefault(), "%.2f in", v)
    else -> String.format(Locale.getDefault(), "%.1f mm", v)
}

@Composable
private fun DayCard(
    name: String,
    dateText: String,
    color: Color?,
    day: DayWeather,
    weather: Weather,
    isToday: Boolean,
    emphasized: Boolean,
    onClick: (() -> Unit)?,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val valueStyle = if (emphasized) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
    val (emoji, description) = describeWeather(if (isToday) weather.currentCode ?: day.code else day.code)

    Surface(
        modifier = if (onClick != null) Modifier.clickable(onClickLabel = "Show $name", onClick = onClick) else Modifier,
        shape = RoundedCornerShape(16.dp),
        color = if (emphasized) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.padding(horizontal = if (emphasized) 14.dp else 10.dp, vertical = if (emphasized) 16.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (emphasized) 8.dp else 6.dp),
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (color != null) {
                        Box(Modifier.size(10.dp).background(color, CircleShape))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        name,
                        style = if (emphasized) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(dateText, style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1)
            }

            when {
                isToday && emphasized -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(formatTemp(weather.currentTemp), fontSize = 44.sp, fontWeight = FontWeight.Light)
                        Spacer(Modifier.width(8.dp))
                        Text(emoji, fontSize = 28.sp)
                    }
                    Text(description, style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 1)
                }
                emphasized -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(emoji, fontSize = 36.sp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            description,
                            style = MaterialTheme.typography.titleSmall,
                            color = muted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(emoji, fontSize = 20.sp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            description,
                            style = MaterialTheme.typography.labelSmall,
                            color = muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row {
                Stat("High", formatTemp(day.high), valueStyle, Modifier.weight(1f))
                Stat("Low", formatTemp(day.low), valueStyle, Modifier.weight(1f))
            }
            Stat(
                label = if (day.precipProb != null) "Precip · ${day.precipProb}%" else "Precip",
                value = formatPrecip(day.precip, weather.fahrenheit),
                valueStyle = valueStyle,
            )
            if (isToday) {
                Stat("Feels like · now", formatTemp(weather.currentFeels), valueStyle)
            } else {
                Stat("Feels like", "${formatTemp(day.feelsHigh)} / ${formatTemp(day.feelsLow)}", valueStyle)
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, valueStyle: TextStyle, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(value, style = valueStyle, maxLines = 1, softWrap = false)
    }
}
