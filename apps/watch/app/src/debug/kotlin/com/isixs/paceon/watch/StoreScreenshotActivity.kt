package com.isixs.paceon.watch

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.isixs.paceon.watch.ui.PaceOnWearApp
import com.isixs.paceon.watch.ui.WearMetricPage
import com.isixs.paceon.watch.ui.WearMetrics
import com.isixs.paceon.watch.ui.WearUiState

/** Renders the unchanged production UI with offline example values, debug APK only. */
class StoreScreenshotActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView)
            .hide(WindowInsetsCompat.Type.systemBars())
        val page = WearMetricPage.entries.firstOrNull {
            it.name == intent.getStringExtra("page")
        } ?: WearMetricPage.Character
        setContent {
            PaceOnWearApp(
                uiState = WearUiState.Live(
                    page = page,
                    metrics = WearMetrics(
                        heartRateBpm = 148,
                        distanceKm = 1.234,
                        pace = "6′15″",
                        stepsPerMinute = 172,
                        activeDurationSeconds = 465,
                        isMoving = true,
                    ),
                ),
            )
        }
    }
}
