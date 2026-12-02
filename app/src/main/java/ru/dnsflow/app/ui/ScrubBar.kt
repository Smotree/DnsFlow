package ru.dnsflow.app.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup

/** Item [count] positions are spread over [width]: which one is under [x]. */
internal fun scrubIndexAt(x: Float, width: Float, count: Int): Int =
    if (count <= 0 || width <= 0f) 0 else (x / width * count).toInt().coerceIn(0, count - 1)

/**
 * Progress of the review that is also the fast way to move through it, like the bar of a video:
 * press anywhere on it and slide — a preview shows which place is under the finger, lifting the
 * finger opens that place. A plain tap jumps too.
 *
 * @param current index of the place on screen.
 * @param done share of places already shown to 1C (the filled part).
 * @param preview text for the place at an index (number, product…), shown while sliding.
 */
@Composable
fun ScrubBar(
    count: Int,
    current: Int,
    done: Float,
    preview: (Int) -> String,
    onSeek: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var scrubbing by remember { mutableStateOf<Int?>(null) }
    val haptics = LocalHapticFeedback.current
    val seek by rememberUpdatedState(onSeek)
    val active = scrubbing != null
    val trackHeight by animateDpAsState(if (active) Dimens.ScrubTrackActiveHeight else Dimens.ScrubTrackHeight, label = "track")
    val thumbRadius by animateDpAsState(if (active) Dimens.ScrubThumbActiveRadius else Dimens.ScrubThumbRadius, label = "thumb")
    val shown = scrubbing ?: current

    Box(
        modifier
            .fillMaxWidth()
            .height(Dimens.ScrubTouchHeight)
            .semantics { contentDescription = "Место ${shown + 1} из $count, проведите пальцем для перехода" }
            .pointerInput(count) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var at = scrubIndexAt(down.position.x, size.width.toFloat(), count)
                    scrubbing = at
                    down.consume()
                    var lifted = false
                    try {
                        while (!lifted) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            lifted = !change.pressed
                            if (lifted) break
                            change.consume()
                            val next = scrubIndexAt(change.position.x, size.width.toFloat(), count)
                            if (next != at) {
                                at = next
                                scrubbing = at
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                    } finally {
                        scrubbing = null
                    }
                    if (lifted) seek(at)
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val y = size.height / 2
            val stroke = trackHeight.toPx()
            drawLine(Surfaces.ScrubTrack, Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Round)
            if (done > 0f) drawLine(Orange, Offset(0f, y), Offset(size.width * done.coerceIn(0f, 1f), y), stroke, StrokeCap.Round)
            if (count > 0) {
                val x = (shown + 0.5f) / count * size.width
                drawCircle(Surfaces.ScrubThumb, thumbRadius.toPx(), Offset(x, y))
            }
        }
        scrubbing?.let { i ->
            val offset = with(LocalDensity.current) { (Dimens.ScrubTouchHeight + Dimens.ScrubPreviewOffset).roundToPx() }
            Popup(alignment = Alignment.TopCenter, offset = IntOffset(0, offset)) {
                Text(
                    preview(i),
                    color = Color.White,
                    fontSize = TextSizes.Title,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Dimens.CommentCorner))
                        .background(Surfaces.ScrubPreview)
                        .padding(Dimens.ScrubPreviewPadding),
                )
            }
        }
    }
}
