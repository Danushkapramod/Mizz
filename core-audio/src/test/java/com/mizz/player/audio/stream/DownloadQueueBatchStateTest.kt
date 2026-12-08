package com.mizz.player.audio.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadQueueBatchStateTest {

    @Test
    fun batchOwner_idleAndHiddenWhenAllSaved() {
        val state = DownloadQueueUiState()
        assertFalse(state.isBatchActiveForOwner("pl_1", emptyList()))
        assertFalse(state.isBatchActiveForOwner("pl_1", listOf("yt_1", "yt_2")))
        assertEquals(-1f, state.progressForOwnerBatch("pl_1", listOf("yt_1", "yt_2")), 0.001f)
    }

    @Test
    fun batchOwner_singleManualTrackDoesNotLockDownloadAllWhenOthersRemainUnsaved() {
        val state = DownloadQueueUiState(
            activeTrackKey = "yt_1",
            activeTrackProgress = 0.4f,
            queuedTrackKeys = emptySet()
        )
        assertFalse(state.isBatchActiveForOwner("pl_1", listOf("yt_1", "yt_2", "yt_3")))
    }

    @Test
    fun batchOwner_tracksAggregateProgressAcrossAscendingBatch() {
        // 4-track playlist Download All started; track 1 is at 50%, tracks 2..4 queued
        val startState = DownloadQueueUiState(
            activeTrackKey = "yt_1",
            activeTrackProgress = 0.5f,
            queuedTrackKeys = setOf("yt_2", "yt_3", "yt_4"),
            ownerBatchInitialCounts = mapOf("pl_1" to 4),
            ownerBatchKeys = mapOf("pl_1" to setOf("yt_1", "yt_2", "yt_3", "yt_4"))
        )
        assertTrue(startState.isBatchActiveForOwner("pl_1", listOf("yt_1", "yt_2", "yt_3", "yt_4")))
        assertEquals(0.125f, startState.progressForOwnerBatch("pl_1", listOf("yt_1", "yt_2", "yt_3", "yt_4")), 0.001f)

        // Track 1 finished; track 2 is at 60%, tracks 3..4 queued
        val midState = DownloadQueueUiState(
            activeTrackKey = "yt_2",
            activeTrackProgress = 0.6f,
            queuedTrackKeys = setOf("yt_3", "yt_4"),
            ownerBatchInitialCounts = mapOf("pl_1" to 4),
            ownerBatchKeys = mapOf("pl_1" to setOf("yt_1", "yt_2", "yt_3", "yt_4"))
        )
        assertTrue(midState.isBatchActiveForOwner("pl_1", listOf("yt_2", "yt_3", "yt_4")))
        assertEquals(0.40f, midState.progressForOwnerBatch("pl_1", listOf("yt_2", "yt_3", "yt_4")), 0.001f)

        // Track 2 probing after Track 1 completed -> stays smoothly at 0.25f instead of jumping back to indeterminate
        val probingTrack2 = midState.copy(activeTrackProgress = -1f)
        assertEquals(0.25f, probingTrack2.progressForOwnerBatch("pl_1", listOf("yt_2", "yt_3", "yt_4")), 0.001f)
    }

    @Test
    fun batchOwner_otherPlaylistIsUnaffected() {
        val state = DownloadQueueUiState(
            activeTrackKey = "yt_1",
            activeTrackProgress = 0.5f,
            queuedTrackKeys = setOf("yt_2"),
            ownerBatchInitialCounts = mapOf("pl_1" to 2),
            ownerBatchKeys = mapOf("pl_1" to setOf("yt_1", "yt_2"))
        )
        assertTrue(state.isBatchActiveForOwner("pl_1", listOf("yt_1", "yt_2")))
        assertFalse(state.isBatchActiveForOwner("pl_2", listOf("yt_9", "yt_10")))
    }
}
