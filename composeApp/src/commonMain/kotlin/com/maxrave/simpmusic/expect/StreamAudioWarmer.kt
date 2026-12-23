package com.maxrave.simpmusic.expect

/**
 * Warms up the first [maxBytes] (default 384 KiB, ~20–25 seconds of Opus audio) of [audioUrl]
 * into the platform's local player cache under [videoId] so that starting playback serves the
 * opening frames immediately from local storage while streaming the rest seamlessly.
 *
 * Returns true if the opening chunk is now cached locally (or was already cached).
 */
expect suspend fun warmUpAudioHead(
    videoId: String,
    audioUrl: String,
    maxBytes: Long = 384L * 1024L,
): Boolean
