package com.maxrave.simpmusic.utils

import com.maxrave.domain.data.player.LiveStreamRegistry
import com.maxrave.domain.extension.now
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.expect.isOnUnmeteredNetwork
import com.maxrave.simpmusic.expect.warmUpAudioHead
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val PREFETCH_TAG = "StreamPrefetch"

/**
 * Spotify-style two-tier background stream prefetcher for NURSOUND:
 *
 * 1. **Viewport URL Prefetch** ([prefetchViewport]): when a playlist or album stops scrolling,
 *    silently resolves and caches the decrypted YouTube stream URLs in the local format DB
 *    for the ~6 tracks currently visible on screen (metadata only, ~0 audio bytes). Tapping
 *    any visible song — first, middle, or last — skips the 1.5–3.5 s extraction waterfall.
 *
 * 2. **Queue Upcoming Prefetch + Audio Head Warmup** ([prefetchQueueUpcoming]): resolves the
 *    next 2 tracks in the playback queue and caches the opening ~15–25 seconds of audio
 *    (384 KiB on Wi-Fi, 256 KiB on mobile data) into Android Media3 `playerCache` so track
 *    transitions start almost instantaneously from local storage.
 */
class StreamPrefetchManager(
    private val streamRepository: StreamRepository,
    private val dataStoreManager: DataStoreManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val resolveSemaphore = Semaphore(MAX_CONCURRENT_RESOLVES)
    private val stateMutex = Mutex()

    private val urlResolvedAt = LinkedHashMap<String, TimeMark>()
    private val audioWarmedAt = LinkedHashMap<String, TimeMark>()
    private val failedAt = LinkedHashMap<String, TimeMark>()
    private val inFlightUrlIds = HashSet<String>()
    private val activeAudioWarmJobs = HashMap<String, Job>()

    private var currentNowPlayingId: String? = null
    private var viewportJob: Job? = null
    private var queueJob: Job? = null

    /**
     * Cancels any in-progress audio-byte warmup for [videoId] the moment playback starts
     * on it so ExoPlayer never contends with background cache writes.
     */
    fun notifyNowPlaying(videoId: String?) {
        val normalized = videoId?.trim().takeIf { !it.isNullOrEmpty() }
        scope.launch {
            val jobToCancel =
                stateMutex.withLock {
                    currentNowPlayingId = normalized
                    if (normalized != null) activeAudioWarmJobs.remove(normalized) else null
                }
            jobToCancel?.cancel()
        }
    }

    /**
     * Pre-resolves stream URLs (no audio bytes) for the currently visible tracks in a
     * playlist/album viewport once scrolling settles.
     */
    fun prefetchViewport(visibleVideoIds: List<String>) {
        val candidates = selectViewportIds(visibleVideoIds, currentNowPlayingId, MAX_VIEWPORT_PREFETCH)
        if (candidates.isEmpty()) return

        viewportJob?.cancel()
        viewportJob =
            scope.launch {
                for (videoId in candidates) {
                    launch {
                        runCatching {
                            resolveUrlIfNeeded(videoId)
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            Logger.d(PREFETCH_TAG, "Viewport prefetch failed for $videoId: ${e.message}")
                        }
                    }
                }
            }
    }

    /**
     * Pre-resolves stream URLs for the next upcoming tracks in the playback queue and
     * warms up the opening audio chunk into local player cache.
     */
    fun prefetchQueueUpcoming(
        currentVideoId: String?,
        queueVideoIds: List<String>,
    ) {
        notifyNowPlaying(currentVideoId)
        val upcoming = selectUpcomingQueueIds(currentVideoId, queueVideoIds, MAX_QUEUE_UPCOMING)
        if (upcoming.isEmpty()) return

        val unmetered = runCatching { isOnUnmeteredNetwork() }.getOrDefault(false)
        val audioWarmCount = if (unmetered) 2 else 1
        val warmBytes = if (unmetered) WIFI_WARM_BYTES else METERED_WARM_BYTES

        queueJob?.cancel()
        queueJob =
            scope.launch {
                upcoming.forEachIndexed { index, videoId ->
                    val shouldWarmAudio = index < audioWarmCount
                    launch {
                        runCatching {
                            val url = resolveUrlIfNeeded(videoId)
                            if (shouldWarmAudio && !url.isNullOrBlank()) {
                                warmAudioIfNeeded(videoId, url, warmBytes)
                            }
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            Logger.d(PREFETCH_TAG, "Queue prefetch failed for $videoId: ${e.message}")
                        }
                    }
                }
            }
    }

    private suspend fun resolveUrlIfNeeded(videoId: String): String? {
        if (!isValidVideoId(videoId) || LiveStreamRegistry.isLive(videoId)) return null

        val shouldSkip =
            stateMutex.withLock {
                if (videoId in inFlightUrlIds) return@withLock true
                val lastFail = failedAt[videoId]
                if (lastFail != null && lastFail.elapsedNow() < FAILURE_COOLDOWN) return@withLock true
                val lastOk = urlResolvedAt[videoId]
                if (lastOk != null && lastOk.elapsedNow() < URL_MEMORY_TTL) return@withLock false
                inFlightUrlIds.add(videoId)
                false
            }
        if (shouldSkip) return null

        // Check if we already have a fresh, network-compatible URL in memory/DB.
        val cachedMarkFresh =
            stateMutex.withLock {
                val mark = urlResolvedAt[videoId]
                mark != null && mark.elapsedNow() < URL_MEMORY_TTL
            }
        if (cachedMarkFresh) {
            return runCatching {
                val stored = streamRepository.getNewFormat(videoId).lastOrNull()
                if (stored != null && !stored.audioUrl.isNullOrBlank() && stored.expiredTime > now()) {
                    stored.audioUrl
                } else {
                    null
                }
            }.getOrNull()
        }

        return try {
            resolveSemaphore.withPermit {
                // Re-check local DB first to avoid unnecessary YouTube extraction.
                val stored = streamRepository.getNewFormat(videoId).lastOrNull()
                val storedUrl = stored?.audioUrl
                val fitsNetwork =
                    stored != null &&
                        !storedUrl.isNullOrBlank() &&
                        stored.expiredTime > now() &&
                        streamRepository.storedFormatFitsNetwork(dataStoreManager, videoId, isVideo = false)

                val resolvedUrl =
                    if (fitsNetwork) {
                        storedUrl
                    } else {
                        streamRepository
                            .getStream(
                                dataStoreManager = dataStoreManager,
                                videoId = videoId,
                                isDownloading = false,
                                isVideo = false,
                            ).lastOrNull()
                    }

                stateMutex.withLock {
                    if (!resolvedUrl.isNullOrBlank()) {
                        urlResolvedAt[videoId] = TimeSource.Monotonic.markNow()
                        failedAt.remove(videoId)
                        trimBoundedMap(urlResolvedAt)
                    } else {
                        failedAt[videoId] = TimeSource.Monotonic.markNow()
                        trimBoundedMap(failedAt)
                    }
                }
                resolvedUrl
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stateMutex.withLock {
                failedAt[videoId] = TimeSource.Monotonic.markNow()
                trimBoundedMap(failedAt)
            }
            Logger.d(PREFETCH_TAG, "Resolve error for $videoId: ${e.message}")
            null
        } finally {
            stateMutex.withLock {
                inFlightUrlIds.remove(videoId)
            }
        }
    }

    private suspend fun warmAudioIfNeeded(
        videoId: String,
        audioUrl: String,
        maxBytes: Long,
    ) {
        if (audioUrl.contains(".m3u8", ignoreCase = true)) return

        val shouldRun =
            stateMutex.withLock {
                if (videoId == currentNowPlayingId) return@withLock false
                val lastWarm = audioWarmedAt[videoId]
                if (lastWarm != null && lastWarm.elapsedNow() < AUDIO_WARM_TTL) return@withLock false
                if (activeAudioWarmJobs.containsKey(videoId)) return@withLock false
                true
            }
        if (!shouldRun) return

        val warmJob =
            scope.launch {
                val ok =
                    try {
                        warmUpAudioHead(videoId = videoId, audioUrl = audioUrl, maxBytes = maxBytes)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                stateMutex.withLock {
                    activeAudioWarmJobs.remove(videoId)
                    if (ok) {
                        audioWarmedAt[videoId] = TimeSource.Monotonic.markNow()
                        trimBoundedMap(audioWarmedAt)
                    }
                }
            }

        val cancelImmediately =
            stateMutex.withLock {
                if (videoId == currentNowPlayingId) {
                    true
                } else {
                    activeAudioWarmJobs[videoId] = warmJob
                    false
                }
            }
        if (cancelImmediately) {
            warmJob.cancel()
        }
    }

    companion object {
        private const val MAX_CONCURRENT_RESOLVES = 2
        private const val MAX_VIEWPORT_PREFETCH = 6
        private const val MAX_QUEUE_UPCOMING = 2
        private const val MAX_TRACKED_ENTRIES = 300
        private const val WIFI_WARM_BYTES = 384L * 1024L
        private const val METERED_WARM_BYTES = 256L * 1024L

        private val URL_MEMORY_TTL: Duration = 30.minutes
        private val AUDIO_WARM_TTL: Duration = 180.minutes
        private val FAILURE_COOLDOWN: Duration = 3.minutes

        internal fun isValidVideoId(videoId: String): Boolean {
            val trimmed = videoId.trim()
            if (trimmed.isEmpty()) return false
            // Exclude local files or placeholder keys.
            if (trimmed.contains("/") || trimmed.contains("\\") || trimmed.startsWith("content:")) return false
            return trimmed.length in 6..32
        }

        internal fun selectViewportIds(
            visibleVideoIds: List<String>,
            currentVideoId: String?,
            maxCount: Int = MAX_VIEWPORT_PREFETCH,
        ): List<String> {
            if (visibleVideoIds.isEmpty() || maxCount <= 0) return emptyList()
            val result = ArrayList<String>(minOf(maxCount, visibleVideoIds.size))
            val seen = HashSet<String>()
            for (raw in visibleVideoIds) {
                val id = raw.trim()
                if (id == currentVideoId) continue
                if (!isValidVideoId(id)) continue
                if (seen.add(id)) {
                    result.add(id)
                    if (result.size >= maxCount) break
                }
            }
            return result
        }

        internal fun selectUpcomingQueueIds(
            currentVideoId: String?,
            queueVideoIds: List<String>,
            maxUpcoming: Int = MAX_QUEUE_UPCOMING,
        ): List<String> {
            if (queueVideoIds.isEmpty() || maxUpcoming <= 0) return emptyList()
            val currentIndex =
                if (currentVideoId.isNullOrBlank()) {
                    -1
                } else {
                    queueVideoIds.indexOf(currentVideoId)
                }
            if (currentIndex < 0) return emptyList()

            val result = ArrayList<String>(maxUpcoming)
            val seen = HashSet<String>()
            if (!currentVideoId.isNullOrBlank()) seen.add(currentVideoId)
            for (i in (currentIndex + 1) until queueVideoIds.size) {
                val id = queueVideoIds[i].trim()
                if (!isValidVideoId(id)) continue
                if (seen.add(id)) {
                    result.add(id)
                    if (result.size >= maxUpcoming) break
                }
            }
            return result
        }

        private fun trimBoundedMap(map: LinkedHashMap<String, TimeMark>) {
            while (map.size > MAX_TRACKED_ENTRIES) {
                val oldestKey = map.keys.firstOrNull() ?: break
                map.remove(oldestKey)
            }
        }
    }
}
