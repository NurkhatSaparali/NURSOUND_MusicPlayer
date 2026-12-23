package com.maxrave.simpmusic.expect

// iOS AvPlayerAdapter already runs its own native prefetchNext() pipeline.
actual suspend fun warmUpAudioHead(
    videoId: String,
    audioUrl: String,
    maxBytes: Long,
): Boolean = false
