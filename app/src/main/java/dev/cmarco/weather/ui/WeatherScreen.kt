package dev.cmarco.weather.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import dev.cmarco.weather.samePlace
import kotlinx.coroutines.flow.drop
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.cmarco.weather.UiState
import dev.cmarco.weather.data.Place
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
    onToggleStar: (Place) -> Unit,
) {
    // The place panel slides in from the left. The view model's showPlacePicker drives it, so it also
    // opens by itself when there is no place yet.
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val keyboard = LocalSoftwareKeyboardController.current
    val closed by rememberUpdatedState { onShowPicker(false) }
    LaunchedEffect(state.showPlacePicker) {
        if (state.showPlacePicker) drawerState.open() else drawerState.close()
    }
    LaunchedEffect(drawerState) {
        snapshotFlow { drawerState.currentValue }.drop(1).collect {
            if (it == DrawerValue.Closed) {
                keyboard?.hide()
                closed()
            }
        }
    }
    BackHandler(enabled = drawerState.isOpen) { onShowPicker(false) }

    ModalNavigationDrawer(
        drawerState = drawerState,
        // Swiping only closes it: when closed, sideways swipes belong to the cards and the map.
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            PlacePanel(state, onSearch, onPickPlace, onUseDeviceLocation, onToggleStar)
        },
    ) {
        MainContent(state, dark, onRefresh, onToggleUnits, onShowPicker)
    }
}

@Composable
private fun MainContent(
    state: UiState,
    dark: Boolean,
    onRefresh: () -> Unit,
    onToggleUnits: () -> Unit,
    onShowPicker: (Boolean) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 12.dp)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val carousel = rememberDayCarouselState()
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
                // Hour being read off the chart; tapping today in the cards clears it.
                var selectedHour by remember(weather) { mutableStateOf<Int?>(null) }
                Box(
                    Modifier.layout { measurable, constraints ->
                        // Tuck the cards up into the top bar: the centre card rises into the empty
                        // middle of the bar, below its text.
                        val pull = 18.dp.roundToPx()
                        val p = measurable.measure(constraints)
                        layout(p.width, p.height - pull) { p.place(0, -pull) }
                    },
                ) {
                    DayCarousel(weather, carousel, onToday = { selectedHour = null })
                    // Under the right-hand card, where the taller centre card leaves space: appears once
                    // the cards are scrolled away from today, and brings them back.
                    androidx.compose.animation.AnimatedVisibility(
                        carousel.awayFromToday,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.BottomEnd),
                    ) {
                        FilledTonalButton(
                            onClick = carousel::scrollToToday,
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text("Today") }
                    }
                }
                Panel(Modifier.fillMaxWidth().height(170.dp)) {
                    TempChart(
                        weather,
                        selectedHour,
                        onSelectHour = { selectedHour = it },
                        Modifier.fillMaxSize().padding(start = 4.dp, end = 10.dp, top = 10.dp, bottom = 6.dp),
                    )
                }
                Panel(Modifier.fillMaxWidth().weight(1f)) {
                    RadarMap(place.lat, place.lon, dark, Modifier.fillMaxSize())
                }
            }
        }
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
                .clickable(onClickLabel = "Change place", onClick = onShowPicker)
                .padding(vertical = 8.dp, horizontal = 4.dp),
        ) {
            Icon(
                Icons.Default.LocationOn,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                state.place?.name ?: "Choose a place",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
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

/**
 * Left panel: the starred places (and the place on screen, which can be starred) in alphabetical
 * order, then search and the device location.
 */
@Composable
private fun PlacePanel(
    state: UiState,
    onSearch: (String) -> Unit,
    onPick: (Place) -> Unit,
    onUseDeviceLocation: () -> Unit,
    onToggleStar: (Place) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    // Results show while there's a query; clearing it brings back "Use my location".
    val results = state.searchResults?.takeIf { query.isNotBlank() }
    val current = state.place
    // One alphabetical list: the starred places, plus the place on screen (highlighted, with an
    // empty star) if it isn't starred.
    val places = (if (current != null && !state.isStarred(current)) state.starred + current else state.starred)
        .sortedBy { it.name.lowercase() }
    val listState = rememberLazyListState()
    // Index of the search field in the list below: title, places, spacer.
    val searchIndex = 1 + places.size + 1
    LaunchedEffect(results) {
        if (results != null) listState.animateScrollToItem(searchIndex)
    }
    val scope = rememberCoroutineScope()
    // Picking a place keeps the panel open: clear the search and go back to the top of the list.
    val pick: (Place) -> Unit = { place ->
        query = ""
        onPick(place)
        scope.launch { listState.animateScrollToItem(0) }
    }
    val useDevice = {
        query = ""
        onUseDeviceLocation()
        scope.launch { listState.animateScrollToItem(0) }
        Unit
    }

    ModalDrawerSheet(Modifier.width(320.dp)) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().imePadding()) {
            item {
                Text(
                    "Places",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 28.dp, end = 16.dp, top = 20.dp, bottom = 12.dp),
                )
            }
            items(places) { place ->
                val showing = current != null && place.samePlace(current)
                NavigationDrawerItem(
                    icon = locationIcon(state, place),
                    label = { Text(place.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    selected = showing,
                    onClick = { pick(place) },
                    badge = { StarButton(state.isStarred(place), place.name) { onToggleStar(place) } },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
            item { Spacer(Modifier.height(16.dp)) }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search for a city") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        when {
                            state.searching -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            query.isNotEmpty() -> IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Clear, contentDescription = "Clear search")
                            }
                        }
                    },
                    shape = RoundedCornerShape(28.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            item { Spacer(Modifier.height(8.dp)) }
            if (results != null) {
                if (results.isEmpty()) {
                    item { Hint("No places found.") }
                }
                items(results) { place ->
                    NavigationDrawerItem(
                        label = { Text(place.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        selected = false,
                        onClick = { pick(place) },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            } else {
                item {
                    NavigationDrawerItem(
                        icon = { Icon(Icons.Default.LocationOn, contentDescription = null) },
                        label = { Text("Use my location") },
                        selected = false,
                        onClick = useDevice,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        }
    }
}

/** A location pin for the device's own location (whether on screen or in the starred list). */
private fun locationIcon(state: UiState, place: Place): (@Composable () -> Unit)? =
    if (place.device || state.devicePlace?.samePlace(place) == true) {
        { Icon(Icons.Default.LocationOn, contentDescription = "My location") }
    } else null

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun StarButton(starred: Boolean, name: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            if (starred) Icons.Default.Star else StarOutline,
            contentDescription = if (starred) "Unstar $name" else "Star $name",
            tint = if (starred) StarColor else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val StarColor = Color(0xFFF2A900)

/** Material "star_border" (not in the core icon set). */
private val StarOutline: ImageVector = ImageVector.Builder("StarOutline", 24.dp, 24.dp, 24f, 24f)
    .addPath(
        addPathNodes(
            "M22,9.24l-7.19,-0.62L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21 12,17.27 18.18,21l-1.63,-7.03L22,9.24z" +
                "M12,15.4l-3.76,2.27 1,-4.28 -3.32,-2.88 4.38,-0.38L12,6.1l1.71,4.04 4.38,0.38 -3.32,2.88 1,4.28L12,15.4z"
        ),
        fill = SolidColor(Color.Black),
    )
    .build()
