package com.maxrave.simpmusic.expect

// Desktop MpvPlayerAdapter already runs its own native precache pipeline.
actual suspend fun warmUpAudioHead(
    videoId: String,
    audioUrl: String,
    maxBytes: Long,
): Boolean = false
