package com.maxrave.simpmusic.expect

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.maxrave.common.Config
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.ktorext.network.applyAppNetwork
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koin.core.context.GlobalContext
import org.koin.core.qualifier.named
import java.util.concurrent.TimeUnit

private const val WARMER_TAG = "StreamAudioWarmer"
private const val CACHED_ITAG_KEY = "simpmusic_itag"
private val ITAG_REGEX = Regex("[?&]itag=(\\d+)")

private val warmerOkHttpClient: OkHttpClient by lazy {
    OkHttpClient
        .Builder()
        .applyAppNetwork()
        .connectTimeout(15L, TimeUnit.SECONDS)
        .readTimeout(15L, TimeUnit.SECONDS)
        .build()
}

@OptIn(UnstableApi::class)
actual suspend fun warmUpAudioHead(
    videoId: String,
    audioUrl: String,
    maxBytes: Long,
): Boolean {
    if (videoId.isBlank() || audioUrl.isBlank() || maxBytes <= 0L) return false
    // Skip HLS/live manifests — only progressive audio streams are cached byte-by-byte.
    if (audioUrl.contains(".m3u8", ignoreCase = true)) return false

    return withContext(Dispatchers.IO) {
        val koin = GlobalContext.getOrNull() ?: return@withContext false
        val dataStoreManager = runCatching { koin.get<DataStoreManager>() }.getOrNull() ?: return@withContext false
        if (runCatching { dataStoreManager.maxSongCacheSize.first() }.getOrDefault(-1) == 0) {
            return@withContext false
        }

        val playerCache =
            runCatching { koin.get<SimpleCache>(named(Config.PLAYER_CACHE)) }.getOrNull()
                ?: return@withContext false
        val downloadCache =
            runCatching { koin.get<SimpleCache>(named(Config.DOWNLOAD_CACHE)) }.getOrNull()

        // Already downloaded or opening chunk already warm in playerCache.
        val alreadyWarm =
            (downloadCache != null && runCatching { downloadCache.getCachedBytes(videoId, 0L, maxBytes) >= maxBytes }.getOrDefault(false)) ||
                runCatching { playerCache.getCachedBytes(videoId, 0L, maxBytes) >= maxBytes }.getOrDefault(false)
        if (alreadyWarm) return@withContext true

        val partlyCached =
            (downloadCache != null && runCatching { downloadCache.getCachedSpans(videoId).isNotEmpty() }.getOrDefault(false)) ||
                runCatching { playerCache.getCachedSpans(videoId).isNotEmpty() }.getOrDefault(false)

        // If partial spans already exist with a different itag, don't mix formats in one cache entry.
        val urlItag = ITAG_REGEX.find(audioUrl)?.groupValues?.get(1)?.toIntOrNull()
        if (partlyCached) {
            val existingItag =
                runCatching {
                    playerCache.getContentMetadata(videoId).get(CACHED_ITAG_KEY, -1L).takeIf { it >= 0 }?.toInt()
                }.getOrNull()
            if (existingItag != null && urlItag != null && existingItag != urlItag) {
                return@withContext false
            }
        } else if (urlItag != null) {
            runCatching {
                playerCache.applyContentMetadataMutations(
                    videoId,
                    ContentMetadataMutations().set(CACHED_ITAG_KEY, urlItag.toLong()),
                )
            }
        }

        val upstreamFactory = OkHttpDataSource.Factory(warmerOkHttpClient)
        val cacheDataSource =
            CacheDataSource
                .Factory()
                .setCache(playerCache)
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource()

        val dataSpec =
            DataSpec
                .Builder()
                .setUri(audioUrl.toUri())
                .setKey(videoId)
                .setPosition(0L)
                .setLength(maxBytes)
                .build()

        val writer = CacheWriter(cacheDataSource, dataSpec, ByteArray(16 * 1024), null)
        val cancelHandle =
            coroutineContext[Job]?.invokeOnCompletion { cause ->
                if (cause != null) writer.cancel()
            }
        try {
            writer.cache()
            Logger.d(WARMER_TAG, "Warmed first ${maxBytes / 1024} KiB for $videoId")
            true
        } catch (e: CancellationException) {
            writer.cancel()
            throw e
        } catch (e: Exception) {
            Logger.d(WARMER_TAG, "Skipped warmup for $videoId: ${e.message}")
            false
        } finally {
            cancelHandle?.dispose()
        }
    }
}
