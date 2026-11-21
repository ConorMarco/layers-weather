package dev.cmarco.weather.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale

/** Animated precipitation radar (RainViewer) on a pannable Leaflet map, bundled in assets/radar.html. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun RadarMap(lat: Double, lon: Double, dark: Boolean, modifier: Modifier = Modifier) {
    val url = String.format(
        Locale.US, "file:///android_asset/radar.html?lat=%.4f&lon=%.4f&dark=%d", lat, lon, if (dark) 1 else 0
    )
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                // Identify the app to the OpenStreetMap tile servers, per their usage policy.
                settings.userAgentString += " WeatherApp/1.0 (dev.cmarco.weather)"
                // Opaque, matching the page's own background; a transparent WebView can fail to draw its layers.
                setBackgroundColor(if (dark) 0xFF1A1A19.toInt() else 0xFFE9E9E6.toInt())
                // Attribution links open in the browser instead of replacing the map.
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                        Log.d("RadarMap", "${m.messageLevel()} ${m.message()} (${m.sourceId()}:${m.lineNumber()})")
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                        return true
                    }
                }
                tag = url
                loadUrl(url)
            }
        },
        update = { view ->
            if (view.tag != url) {
                view.tag = url
                view.loadUrl(url)
            }
        },
        onRelease = { it.destroy() },
    )
}
