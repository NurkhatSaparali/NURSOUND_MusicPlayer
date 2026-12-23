package com.maxrave.simpmusic.utils

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StreamPrefetchManagerTest {
    @Test
    fun validatesVideoIds() {
        assertTrue(StreamPrefetchManager.isValidVideoId("dQw4w9WgXcQ"))
        assertTrue(StreamPrefetchManager.isValidVideoId("  abc123XYZ_-  "))
        assertFalse(StreamPrefetchManager.isValidVideoId(""))
        assertFalse(StreamPrefetchManager.isValidVideoId("short"))
        assertFalse(StreamPrefetchManager.isValidVideoId("content://media/external/audio/1"))
        assertFalse(StreamPrefetchManager.isValidVideoId("/storage/emulated/0/Music/song.mp3"))
    }

    @Test
    fun selectsVisibleViewportIdsWithoutCurrentOrDuplicates() {
        val visible = listOf(
            "track000001",
            "track000002",
            "track000002",
            "bad",
            "track000003",
            "track000004",
            "track000005",
            "track000006",
            "track000007",
            "track000008",
        )
        val picked = StreamPrefetchManager.selectViewportIds(
            visibleVideoIds = visible,
            currentVideoId = "track000001",
            maxCount = 6,
        )
        assertEquals(
            listOf(
                "track000002",
                "track000003",
                "track000004",
                "track000005",
                "track000006",
                "track000007",
            ),
            picked,
        )
    }

    @Test
    fun selectsNextUpcomingQueueIdsFromCurrentTrack() {
        val queue = listOf("song_000001", "song_000002", "song_000003", "song_000004")
        assertEquals(
            listOf("song_000003", "song_000004"),
            StreamPrefetchManager.selectUpcomingQueueIds("song_000002", queue, maxUpcoming = 2),
        )
        assertEquals(
            emptyList(),
            StreamPrefetchManager.selectUpcomingQueueIds("song_000004", queue, maxUpcoming = 2),
        )
        assertEquals(
            emptyList(),
            StreamPrefetchManager.selectUpcomingQueueIds("not_in_queue", queue, maxUpcoming = 2),
        )
    }

    @Test
    fun skipsDuplicateCurrentIdInUpcomingQueue() {
        val queue = listOf("song_000001", "song_000001", "song_000002", "song_000002", "song_000003")
        assertEquals(
            listOf("song_000002", "song_000003"),
            StreamPrefetchManager.selectUpcomingQueueIds("song_000001", queue, maxUpcoming = 2),
        )
    }
}
