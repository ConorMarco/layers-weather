package dev.cmarco.weather

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cmarco.weather.data.DeviceLocation
import dev.cmarco.weather.ui.WeatherScreen

class MainActivity : ComponentActivity() {
    private val vm: WeatherViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val dark = isSystemInDarkTheme()
            val context = LocalContext.current
            val colors = when {
                Build.VERSION.SDK_INT >= 31 ->
                    if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) {
                val state by vm.state.collectAsStateWithLifecycle()

                val permission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) vm.useDeviceLocation() else vm.showPlacePicker(true)
                }
                val locate = {
                    if (DeviceLocation.hasPermission(context)) vm.useDeviceLocation()
                    else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                }

                // First run: no saved place yet, so ask for the device location.
                LaunchedEffect(Unit) {
                    if (vm.state.value.place == null) locate()
                }
                LifecycleResumeEffect(Unit) {
                    vm.onResume()
                    onPauseOrDispose { }
                }

                WeatherScreen(
                    state = state,
                    dark = dark,
                    onRefresh = vm::refresh,
                    onToggleUnits = vm::toggleUnits,
                    onShowPicker = vm::showPlacePicker,
                    onSearch = vm::search,
                    onPickPlace = vm::setPlace,
                    onUseDeviceLocation = locate,
                    onToggleStar = vm::toggleStar,
                )
            }
        }
    }
}
