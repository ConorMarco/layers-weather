package dev.cmarco.weather.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.cmarco.weather.data.DayWeather
import dev.cmarco.weather.data.Weather
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

private val GutterLeft = 34.dp
private val ScaleGap = 2.dp
private val GutterBottom = 18.dp
private val PadTop = 6.dp

/**
 * Hourly temperature for yesterday, today and tomorrow on a shared 0–24h axis. Drag to read values;
 * the hour being read ([selectedHour], 0..24, or null for none) is held by the caller so it can be cleared.
 */
@Composable
fun TempChart(
    weather: Weather,
    selectedHour: Int?,
    onSelectHour: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectHour by rememberUpdatedState(onSelectHour)
    val colors = dayColors()
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = muted)
    val measurer = rememberTextMeasurer()
    // Precipitation scale on the right, its labels centred on one another. The chart runs up to the shorter
    // ones; 100% pokes back into its top corner, which is usually empty.
    val scale = listOf(0, 50, 100).map { it to measurer.measure("$it%", labelStyle) }
    val scaleCenter = scale.last().second.size.width / 2f // from the right edge
    val gutterRight = scaleCenter + scale[1].second.size.width / 2f + with(LocalDensity.current) { ScaleGap.toPx() }
    val is24h = DateFormat.is24HourFormat(LocalContext.current)

    // Yesterday, today, tomorrow. Each series runs 0..24: the point at 24:00 is the next day's midnight reading.
    val series = remember(weather) {
        (-1..1).map { offset ->
            val i = weather.todayIndex + offset
            weather.days[i].hourly + listOf(weather.days.getOrNull(i + 1)?.hourly?.firstOrNull())
        }
    }
    val values = series.flatten().filterNotNull()
    // Today's chance and amount of precipitation per hour: entry k covers k:00 to k+1:00. Open-Meteo stamps
    // each with the end of its hour, so that's today's hours 1..23 then tomorrow's midnight. Entry 24, the
    // hour after that, is only for the readout.
    val (chances, amounts) = remember(weather) {
        fun hours(of: (DayWeather) -> List<Double?>) =
            of(weather.days[weather.todayIndex]).drop(1) + of(weather.days[weather.todayIndex + 1]).take(2)
        hours { it.hourlyPrecipProb } to hours { it.hourlyPrecip }
    }
    val rain = remember(chances) { chances.take(24).map { it ?: 0.0 } }
    val rainColor = colors[2].copy(alpha = 0.22f)

    Column(modifier) {
        // Legend doubles as the readout for the selected hour. Spread across the chart: yesterday at the
        // left edge, tomorrow at the right, equal gaps either side of today.
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 6.dp, bottom = 4.dp).shrinkToFitWidth(),
        ) {
            DayNames.forEachIndexed { i, name ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    // The least gap between days, when there's no room to spare.
                    modifier = Modifier.padding(start = if (i > 0) 10.dp else 0.dp),
                ) {
                    LegendSwatch(i, colors[i])
                    Spacer(Modifier.width(4.dp))
                    Text(name, style = MaterialTheme.typography.labelLarge, color = muted)
                    selectedHour?.let { h ->
                        Spacer(Modifier.width(4.dp))
                        Text(
                            formatTemp(series[i].getOrNull(h)),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = ink,
                        )
                    }
                }
            }
        }

        if (values.isEmpty()) return@Column

        val (lo, hi, step) = remember(values) { yScale(values.min(), values.max()) }

        Canvas(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .semantics {
                    contentDescription = "Hourly temperature for yesterday, today and tomorrow, over today's chance of precipitation"
                }
                .pointerInput(weather, gutterRight) {
                    val left = GutterLeft.toPx()
                    fun pick(x: Float) {
                        val frac = ((x - left) / (size.width - left - gutterRight)).coerceIn(0f, 1f)
                        selectHour((frac * 24).roundToInt())
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        pick(down.position.x)
                        drag(down.id) {
                            pick(it.position.x)
                            it.consume()
                        }
                    }
                }
        ) {
            val left = GutterLeft.toPx()
            val top = PadTop.toPx()
            val right = size.width - gutterRight
            val plotW = right - left
            val plotH = size.height - top - GutterBottom.toPx()
            fun x(hour: Float) = left + plotW * hour / 24f
            fun y(v: Double) = top + plotH * (1f - ((v - lo) / (hi - lo)).toFloat())

            // Today's chance of precipitation, behind everything else.
            if (rain.any { it > 0.0 }) drawRain(rain, rainColor, ::x, top, top + plotH)

            // Its scale on the right: always 0 to 100%, whatever the forecast.
            scale.forEach { (percent, text) ->
                val ty = top + plotH * (1f - percent / 100f)
                drawText(
                    text,
                    topLeft = Offset(size.width - scaleCenter - text.size.width / 2f, ty - text.size.height / 2f),
                )
            }

            // Horizontal grid + y labels
            var tick = lo
            while (tick <= hi + 1e-6) {
                val ty = y(tick)
                // The top line stops short of the 100% label instead of running into it.
                val end = if (ty > top + 1f) right else minOf(right, size.width - scaleCenter * 2 - 2.dp.toPx())
                drawLine(grid, Offset(left, ty), Offset(end, ty), strokeWidth = 1.dp.toPx())
                val text = measurer.measure("${tick.roundToInt()}°", labelStyle)
                drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), ty - text.size.height / 2f))
                tick += step
            }
            // x labels; while scrubbing, the selected time sits under the line with the precipitation for the
            // hour starting then beside it, and any axis label they would collide with is hidden.
            val labelY = top + plotH + 4.dp.toPx()
            val gap = 8.dp.toPx()
            var taken: ClosedFloatingPointRange<Float>? = null
            selectedHour?.let { h ->
                val time = measurer.measure(
                    hourLabel(h, is24h, long = true), labelStyle.copy(color = ink, fontWeight = FontWeight.Bold)
                )
                val timeX = (x(h.toFloat()) - time.size.width / 2f).coerceIn(left, right - time.size.width)
                val timeEnd = timeX + time.size.width
                drawText(time, topLeft = Offset(timeX, labelY))

                val chance = chances[h]?.let { "${it.roundToInt()}%" } ?: "–"
                val rainText = measurer.measure(
                    "$chance · ${formatPrecip(amounts[h], weather.fahrenheit)}", labelStyle.copy(color = ink),
                    softWrap = false,
                )
                val dropHeight = rainText.size.height * 0.65f
                val dropWidth = dropHeight * RaindropAspect
                val rainWidth = dropWidth + 4.dp.toPx() + rainText.size.width
                // To the right of the time while that fits, then to the left. If neither side has room
                // (small screen, large font), whichever has more, running on under the scales.
                val fitsRight = timeEnd + gap + rainWidth <= right
                val fitsLeft = timeX - gap - rainWidth >= left
                val onRight = fitsRight || (!fitsLeft && right - timeEnd >= timeX - left)
                val rainX = if (onRight) timeEnd + gap else timeX - gap - rainWidth
                drawRaindrop(
                    colors[2], Offset(rainX + dropWidth / 2f, labelY + rainText.size.height / 2f), dropHeight
                )
                drawText(rainText, topLeft = Offset(rainX + rainWidth - rainText.size.width, labelY))
                taken = minOf(timeX, rainX)..maxOf(timeEnd, rainX + rainWidth)
            }
            for (h in 0..24 step 6) {
                val text = measurer.measure(hourLabel(h, is24h, long = false), labelStyle)
                val tx = (x(h.toFloat()) - text.size.width / 2f).coerceIn(left, right - text.size.width)
                val hidden = taken?.let { tx < it.endInclusive + gap && tx + text.size.width + gap > it.start } ?: false
                if (!hidden) drawText(text, topLeft = Offset(tx, labelY))
            }

            // "Now" marker
            val nowX = x(weather.nowHour)
            drawLine(
                muted, Offset(nowX, top), Offset(nowX, top + plotH),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
            )

            fun linePath(values: List<Double?>): Path {
                val path = Path()
                var penDown = false
                values.forEachIndexed { h, v ->
                    if (v == null) {
                        penDown = false
                    } else {
                        if (penDown) path.lineTo(x(h.toFloat()), y(v)) else path.moveTo(x(h.toFloat()), y(v))
                        penDown = true
                    }
                }
                return path
            }

            // Yesterday: dotted line behind the others, its dots half a step out of phase with tomorrow's.
            drawDots(series[0], colors[0], phase = 0.5f, ::x, ::y)

            // Today: solid line.
            drawPath(
                linePath(series[1]), colors[1],
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // Tomorrow: dotted line in the foreground.
            drawDots(series[2], colors[2], phase = 0f, ::x, ::y)

            // Current temperature dot on today's line
            weather.currentTemp?.let { t ->
                val c = Offset(nowX, y(t.coerceIn(lo, hi)))
                drawCircle(surface, 6.dp.toPx(), c)
                drawCircle(colors[1], 4.dp.toPx(), c)
            }

            // Scrub crosshair
            selectedHour?.let { h ->
                val sx = x(h.toFloat())
                drawLine(ink, Offset(sx, top), Offset(sx, top + plotH), strokeWidth = 1.dp.toPx())
                series.forEachIndexed { i, s ->
                    s.getOrNull(h)?.let { v ->
                        drawCircle(surface, 6.dp.toPx(), Offset(sx, y(v)))
                        drawCircle(colors[i], 4.dp.toPx(), Offset(sx, y(v)))
                    }
                }
            }
        }
    }
}

/**
 * Smoothed area for hourly chances of precipitation (0..100): each hour's chance is placed at the middle of its hour
 * and joined with a monotone cubic, so the curve never dips below zero or overshoots between hours.
 */
private fun DrawScope.drawRain(
    percents: List<Double>,
    color: Color,
    x: (Float) -> Float,
    top: Float,
    bottom: Float,
) {
    val frac = percents.map { (it / 100.0).coerceIn(0.0, 1.0).toFloat() }
    val hours = listOf(0f) + frac.indices.map { it + 0.5f } + listOf(frac.size.toFloat())
    val levels = listOf(frac.first()) + frac + listOf(frac.last())
    val px = hours.map(x)
    val py = levels.map { bottom - (bottom - top) * it }
    val tangents = monotoneTangents(px, py)

    val path = Path()
    path.moveTo(px.first(), bottom)
    path.lineTo(px.first(), py.first())
    for (i in 0 until px.size - 1) {
        val third = (px[i + 1] - px[i]) / 3f
        path.cubicTo(
            px[i] + third, py[i] + tangents[i] * third,
            px[i + 1] - third, py[i + 1] - tangents[i + 1] * third,
            px[i + 1], py[i + 1],
        )
    }
    path.lineTo(px.last(), bottom)
    path.close()
    drawPath(path, color)
}

/** Width of [drawRaindrop]'s drop relative to its height. */
private const val RaindropAspect = 0.68f

/** A filled raindrop, point up, [height] tall and centred on [center]. */
private fun DrawScope.drawRaindrop(color: Color, center: Offset, height: Float) {
    val radius = height * RaindropAspect / 2f
    val tip = center.y - height / 2f
    val middle = center.y + height / 2f - radius
    val path = Path()
    path.moveTo(center.x, tip)
    path.cubicTo(center.x + radius * 0.3f, tip + height * 0.2f, center.x + radius, middle - radius * 0.7f, center.x + radius, middle)
    path.arcTo(Rect(Offset(center.x, middle), radius), 0f, 180f, forceMoveTo = false)
    path.cubicTo(center.x - radius, middle - radius * 0.7f, center.x - radius * 0.3f, tip + height * 0.2f, center.x, tip)
    path.close()
    drawPath(path, color)
}

/** Fritsch–Butland tangents: a cubic through these points with these slopes stays monotone between them. */
internal fun monotoneTangents(xs: List<Float>, ys: List<Float>): List<Float> {
    val n = xs.size
    if (n < 2) return List(n) { 0f }
    val h = (0 until n - 1).map { xs[it + 1] - xs[it] }
    val d = (0 until n - 1).map { (ys[it + 1] - ys[it]) / h[it] }
    return List(n) { i ->
        when {
            i == 0 -> d[0]
            i == n - 1 -> d[n - 2]
            d[i - 1] * d[i] <= 0f -> 0f
            else -> 3f * (h[i - 1] + h[i]) / ((2f * h[i] + h[i - 1]) / d[i - 1] + (h[i] + 2f * h[i - 1]) / d[i])
        }
    }
}

/**
 * Lays the content out on one line, at least as wide as the space available, then scales it down if its
 * natural width is more than that (small screen or large font). Keeps its unscaled height, so nothing below it moves.
 */
private fun Modifier.shrinkToFitWidth() = layout { measurable, constraints ->
    val p = measurable.measure(Constraints(minWidth = constraints.maxWidth))
    val fit = if (p.width > constraints.maxWidth) constraints.maxWidth / p.width.toFloat() else 1f
    layout(constraints.maxWidth, p.height) {
        p.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0f, 0.5f)
            scaleX = fit
            scaleY = fit
        }
    }
}

private val DotWidth = 2.5.dp
private val DotSpacing = 5.dp

/**
 * Dotted line through hourly values. Dots are spaced per hourly segment rather than along the whole
 * path, so two lines that run close together get the same dot count per segment and `phase` 0 vs 0.5
 * keeps their dots interleaved instead of drifting in and out of alignment.
 */
private fun DrawScope.drawDots(
    values: List<Double?>,
    color: Color,
    phase: Float,
    x: (Float) -> Float,
    y: (Double) -> Float,
) {
    val radius = DotWidth.toPx() / 2f
    val spacing = DotSpacing.toPx()
    for (h in 0 until values.size - 1) {
        val v0 = values[h] ?: continue
        val v1 = values[h + 1] ?: continue
        val p0 = Offset(x(h.toFloat()), y(v0))
        val p1 = Offset(x(h + 1f), y(v1))
        val n = max(1, ((p1 - p0).getDistance() / spacing).roundToInt())
        for (i in 0 until n) drawCircle(color, radius, lerp(p0, p1, (i + phase) / n))
    }
    // Close off the final point for the in-phase line.
    if (phase == 0f) values.indexOfLast { it != null }.takeIf { it >= 0 }?.let { last ->
        drawCircle(color, radius, Offset(x(last.toFloat()), y(values[last]!!)))
    }
}

/** Legend key drawn in the same style as the day's mark: dotted for yesterday and tomorrow, solid for today. */
@Composable
private fun LegendSwatch(day: Int, color: Color) {
    Canvas(Modifier.size(width = 16.dp, height = 10.dp)) {
        val mid = size.height / 2f
        when (day) {
            1 -> drawLine(color, Offset(0f, mid), Offset(size.width, mid), 3.dp.toPx(), StrokeCap.Round)
            else -> drawLine(
                color, Offset(1.dp.toPx(), mid), Offset(size.width, mid), DotWidth.toPx(), StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(0f, DotSpacing.toPx())),
            )
        }
    }
}

/** Returns (min, max, step) snapped to round numbers with roughly 3–5 gridlines. */
internal fun yScale(min: Double, max: Double): Triple<Double, Double, Double> {
    val raw = (max - min) / 3.0
    val step = listOf(1.0, 2.0, 5.0, 10.0, 20.0, 50.0).firstOrNull { it >= raw } ?: 50.0
    val lo = floor(min / step) * step
    var hi = ceil(max / step) * step
    if (hi <= lo) hi = lo + step
    return Triple(lo, hi, step)
}

private fun hourLabel(hour: Int, is24h: Boolean, long: Boolean): String {
    val h = hour % 24
    if (is24h) return if (long) "%02d:00".format(hour) else "%02d".format(hour)
    val h12 = if (h % 12 == 0) 12 else h % 12
    val suffix = if (h < 12) "am" else "pm"
    return if (long) "$h12 $suffix" else "$h12${suffix[0]}"
}
