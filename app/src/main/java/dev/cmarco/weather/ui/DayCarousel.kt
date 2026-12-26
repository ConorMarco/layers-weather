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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Stable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * How far the centred card can move from today, in days. Kept under a week so the centred card is
 * never the same weekday as today; slots beyond it show end cards instead of weather.
 */
private val TempLineHeight = 48.sp
private const val MaxOffset = 6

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
 * behind each neighbour. Swipe (with momentum) or tap a card to move up to [MaxOffset] days either
 * way from today; past that, striped end cards mark the limit. The position is a continuous day index, so cards slide, grow and turn smoothly
 * between slots, and a drag follows the finger exactly.
 */
/** Lets the screen see whether the cards are scrolled away from today, and bring them back. */
@Stable
class DayCarouselState {
    /** True while the centre card isn't today. */
    var awayFromToday by mutableStateOf(false)
        internal set
    internal var goToday: () -> Unit = {}

    fun scrollToToday() = goToday()
}

@Composable
fun rememberDayCarouselState() = remember { DayCarouselState() }

@Composable
fun DayCarousel(
    weather: Weather,
    state: DayCarouselState,
    /** Called when today is tapped, on its card (even if already centred) or via [DayCarouselState.scrollToToday]. */
    onToday: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = dayColors()
    val days = weather.days
    val today = weather.todayIndex
    // Days that get a weather card; everything outside is an end card. The centre stays within them.
    val firstDay = max(0, today - MaxOffset)
    val lastDay = minOf(days.size - 1, today + MaxOffset)
    val minCenter = firstDay.toFloat()
    val maxCenter = lastDay.toFloat()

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

    fun goToday() {
        onToday()
        settle(today.toFloat())
    }

    SideEffect { state.goToday = ::goToday }
    LaunchedEffect(days.first().date, today) {
        snapshotFlow { pos.roundToInt() != today }.collect { state.awayFromToday = it }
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
    // [0]: whole row, [1]: a side card (end cards match it).
    val heightFloor = remember(weather) { intArrayOf(0, 0) }

    val centered = pos.roundToInt()
    // Cards less than three slots from the centre are on screen (or fading in/out at the back).
    // Only one end card each side: nothing is drawn beyond it.
    val visible = (floor(pos).toInt() - 2..ceil(pos).toInt() + 2)
        .filter { abs(it - pos) < 3f && it in firstDay - 1..lastDay + 1 }
    fun isEnd(i: Int) = i < firstDay || i > lastDay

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
                    if (isEnd(i)) {
                        // Tinted with yesterday's / tomorrow's colour: the direction you've run out of.
                        EndCard(past = i < firstDay, color = if (i < firstDay) colors[0] else colors[2])
                    } else DayCard(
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
                        // 1 in the centre slot, 0 at a side slot: the background fades between them.
                        highlight = (1f - abs(i - pos)).coerceIn(0f, 1f),
                        onClick = when {
                            offset == 0 -> ::goToday
                            i != centered -> ({ settle(i.toFloat()) })
                            else -> null
                        },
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

        // Cards are laid out at a fixed width (centre or side) and scaled to the width they
        // currently occupy, so their text doesn't re-wrap as they slide between slots.
        fun widthFor(n: Int) = (if (visible[n] == centered) unit * CenterWeight else unit).roundToInt().coerceAtLeast(0)
        // Weather cards size to their content; end cards then take a side card's height.
        val dayPlaceables = measurables.indices.filterNot { isEnd(visible[it]) }
            .associateWith { measurables[it].measure(Constraints.fixedWidth(widthFor(it))) }
        val sideHeight = max(
            dayPlaceables.filterKeys { visible[it] != centered }.values.maxOfOrNull { it.height } ?: 0,
            heightFloor[1],
        )
        heightFloor[1] = sideHeight
        val placeables = measurables.indices.map { n ->
            val p = dayPlaceables[n] ?: measurables[n].measure(
                Constraints.fixed(widthFor(n), sideHeight.takeIf { it > 0 } ?: heightFloor[0])
            )
            p to (visible[n] - pos)
        }
        val height = max(placeables.maxOfOrNull { it.first.height } ?: 0, heightFloor[0])
        heightFloor[0] = height
        layout(constraints.maxWidth, height) {
            placeables.forEach { (p, r) ->
                // 0 for the centre and side slots, rising to 1 at the back slots.
                val turn = (abs(r) - 1f).coerceIn(0f, 1f)
                val fit = if (p.width > 0) cardWidth(r) / p.width else 1f
                // Scaling pivots on the hinge edge, so shift the card to keep its middle on centerX.
                val pivot = if (r < 0) p.width.toFloat() else 0f
                p.placeWithLayer(
                    x = (centerX(r) - pivot - (p.width / 2f - pivot) * fit).roundToInt(),
                    y = (height - p.height) / 2,
                    zIndex = -abs(r),
                ) {
                    // Hinge on the inner edge (hidden under the side card) so the visible outer
                    // part swings away from the viewer and tapers in perspective.
                    transformOrigin = TransformOrigin(if (r < 0) 1f else 0f, 0.5f)
                    rotationY = BackRotation * turn * (if (r < 0) -1f else 1f)
                    scaleX = fit * lerp(1f, BackScale, turn)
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

/**
 * Marks the end of the range: a card tinted with [color] (yesterday's for the past end, tomorrow's
 * for the future end), with diagonal stripes and a clock turning back (past) or forward (future).
 */
@Composable
private fun EndCard(past: Boolean, color: Color) {
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val dark = isSystemInDarkTheme()
    val background = color.copy(alpha = if (dark) 0.16f else 0.18f).compositeOver(surface)
    val stripe = color.copy(alpha = if (dark) 0.13f else 0.16f)
    val icon = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = background,
        modifier = Modifier.semantics { contentDescription = if (past) "No earlier days" else "No later days" },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    // Diagonal stripes, leaning back for the past and forward for the future.
                    val spacing = 12.dp.toPx()
                    val lean = if (past) -size.height else size.height
                    var x = -size.height
                    while (x < size.width + size.height) {
                        drawLine(stripe, Offset(x, size.height), Offset(x + lean, 0f), 5.dp.toPx())
                        x += spacing
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            ClockArrowIcon(past, icon, background, Modifier.size(40.dp))
        }
    }
}

/**
 * A clock face with an arrow running round it (anticlockwise for the past, clockwise for the
 * future), struck through to say time doesn't go further this way. [gap] is the colour behind the
 * icon, used to cut a clean gap either side of the strike.
 */
@Composable
private fun ClockArrowIcon(past: Boolean, color: Color, gap: Color, modifier: Modifier) {
    Canvas(modifier.clearAndSetSemantics { }) {
        val u = size.minDimension / 24f // drawn on a 24-unit grid
        scale(scaleX = if (past) 1f else -1f, scaleY = 1f) {
            val c = Offset(13f * u, 12f * u)
            val r = 8f * u
            val line = 2f * u
            // Rim, open on the left, ending where the arrowhead sits.
            drawArc(
                color, startAngle = 200f, sweepAngle = 300f, useCenter = false,
                topLeft = c - Offset(r, r), size = Size(2 * r, 2 * r),
                style = Stroke(line, cap = StrokeCap.Round),
            )
            // Arrowhead at 200°, pointing anticlockwise along the rim.
            val a = Math.toRadians(200.0)
            val radial = Offset(cos(a).toFloat(), sin(a).toFloat())
            val tangent = Offset(radial.y, -radial.x)
            val tip = c + radial * r
            drawPath(
                Path().apply {
                    moveTo((tip + tangent * 3.5f * u).x, (tip + tangent * 3.5f * u).y)
                    lineTo((tip + radial * 3f * u).x, (tip + radial * 3f * u).y)
                    lineTo((tip - radial * 3f * u).x, (tip - radial * 3f * u).y)
                    close()
                },
                color,
            )
            // Hands.
            drawLine(color, c, c + Offset(0f, -4.5f * u), line, StrokeCap.Round)
            drawLine(color, c, c + Offset(3.2f * u, 2.2f * u), line, StrokeCap.Round)
        }
        // Strike-through, top-left to bottom-right, with a background-coloured margin so it reads as cut.
        val from = Offset(3f * u, 3f * u)
        val to = Offset(21f * u, 21f * u)
        drawLine(gap, from, to, 5f * u, StrokeCap.Round)
        drawLine(color, from, to, 2f * u, StrokeCap.Round)
    }
}

private fun dayName(offset: Int, day: DayWeather): String = when (offset) {
    -1 -> "Yesterday"
    0 -> "Today"
    1 -> "Tomorrow"
    else -> day.date.dayOfWeek.getDisplayName(DateTextStyle.FULL, Locale.getDefault())
}

internal fun formatPrecip(v: Double?, fahrenheit: Boolean): String = when {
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
    highlight: Float,
    onClick: (() -> Unit)?,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val valueStyle = if (emphasized) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
    val (emoji, description) = describeWeather(if (isToday) weather.currentCode ?: day.code else day.code)

    Surface(
        modifier = if (onClick != null) {
            Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClickLabel = "Show $name", onClick = onClick)
        } else Modifier,
        shape = RoundedCornerShape(16.dp),
        color = lerp(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.surfaceContainerHighest, highlight),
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
                isToday && emphasized -> CurrentConditions(
                    temp = formatTemp(weather.currentTemp),
                    feels = "feels ${formatTemp(weather.currentFeels)}",
                    emoji = emoji,
                    description = description,
                    color = muted,
                )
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
            // Chance of rain big, amount in the label.
            Stat(
                label = "Precip · ${formatPrecip(day.precip, weather.fahrenheit)}",
                value = if (day.precipProb != null) "${day.precipProb}%" else "–",
                valueStyle = valueStyle,
            )
        }
    }
}

/**
 * Today's current temperature with feels-like under it, and the weather icon (centred on the
 * number) with the status under it. A long status may run left, up to the feels-like text; if it
 * still doesn't fit, a multi-word status stacks its words on two lines, and only failing that shrinks.
 */
@Composable
private fun CurrentConditions(temp: String, feels: String, emoji: String, description: String, color: Color) {
    val label = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    Layout(
        content = {
            Text(temp, fontSize = 44.sp, lineHeight = TempLineHeight, fontWeight = FontWeight.Light)
            Text(emoji, fontSize = 28.sp)
            Text(feels, style = label, color = color, maxLines = 1, softWrap = false)
            Text(description, style = label, color = color, maxLines = 1, softWrap = false)
            Text(description.replace(' ', '\n'), style = label, color = color, textAlign = TextAlign.Center, softWrap = false)
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = 8.dp.roundToPx()
        val loose = Constraints()
        val tempP = measurables[0].measure(loose)
        val emojiP = measurables[1].measure(loose)
        val feelsP = measurables[2].measure(loose)
        val lineHeight = max(tempP.height, TempLineHeight.roundToPx())
        // Centre of the space right of the number, where the icon (and ideally the status) goes.
        val iconCenter = (tempP.width + gap + width) / 2
        val minLeft = feelsP.width + gap
        val fitted = (width - minLeft).toFloat()
        val oneLine = measurer.measure(description, label, softWrap = false).size.width
        // Stack the words (one per line, at most two lines) when the status won't fit on one line.
        val words = description.split(' ')
        val stack = oneLine > fitted && words.size == 2 &&
            words.all { measurer.measure(it, label, softWrap = false).size.width <= fitted }
        val descP = measurables[if (stack) 4 else 3].measure(loose)
        val scale = if (descP.width > fitted) fitted / descP.width else 1f
        val descLeft = if (scale < 1f) minLeft
        else (iconCenter - descP.width / 2).coerceAtMost(width - descP.width).coerceAtLeast(minLeft)
        // A stacked status grows upwards (its last line level with feels-like) so the card doesn't get
        // taller; the icon moves up just enough to stay clear of it.
        val descY = if (stack) lineHeight + feelsP.height - descP.height else lineHeight
        // Digits sit above the line's middle (no descenders): nudge the icon up to match.
        val centredIconY = (lineHeight - emojiP.height) / 2 - 4.dp.roundToPx()
        val iconY = min(centredIconY, descY - emojiP.height + 4.dp.roundToPx())
        layout(width, lineHeight + max(feelsP.height, descY + descP.height - lineHeight)) {
            tempP.place(0, 0)
            emojiP.place(iconCenter - emojiP.width / 2, iconY)
            feelsP.place(0, lineHeight)
            descP.placeWithLayer(descLeft, descY) {
                transformOrigin = TransformOrigin(0f, 0.5f)
                scaleX = scale
                scaleY = scale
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
