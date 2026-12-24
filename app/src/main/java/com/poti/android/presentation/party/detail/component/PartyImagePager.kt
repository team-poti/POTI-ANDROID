package com.poti.android.presentation.party.detail.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.poti.android.R
import com.poti.android.core.common.extension.noRippleClickable
import com.poti.android.core.designsystem.theme.PotiTheme
import com.poti.android.data.mock.UiMockData
import com.poti.android.domain.model.party.PartyImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.min

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 4f

@Composable
fun PartyImagePager(
    images: List<PartyImage>,
    modifier: Modifier = Modifier,
) {
    val pagerState = rememberPagerState(pageCount = { images.size })
    val scope = rememberCoroutineScope()
    var viewerStartPage by rememberSaveable { mutableStateOf<Int?>(null) }

    HorizontalPager(
        state = pagerState,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(375f / 268f),
    ) { page ->
        AsyncImage(
            model = images[page].imageUrl,
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .noRippleClickable { viewerStartPage = page },
            contentScale = ContentScale.Crop,
        )
    }

    viewerStartPage?.let { startPage ->
        PartyImageViewer(
            images = images,
            initialPage = startPage,
            onDismiss = { lastPage ->
                viewerStartPage = null
                scope.launch { pagerState.scrollToPage(lastPage) }
            },
        )
    }
}

@Composable
private fun PartyImageViewer(
    images: List<PartyImage>,
    initialPage: Int,
    onDismiss: (Int) -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = initialPage) { images.size }
    var isChromeVisible by rememberSaveable { mutableStateOf(true) }

    Dialog(
        onDismissRequest = { onDismiss(pagerState.currentPage) },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                ZoomableImage(
                    imageUrl = images[page].imageUrl,
                    onTap = { isChromeVisible = !isChromeVisible },
                )
            }

            AnimatedVisibility(
                visible = isChromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.3f))
                        .systemBarsPadding()
                        .padding(4.dp),
                ) {
                    if (images.size > 1) {
                        Text(
                            text = stringResource(
                                R.string.party_detail_image_counter,
                                pagerState.currentPage + 1,
                                images.size,
                            ),
                            style = PotiTheme.typography.body16sb,
                            color = PotiTheme.colors.white,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }

                    IconButton(
                        onClick = { onDismiss(pagerState.currentPage) },
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_x),
                            contentDescription = stringResource(R.string.party_detail_image_viewer_close),
                            tint = PotiTheme.colors.white,
                        )
                    }
                }
            }
        }
    }
}

private class ZoomState {
    var scale by mutableFloatStateOf(MIN_SCALE)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    val isZoomed: Boolean
        get() = scale > MIN_SCALE

    val isTransformed: Boolean
        get() = isZoomed || offset != Offset.Zero

    var containerSize = Size.Zero
    var intrinsicSize = Size.Unspecified
    private var animationJob: Job? = null

    fun stopAnimation() {
        animationJob?.cancel()
        animationJob = null
    }

    fun applyGesture(
        zoom: Float,
        pan: Offset,
        centroid: Offset,
    ) {
        val newScale = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
        val focus = centroid - containerCenter()
        val desired = (offset - focus) * (newScale / scale) + focus + pan
        scale = newScale
        offset = clampOffset(desired, newScale)
    }

    fun animateToOriginal(scope: CoroutineScope) {
        stopAnimation()
        val startScale = scale
        val startOffset = offset
        animationJob = scope.launch {
            Animatable(0f).animateTo(1f, spring()) {
                val newScale = lerp(startScale, MIN_SCALE, value)
                scale = newScale
                offset = clampOffset(lerp(startOffset, Offset.Zero, value), newScale)
            }
        }
    }

    private fun containerCenter(): Offset = Offset(containerSize.width / 2f, containerSize.height / 2f)

    private fun fittedContentSize(): Size {
        if (intrinsicSize.isUnspecified || intrinsicSize.minDimension <= 0f) return containerSize
        val ratio = min(
            containerSize.width / intrinsicSize.width,
            containerSize.height / intrinsicSize.height,
        )
        return Size(intrinsicSize.width * ratio, intrinsicSize.height * ratio)
    }

    private fun clampOffset(
        target: Offset,
        targetScale: Float,
    ): Offset {
        val content = fittedContentSize()
        val maxX = ((content.width * targetScale - containerSize.width) / 2f).coerceAtLeast(0f)
        val maxY = ((content.height * targetScale - containerSize.height) / 2f).coerceAtLeast(0f)
        return Offset(target.x.coerceIn(-maxX, maxX), target.y.coerceIn(-maxY, maxY))
    }
}

@Composable
private fun ZoomableImage(
    imageUrl: String,
    onTap: () -> Unit,
) {
    val zoomState = remember { ZoomState() }
    val scope = rememberCoroutineScope()
    val currentOnTap by rememberUpdatedState(onTap)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { zoomState.containerSize = it.toSize() }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { currentOnTap() })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    zoomState.stopAnimation()
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        val canceled = event.changes.any { it.isConsumed }
                        val isZooming = pressedCount > 1 || (pressedCount == 1 && zoomState.isZoomed)
                        if (!canceled && isZooming) {
                            zoomState.applyGesture(
                                zoom = event.calculateZoom(),
                                pan = event.calculatePan(),
                                centroid = event.calculateCentroid(useCurrent = false),
                            )
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (zoomState.isTransformed) {
                        zoomState.animateToOriginal(scope)
                    }
                }
            },
    ) {
        AsyncImage(
            model = imageUrl,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            onSuccess = { zoomState.intrinsicSize = it.painter.intrinsicSize },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoomState.scale
                    scaleY = zoomState.scale
                    translationX = zoomState.offset.x
                    translationY = zoomState.offset.y
                },
        )
    }
}

@Preview
@Composable
private fun PartyImagePagerPreview() {
    PotiTheme {
        PartyImagePager(images = UiMockData.partyDetail.images)
    }
}
