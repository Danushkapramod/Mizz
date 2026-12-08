package com.mizz.player.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mizz.player.library.model.AudioTrack
import kotlinx.coroutines.delay

/**
 * Stable item wrapper whose [stableKey] never changes when the item is repositioned in the list,
 * preventing Compose from destroying or cancelling drag gestures mid-reorder.
 */
data class ReorderableTrackEntry(
    val stableKey: String,
    val track: AudioTrack
)

fun buildReorderableTrackEntries(tracks: List<AudioTrack>): List<ReorderableTrackEntry> {
    val counts = HashMap<String, Int>(tracks.size)
    return tracks.map { track ->
        val occurrence = counts.getOrDefault(track.id, 0)
        counts[track.id] = occurrence + 1
        ReorderableTrackEntry(
            stableKey = "${track.id}#$occurrence",
            track = track
        )
    }
}

@Stable
class PlaylistDragReorderState(
    val listState: LazyListState,
    private val haptics: HapticFeedback,
    private val fallbackRowHeightPx: Float
) {
    var entries by mutableStateOf<List<ReorderableTrackEntry>>(emptyList())
        internal set

    var draggingKey by mutableStateOf<String?>(null)
        internal set

    var dragStartIndex by mutableIntStateOf(-1)
        internal set

    var draggingIndex by mutableIntStateOf(-1)
        internal set

    var dragOffsetY by mutableFloatStateOf(0f)
        internal set

    var dragPointerY by mutableStateOf<Float?>(null)
        internal set

    internal var sawExternalUpdateDuringDrag: Boolean = false

    val isDragging: Boolean
        get() = draggingKey != null

    fun isRowDragging(stableKey: String): Boolean = draggingKey == stableKey

    internal fun syncFromTracks(tracks: List<AudioTrack>) {
        if (draggingKey == null) {
            entries = buildReorderableTrackEntries(tracks)
            sawExternalUpdateDuringDrag = false
        } else {
            sawExternalUpdateDuringDrag = true
        }
    }

    internal fun startDrag(index: Int, pointerY: Float): Boolean {
        val entry = entries.getOrNull(index) ?: return false
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        draggingKey = entry.stableKey
        dragStartIndex = index
        draggingIndex = index
        dragOffsetY = 0f
        dragPointerY = pointerY
        return true
    }

    internal fun dragBy(deltaY: Float, pointerY: Float) {
        dragPointerY = pointerY
        if (deltaY == 0f || draggingKey == null) return
        dragOffsetY += deltaY
        applySwapsIfNeeded()
    }

    internal fun applyAutoScrollDelta(consumedScrollPx: Float) {
        if (consumedScrollPx == 0f || draggingKey == null) return
        dragOffsetY += consumedScrollPx
        applySwapsIfNeeded()
    }

    internal fun applySwapsIfNeeded() {
        var idx = draggingIndex
        if (idx !in entries.indices) return
        val visibleItems = listState.layoutInfo.visibleItemsInfo
        val spacingPx = listState.layoutInfo.mainAxisItemSpacing
        val curInfo = visibleItems.firstOrNull { it.index == idx }
        var offset = dragOffsetY

        while (idx < entries.lastIndex) {
            val nextInfo = visibleItems.firstOrNull { it.index == idx + 1 }
            val stepPx = ((nextInfo?.size ?: curInfo?.size)?.plus(spacingPx)?.toFloat() ?: fallbackRowHeightPx)
                .coerceAtLeast(24f)
            if (offset > stepPx * 0.5f) {
                swapAdjacent(idx, idx + 1)
                idx += 1
                offset -= stepPx
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } else {
                break
            }
        }

        while (idx > 0) {
            val prevInfo = visibleItems.firstOrNull { it.index == idx - 1 }
            val stepPx = ((prevInfo?.size ?: curInfo?.size)?.plus(spacingPx)?.toFloat() ?: fallbackRowHeightPx)
                .coerceAtLeast(24f)
            if (offset < -stepPx * 0.5f) {
                swapAdjacent(idx, idx - 1)
                idx -= 1
                offset += stepPx
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } else {
                break
            }
        }

        // Prevent pulling top/bottom item infinitely past list bounds
        if (idx == 0 && offset < -24f) offset = -24f
        if (idx == entries.lastIndex && offset > 24f) offset = 24f

        draggingIndex = idx
        dragOffsetY = offset
    }

    private fun swapAdjacent(fromIdx: Int, toIdx: Int) {
        val firstVisibleIdx = listState.firstVisibleItemIndex
        val firstVisibleOffset = listState.firstVisibleItemScrollOffset
        val touchesFirstVisible = (fromIdx == firstVisibleIdx || toIdx == firstVisibleIdx)

        val updated = entries.toMutableList()
        val moved = updated.removeAt(fromIdx)
        updated.add(toIdx, moved)
        entries = updated

        // Keep viewport anchored when swapping across firstVisibleItemIndex so Compose's
        // key-anchoring doesn't push the swapped top row out of view.
        if (touchesFirstVisible) {
            listState.requestScrollToItem(firstVisibleIdx, firstVisibleOffset)
        }
    }

    internal fun finishDrag(
        latestTracks: List<AudioTrack>,
        onReorderCommit: (Int, Int) -> Unit
    ) {
        val from = dragStartIndex
        val to = draggingIndex
        draggingKey = null
        dragStartIndex = -1
        draggingIndex = -1
        dragOffsetY = 0f
        dragPointerY = null
        if (from >= 0 && to >= 0 && from != to) {
            sawExternalUpdateDuringDrag = false
            onReorderCommit(from, to)
        } else if (sawExternalUpdateDuringDrag) {
            sawExternalUpdateDuringDrag = false
            entries = buildReorderableTrackEntries(latestTracks)
        }
    }
}

@Composable
fun rememberPlaylistDragReorderState(
    listKey: Any,
    tracks: List<AudioTrack>,
    listState: LazyListState,
    fallbackRowHeight: Dp = 64.dp
): PlaylistDragReorderState {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val fallbackPx = with(density) { fallbackRowHeight.toPx() }

    val state = remember(listKey, listState) {
        PlaylistDragReorderState(
            listState = listState,
            haptics = haptics,
            fallbackRowHeightPx = fallbackPx
        ).also { it.entries = buildReorderableTrackEntries(tracks) }
    }

    LaunchedEffect(tracks) {
        state.syncFromTracks(tracks)
    }

    // Smooth auto-scroll when dragging a row near the top or bottom edge of the LazyColumn
    LaunchedEffect(state.draggingKey) {
        if (state.draggingKey == null) return@LaunchedEffect
        val edgeZonePx = with(density) { 56.dp.toPx() }
        val maxStepPx = with(density) { 14.dp.toPx() }
        while (state.draggingKey != null) {
            val py = state.dragPointerY
            val viewportHeight = listState.layoutInfo.viewportSize.height.toFloat()
            if (py != null && viewportHeight > edgeZonePx * 2f) {
                val scrollStep = when {
                    py < edgeZonePx ->
                        -maxStepPx * ((edgeZonePx - py) / edgeZonePx).coerceIn(0.15f, 1f)
                    py > viewportHeight - edgeZonePx ->
                        maxStepPx * ((py - (viewportHeight - edgeZonePx)) / edgeZonePx).coerceIn(0.15f, 1f)
                    else -> 0f
                }
                if (scrollStep != 0f) {
                    val consumed = listState.scrollBy(scrollStep)
                    if (consumed != 0f) {
                        state.applyAutoScrollDelta(consumed)
                    }
                }
            }
            delay(16L)
        }
    }

    return state
}

/**
 * Attaches drag-to-reorder directly to the `LazyColumn` container so pointer tracking is NEVER
 * interrupted when rows swap indices. Only touches landing on the left drag-handle zone
 * (`0..handleHitWidth`) are intercepted; all other touches scroll or click rows natively.
 */
@Composable
fun Modifier.playlistDragHandleReorder(
    listKey: Any,
    state: PlaylistDragReorderState,
    latestTracks: List<AudioTrack>,
    onReorderCommit: (Int, Int) -> Unit,
    handleHitWidth: Dp = 48.dp
): Modifier {
    val handleHitWidthPx = with(LocalDensity.current) { handleHitWidth.toPx() }
    val currentTracks by rememberUpdatedState(latestTracks)
    val currentCommit by rememberUpdatedState(onReorderCommit)

    return this.pointerInput(listKey, state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.x > handleHitWidthPx) return@awaitEachGesture

            val layoutInfo = state.listState.layoutInfo
            val hitY = down.position.y + layoutInfo.viewportStartOffset
            val hitItem = layoutInfo.visibleItemsInfo.firstOrNull { item ->
                hitY >= item.offset && hitY <= item.offset + item.size
            } ?: return@awaitEachGesture

            if (!state.startDrag(hitItem.index, down.position.y)) return@awaitEachGesture
            down.consume()

            try {
                val pointerId = down.id
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                    if (!change.pressed) {
                        change.consume()
                        break
                    }
                    val dy = change.position.y - change.previousPosition.y
                    change.consume()
                    state.dragBy(dy, change.position.y)
                }
            } finally {
                state.finishDrag(currentTracks, currentCommit)
            }
        }
    }
}
