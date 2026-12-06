package com.isixs.paceon.watch.ui

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.wear.compose.material3.Text
import com.isixs.paceon.watch.R
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.min

private val PaceOnNavy = Color(0xFF071A34)
private val PaceOnPurple = Color(0xFF654AFF)
private val PaceOnSelected = Color(0xFFE5DCFB)
private val PaceOnSurface = Color.White

private val Pretendard =
    FontFamily(
        Font(R.font.pretendard_regular, FontWeight.Normal),
        Font(R.font.pretendard_semibold, FontWeight.SemiBold),
        Font(R.font.pretendard_bold, FontWeight.Bold),
    )

@Composable
fun PaceOnWearApp(
    uiState: WearUiState = WearUiState.Ready,
    onPauseRequested: () -> Unit = {},
    onResumeRequested: () -> Unit = {},
    onMetricPageRequested: (WearMetricPage) -> Unit = {},
) {
    val liveState = uiState as? WearUiState.Live
    val currentOnMetricPageRequested by rememberUpdatedState(onMetricPageRequested)

    LaunchedEffect(liveState?.mode, liveState?.page) {
        if (liveState?.mode == WearRunMode.Running) {
            delay(METRIC_PAGE_AUTO_ADVANCE_MS)
            currentOnMetricPageRequested(liveState.page.next())
        }
    }

    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxSize()
                .background(PaceOnNavy),
        contentAlignment = Alignment.Center,
    ) {
        val scale = min(maxWidth.value / 192f, maxHeight.value / 192f)

        Box(
            modifier =
                Modifier
                    .size(192.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        clip = true
                        shape = CircleShape
                    }
                    .background(PaceOnNavy),
        ) {
            when (uiState) {
                WearUiState.Ready -> WearReadyScreen()
                WearUiState.ExerciseBlocked -> WearExerciseBlockedScreen()
                WearUiState.Syncing -> WearSyncingScreen()
                is WearUiState.Countdown -> WearCountdownScreen(uiState.seconds)
                WearUiState.Disconnected -> WearDisconnectedScreen()
                is WearUiState.Completed -> WearCompletedScreen(uiState.result)
                WearUiState.PausePending -> WearPausePendingScreen()
                WearUiState.ResumePending -> WearResumePendingScreen()
                WearUiState.EndPending -> WearEndPendingScreen()
                is WearUiState.Live ->
                    WearLiveScreen(
                        state = uiState,
                        onActionRequested = {
                            if (uiState.mode == WearRunMode.Running) {
                                onPauseRequested()
                            } else {
                                onResumeRequested()
                            }
                        },
                        onNextPage = { onMetricPageRequested(uiState.page.next()) },
                    )
            }
        }
    }
}

private const val METRIC_PAGE_AUTO_ADVANCE_MS = 3_000L
private const val METRIC_PAGE_CROSSFADE_MS = 220

@Composable
fun WearReadyScreen() {
    StatusMessageScreen(
        eyebrow = R.string.wear_ready_eyebrow,
        image = R.drawable.momo_stable_48,
        headline = R.string.wear_ready_headline,
        detail = R.string.wear_ready_detail,
    )
}

@Composable
fun WearExerciseBlockedScreen() {
    StatusMessageScreen(
        eyebrow = R.string.wear_exercise_blocked_eyebrow,
        image = R.drawable.momo_stable_48,
        headline = R.string.wear_exercise_blocked_headline,
        detail = R.string.wear_exercise_blocked_detail,
    )
}

@Composable
fun WearSyncingScreen() {
    StatusMessageScreen(
        eyebrow = R.string.wear_syncing_eyebrow,
        image = R.drawable.momo_stable_48,
        headline = R.string.wear_syncing_headline,
        detail = R.string.wear_syncing_detail,
    )
}

@Composable
fun WearCountdownScreen(seconds: Int) {
    require(seconds in 0..3) { "Countdown must be between 0 and 3." }

    Column(
        modifier =
            Modifier
                .offset(x = 20.dp, y = 22.dp)
                .width(152.dp)
                .height(148.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PaceOnText(
            text = stringResource(R.string.wear_countdown_eyebrow),
            width = 152,
            height = 18,
            fontSize = 12,
            lineHeight = 18,
            weight = FontWeight.SemiBold,
            color = PaceOnSelected,
        )
        Spacer4()
        PaceOnText(
            text = if (seconds == 0) stringResource(R.string.wear_countdown_go) else seconds.toString(),
            width = 152,
            height = 76,
            fontSize = if (seconds == 0) 40 else 64,
            lineHeight = 76,
            weight = FontWeight.Bold,
            color = PaceOnSurface,
        )
        Spacer4()
        PaceOnText(
            text = stringResource(R.string.wear_countdown_detail),
            width = 144,
            height = 36,
            fontSize = 12,
            lineHeight = 18,
            color = PaceOnSelected,
        )
    }
}

@Composable
fun WearDisconnectedScreen() {
    StatusMessageScreen(
        eyebrow = R.string.wear_disconnected_eyebrow,
        image = R.drawable.momo_stable_48,
        headline = R.string.wear_disconnected_headline,
        detail = R.string.wear_disconnected_detail,
    )
}

@Composable
fun WearCompletedScreen(result: WearRunResult) {
    Column(
        modifier =
            Modifier
                .offset(x = 24.dp, y = 14.dp)
                .size(width = 144.dp, height = 164.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PaceOnText(
            text = stringResource(R.string.wear_result_title),
            width = 144,
            height = 22,
            fontSize = 16,
            lineHeight = 22,
            weight = FontWeight.Bold,
            color = PaceOnSurface,
        )
        Row(modifier = Modifier.size(width = 144.dp, height = 70.dp)) {
            ResultMetric(
                label = stringResource(R.string.wear_result_average_pace),
                value = result.averagePace,
                unit = stringResource(R.string.wear_per_km),
            )
            ResultMetric(
                label = stringResource(R.string.wear_result_distance),
                value = String.format(Locale.US, "%.2f", result.distanceKm),
                unit = stringResource(R.string.wear_km),
            )
        }
        Row(modifier = Modifier.size(width = 144.dp, height = 70.dp)) {
            ResultMetric(
                label = stringResource(R.string.wear_result_average_speed),
                value =
                    result.averageSpeedKilometersPerHour?.let {
                        String.format(Locale.US, "%.1f", it)
                    } ?: "—",
                unit = stringResource(R.string.wear_kilometers_per_hour),
            )
            ResultMetric(
                label = stringResource(R.string.wear_result_average_heart_rate),
                value = result.averageHeartRateBpm?.toString() ?: "—",
                unit = stringResource(R.string.wear_bpm),
            )
        }
    }
}

@Composable
private fun ResultMetric(
    label: String,
    value: String,
    unit: String,
) {
    Column(
        modifier = Modifier.size(width = 72.dp, height = 70.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PaceOnText(
            text = label,
            width = 72,
            height = 18,
            fontSize = 10,
            lineHeight = 18,
            color = PaceOnSelected,
        )
        PaceOnText(
            text = value,
            width = 72,
            height = 32,
            fontSize = 21,
            lineHeight = 32,
            weight = FontWeight.Bold,
            color = PaceOnSurface,
        )
        PaceOnText(
            text = unit,
            width = 72,
            height = 16,
            fontSize = 9,
            lineHeight = 16,
            color = PaceOnSelected,
        )
    }
}

@Composable
fun WearPausePendingScreen() {
    StatusMessageScreen(
        eyebrow = R.string.wear_request_pending_eyebrow,
        image = R.drawable.momo_running_48,
        headline = R.string.wear_pause_pending_headline,
        detail = R.string.wear_request_pending_detail,
    )
}

@Composable
fun WearResumePendingScreen() {
    StatusMessageScreen(
        eyebrow = R.string.wear_request_pending_eyebrow,
        image = R.drawable.momo_stable_48,
        headline = R.string.wear_resume_pending_headline,
        detail = R.string.wear_request_pending_detail,
    )
}

@Composable
fun WearEndPendingScreen() {
    StatusMessageScreen(
        eyebrow = R.string.wear_request_pending_eyebrow,
        image = R.drawable.momo_stable_48,
        headline = R.string.wear_end_pending_headline,
        detail = R.string.wear_end_pending_detail,
    )
}

@Composable
fun WearLiveScreen(
    state: WearUiState.Live,
    onActionRequested: () -> Unit,
    onNextPage: () -> Unit,
) {
    val modeLabel =
        stringResource(
            if (state.mode == WearRunMode.Running) {
                R.string.wear_running
            } else {
                R.string.wear_paused
            },
        )
    val pageLabel =
        stringResource(
            when (state.page) {
                WearMetricPage.Character -> R.string.wear_page_character
                WearMetricPage.HeartRate -> R.string.wear_page_heart_rate
                WearMetricPage.Distance -> R.string.wear_page_distance
                WearMetricPage.Pace -> R.string.wear_page_pace
            },
        )

    PaceOnText(
        text = stringResource(R.string.wear_live_title, modeLabel, pageLabel),
        modifier = Modifier.offset(x = 22.dp, y = 14.dp),
        width = 148,
        height = 18,
        fontSize = 12,
        lineHeight = 18,
        weight = FontWeight.SemiBold,
        color = PaceOnSelected,
    )

    Box(
        modifier =
            Modifier
                .offset(x = 22.dp, y = 34.dp)
                .size(width = 148.dp, height = 82.dp)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.wear_next_metric),
                    onClick = onNextPage,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(
            targetState = state.page,
            animationSpec = tween(durationMillis = METRIC_PAGE_CROSSFADE_MS),
            label = "metric-page",
        ) { page ->
            when (page) {
                WearMetricPage.Character ->
                    TokiAnimation(
                        isMoving =
                            state.mode == WearRunMode.Running &&
                                state.metrics.isMoving,
                        modifier = Modifier.size(82.dp),
                    )

                WearMetricPage.HeartRate -> {
                    val value = state.metrics.heartRateBpm?.toString() ?: "—"
                    val unit =
                        if (state.metrics.heartRateBpm == null) {
                            stringResource(R.string.wear_measuring_heart_rate)
                        } else {
                            stringResource(R.string.wear_bpm)
                        }
                    MetricValue(value = value, unit = unit, fontSize = 52)
                }

                WearMetricPage.Distance ->
                    MetricValue(
                        value = String.format(Locale.US, "%.2f", state.metrics.distanceKm),
                        unit = stringResource(R.string.wear_km),
                        fontSize = 52,
                    )

                WearMetricPage.Pace ->
                    MetricValue(
                        value = state.metrics.pace,
                        unit =
                            stringResource(
                                if (state.mode == WearRunMode.Running) {
                                    R.string.wear_per_km
                                } else {
                                    R.string.wear_paused_per_km
                                },
                            ),
                        fontSize = 46,
                    )
            }
        }
    }

    Image(
        painter =
            painterResource(
                when (state.page) {
                    WearMetricPage.Character -> R.drawable.pages_1
                    WearMetricPage.HeartRate -> R.drawable.pages_2
                    WearMetricPage.Distance -> R.drawable.pages_3
                    WearMetricPage.Pace -> R.drawable.pages_4
                },
            ),
        contentDescription = null,
        modifier =
            Modifier
                .offset(x = 76.dp, y = 120.dp)
                .size(width = 40.dp, height = 6.dp),
        contentScale = ContentScale.FillBounds,
    )

    PaceOnActionButton(
        label =
            stringResource(
                if (state.mode == WearRunMode.Running) {
                    R.string.wear_pause
                } else {
                    R.string.wear_resume
                },
            ),
        onClick = onActionRequested,
        modifier = Modifier.offset(x = 42.dp, y = 130.dp),
    )
}

@Composable
private fun TokiAnimation(
    isMoving: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val description = stringResource(R.string.wear_momo_description)
    val resourceId =
        if (isMoving) {
            R.drawable.toki_running_256
        } else {
            R.drawable.toki_idle_256
        }
    val drawable =
        remember(resourceId) {
            ImageDecoder.decodeDrawable(
                ImageDecoder.createSource(context.resources, resourceId),
            ) as AnimatedImageDrawable
        }

    DisposableEffect(drawable) {
        drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
        drawable.start()
        onDispose { drawable.stop() }
    }

    AndroidView(
        modifier = modifier,
        factory = { imageContext ->
            ImageView(imageContext).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = description
                setImageDrawable(drawable)
            }
        },
        update = { imageView ->
            imageView.contentDescription = description
            if (imageView.drawable !== drawable) {
                imageView.setImageDrawable(drawable)
            }
        },
    )
}

@Composable
private fun StatusMessageScreen(
    @StringRes eyebrow: Int,
    @DrawableRes image: Int,
    @StringRes headline: Int,
    @StringRes detail: Int,
) {
    Column(
        modifier =
            Modifier
                .offset(x = 20.dp, y = 22.dp)
                .width(152.dp)
                .height(150.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PaceOnText(
            text = stringResource(eyebrow),
            width = 152,
            height = 18,
            fontSize = 12,
            lineHeight = 18,
            weight = FontWeight.SemiBold,
            color = PaceOnSelected,
        )
        Spacer4()
        Image(
            painter = painterResource(image),
            contentDescription = stringResource(R.string.wear_momo_description),
            modifier = Modifier.size(48.dp),
            contentScale = ContentScale.FillBounds,
        )
        Spacer4()
        PaceOnText(
            text = stringResource(headline),
            width = 152,
            height = 26,
            fontSize = 20,
            lineHeight = 26,
            weight = FontWeight.Bold,
            color = PaceOnSurface,
        )
        Spacer4()
        PaceOnText(
            text = stringResource(detail),
            width = 144,
            height = 36,
            fontSize = 12,
            lineHeight = 18,
            color = PaceOnSelected,
        )
    }
}

@Composable
private fun MetricValue(
    value: String,
    unit: String,
    fontSize: Int,
) {
    Column(
        modifier = Modifier.size(width = 148.dp, height = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PaceOnText(
            text = value,
            width = 148,
            height = 62,
            fontSize = fontSize,
            lineHeight = 62,
            weight = FontWeight.Bold,
            color = PaceOnSurface,
        )
        PaceOnText(
            text = unit,
            width = 148,
            height = 18,
            fontSize = 12,
            lineHeight = 18,
            color = PaceOnSelected,
        )
    }
}

@Composable
private fun PaceOnActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .size(width = 108.dp, height = 48.dp)
                .clip(CircleShape)
                .background(PaceOnPurple)
                .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        PaceOnText(
            text = label,
            width = 76,
            height = 24,
            fontSize = 16,
            lineHeight = 24,
            weight = FontWeight.SemiBold,
            color = PaceOnSurface,
        )
    }
}

@Composable
private fun PaceOnText(
    text: String,
    width: Int,
    height: Int,
    fontSize: Int,
    lineHeight: Int,
    color: Color,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
) {
    Text(
        text = text,
        modifier = modifier.size(width = width.dp, height = height.dp),
        color = color,
        textAlign = TextAlign.Center,
        style =
            TextStyle(
                fontFamily = Pretendard,
                fontWeight = weight,
                fontSize = fontSize.sp,
                lineHeight = lineHeight.sp,
            ),
    )
}

@Composable
private fun Spacer4() {
    Box(modifier = Modifier.height(4.dp))
}

@Preview(device = "id:wearos_small_round", showSystemUi = true)
@Composable
private fun AllFigmaStatesPreview(
    @PreviewParameter(FigmaWearStatePreviewProvider::class, limit = 18)
    uiState: WearUiState,
) {
    PaceOnWearApp(uiState)
}

private class FigmaWearStatePreviewProvider : PreviewParameterProvider<WearUiState> {
    override val values: Sequence<WearUiState> =
        sequenceOf(
            WearUiState.Ready,
            WearUiState.ExerciseBlocked,
            WearUiState.Syncing,
            WearUiState.Countdown(3),
            WearUiState.Countdown(2),
            WearUiState.Countdown(1),
            WearUiState.Disconnected,
            WearUiState.Completed(
                WearRunResult(
                    averagePace = "6′18″",
                    distanceKm = 3.02,
                    averageSpeedKilometersPerHour = 9.5,
                    averageHeartRateBpm = 148,
                ),
            ),
            WearUiState.Live(page = WearMetricPage.Character),
            WearUiState.Live(page = WearMetricPage.HeartRate),
            WearUiState.Live(page = WearMetricPage.Distance),
            WearUiState.Live(page = WearMetricPage.Pace),
            WearUiState.Live(mode = WearRunMode.Paused, page = WearMetricPage.Character),
            WearUiState.Live(
                mode = WearRunMode.Paused,
                page = WearMetricPage.HeartRate,
                metrics = WearMetrics(heartRateBpm = 132),
            ),
            WearUiState.Live(mode = WearRunMode.Paused, page = WearMetricPage.Distance),
            WearUiState.Live(mode = WearRunMode.Paused, page = WearMetricPage.Pace),
            WearUiState.PausePending,
            WearUiState.ResumePending,
            WearUiState.EndPending,
            WearUiState.Live(
                page = WearMetricPage.HeartRate,
                metrics = WearMetrics(heartRateBpm = null),
            ),
        )
}
