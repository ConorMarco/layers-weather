package dev.cmarco.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cmarco.weather.UiState
import dev.cmarco.weather.data.DayWeather
import dev.cmarco.weather.data.Place
import dev.cmarco.weather.data.Weather
import dev.cmarco.weather.data.describeWeather
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

val DayNames = listOf("Yesterday", "Today", "Tomorrow")

/** One colour per day, shared by the cards and the chart. Validated for CVD separation in both themes. */
@Composable
fun dayColors(): List<Color> =
    // Yesterday yellow, today green, tomorrow blue.
    if (isSystemInDarkTheme()) listOf(Color(0xFFF0B429), Color(0xFF3BAA3B), Color(0xFF3987E5))
    else listOf(Color(0xFFEDA100), Color(0xFF008300), Color(0xFF2A78D6))

fun formatTemp(v: Double?): String = if (v == null) "–" else "${v.roundToInt()}°"

private fun formatPrecip(v: Double?, fahrenheit: Boolean): String = when {
    v == null -> "–"
    fahrenheit -> String.format(Locale.getDefault(), "%.2f in", v)
    else -> String.format(Locale.getDefault(), "%.1f mm", v)
}

@Composable
fun WeatherScreen(
    state: UiState,
    dark: Boolean,
    onRefresh: () -> Unit,
    onToggleUnits: () -> Unit,
    onShowPicker: (Boolean) -> Unit,
    onSearch: (String) -> Unit,
    onPickPlace: (Place) -> Unit,
    onUseDeviceLocation: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 12.dp)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TopBar(state, onRefresh, onToggleUnits, onShowPicker = { onShowPicker(true) })

            if (state.error != null) {
                Text(
                    state.error,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            val weather = state.weather
            val place = state.place
            if (weather == null || place == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when {
                        state.loading -> CircularProgressIndicator()
                        place == null -> Button(onClick = { onShowPicker(true) }) { Text("Choose a place") }
                        else -> Button(onClick = onRefresh) { Text("Retry") }
                    }
                }
            } else {
                DayCards(weather)
                Panel(Modifier.fillMaxWidth().height(200.dp)) {
                    TempChart(weather, Modifier.fillMaxSize().padding(start = 4.dp, end = 10.dp, top = 10.dp, bottom = 6.dp))
                }
                Panel(Modifier.fillMaxWidth().weight(1f)) {
                    RadarMap(place.lat, place.lon, dark, Modifier.fillMaxSize())
                }
            }
        }
    }

    if (state.showPlacePicker) {
        PlacePicker(state, onDismiss = { onShowPicker(false) }, onSearch, onPickPlace, onUseDeviceLocation)
    }
}

@Composable
private fun Panel(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        content = content,
    )
}

@Composable
private fun TopBar(state: UiState, onRefresh: () -> Unit, onToggleUnits: () -> Unit, onShowPicker: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onShowPicker)
                .padding(vertical = 8.dp, horizontal = 4.dp),
        ) {
            Icon(
                Icons.Default.LocationOn,
                contentDescription = "Change place",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                state.place?.name ?: "Choose a place",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onToggleUnits) { Text(if (state.fahrenheit) "°F" else "°C") }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
            }
        }
    }
}

@Composable
private fun DayCards(weather: Weather) {
    val colors = dayColors()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        weather.days.forEachIndexed { i, day ->
            DayCard(
                name = DayNames[i],
                color = colors[i],
                day = day,
                weather = weather,
                isToday = i == 1,
                modifier = Modifier.weight(if (i == 1) 1.4f else 1f),
            )
        }
    }
}

@Composable
private fun DayCard(
    name: String,
    color: Color,
    day: DayWeather,
    weather: Weather,
    isToday: Boolean,
    modifier: Modifier,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val valueStyle = if (isToday) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
    val (emoji, description) = describeWeather(if (isToday) weather.currentCode ?: day.code else day.code)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = if (isToday) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.padding(horizontal = if (isToday) 14.dp else 10.dp, vertical = if (isToday) 16.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (isToday) 8.dp else 6.dp),
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(color, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        name,
                        style = if (isToday) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                Text(
                    day.date.format(DateTimeFormatter.ofPattern("EEE d MMM")),
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                    maxLines = 1,
                )
            }

            if (isToday) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTemp(weather.currentTemp), fontSize = 44.sp, fontWeight = FontWeight.Light)
                    Spacer(Modifier.width(8.dp))
                    Text(emoji, fontSize = 28.sp)
                }
                Text(description, style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 1)
            } else {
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
private fun Stat(
    label: String,
    value: String,
    valueStyle: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
) {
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

@Composable
private fun PlacePicker(
    state: UiState,
    onDismiss: () -> Unit,
    onSearch: (String) -> Unit,
    onPick: (Place) -> Unit,
    onUseDeviceLocation: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a place") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("City name") },
                    trailingIcon = {
                        if (state.searching) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            IconButton(onClick = { onSearch(query) }) {
                                Icon(Icons.Default.Search, contentDescription = "Search")
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                val results = state.searchResults
                if (results != null && results.isEmpty()) {
                    Text(
                        "No places found.",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                    )
                } else if (results != null) {
                    LazyColumn(Modifier.heightIn(max = 240.dp)) {
                        items(results) { place ->
                            Text(
                                place.name,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onPick(place) }
                                    .padding(horizontal = 8.dp, vertical = 12.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onUseDeviceLocation) { Text("Use my location") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
