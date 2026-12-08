package com.mizz.player.library.model

import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySortLogicTest {

    private fun track(
        id: String,
        title: String,
        artist: String = "Artist",
        durationMs: Long = 180_000L,
        sizeBytes: Long = 5_000_000L,
        dateAddedMs: Long = 1_700_000_000_000L
    ) = AudioTrack(
        id = id,
        title = title,
        artist = artist,
        album = "Album",
        path = "/Music/$id.flac",
        folderPath = "/Music",
        codec = "FLAC",
        durationMs = durationMs,
        sizeBytes = sizeBytes,
        dateAddedMs = dateAddedMs
    )

    private val sampleTracks = listOf(
        track("mid", title = "Bravo", artist = "Miles", durationMs = 240_000L, sizeBytes = 12_000_000L, dateAddedMs = 2_000L),
        track("short", title = "Alpha", artist = "Zelda", durationMs = 95_000L, sizeBytes = 3_000_000L, dateAddedMs = 1_000L),
        track("long", title = "Charlie", artist = "Adele", durationMs = 620_000L, sizeBytes = 48_000_000L, dateAddedMs = 3_000L)
    )

    @Test
    fun durationSort_arrowUp_putsLongestFirst() {
        val sorted = sortLibraryTracks(sampleTracks, LibrarySortOption.DURATION, highFirst = true)
        assertEquals(listOf("long", "mid", "short"), sorted.map { it.id })
        assertEquals("Longest first", LibrarySortOption.DURATION.directionLabel(true))
    }

    @Test
    fun durationSort_arrowDown_putsShortestFirst() {
        val sorted = sortLibraryTracks(sampleTracks, LibrarySortOption.DURATION, highFirst = false)
        assertEquals(listOf("short", "mid", "long"), sorted.map { it.id })
        assertEquals("Shortest first", LibrarySortOption.DURATION.directionLabel(false))
    }

    @Test
    fun latestSort_arrowUp_putsNewestFirst_andArrowDown_putsOldestFirst() {
        val newestFirst = sortLibraryTracks(sampleTracks, LibrarySortOption.LATEST, highFirst = true)
        assertEquals(listOf("long", "mid", "short"), newestFirst.map { it.id })

        val oldestFirst = sortLibraryTracks(sampleTracks, LibrarySortOption.LATEST, highFirst = false)
        assertEquals(listOf("short", "mid", "long"), oldestFirst.map { it.id })
    }

    @Test
    fun sizeSort_arrowUp_putsLargestFirst_andArrowDown_putsSmallestFirst() {
        val largestFirst = sortLibraryTracks(sampleTracks, LibrarySortOption.SIZE, highFirst = true)
        assertEquals(listOf("long", "mid", "short"), largestFirst.map { it.id })

        val smallestFirst = sortLibraryTracks(sampleTracks, LibrarySortOption.SIZE, highFirst = false)
        assertEquals(listOf("short", "mid", "long"), smallestFirst.map { it.id })
    }

    @Test
    fun titleSort_arrowDown_isAtoZ_andArrowUp_isZtoA() {
        val aToZ = sortLibraryTracks(sampleTracks, LibrarySortOption.TITLE, highFirst = false)
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), aToZ.map { it.title })

        val zToA = sortLibraryTracks(sampleTracks, LibrarySortOption.TITLE, highFirst = true)
        assertEquals(listOf("Charlie", "Bravo", "Alpha"), zToA.map { it.title })
    }

    @Test
    fun artistSort_arrowDown_isAtoZ_andArrowUp_isZtoA_withStableTitleTieBreaker() {
        val tied = listOf(
            track("b", title = "Zephyr", artist = "Adele"),
            track("a", title = "Aurora", artist = "Adele"),
            track("c", title = "Echo", artist = "Miles")
        )
        val aToZ = sortLibraryTracks(tied, LibrarySortOption.ARTIST, highFirst = false)
        assertEquals(listOf("a", "b", "c"), aToZ.map { it.id })

        val zToA = sortLibraryTracks(tied, LibrarySortOption.ARTIST, highFirst = true)
        assertEquals(listOf("c", "a", "b"), zToA.map { it.id })
    }

    @Test
    fun fromNameOrDefault_handlesPersistedAndInvalidValues() {
        assertEquals(LibrarySortOption.DURATION, LibrarySortOption.fromNameOrDefault("DURATION"))
        assertEquals(LibrarySortOption.TITLE, LibrarySortOption.fromNameOrDefault("UNKNOWN_OLD_VALUE"))
        assertEquals(LibrarySortOption.TITLE, LibrarySortOption.fromNameOrDefault(null))
    }
}
