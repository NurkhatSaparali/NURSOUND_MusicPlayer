package com.maxrave.simpmusic.utils

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.importdata.ImportData
import com.maxrave.domain.data.model.importdata.ImportPlaylist
import com.maxrave.domain.data.model.importdata.ImportSong
import com.maxrave.domain.data.model.importdata.LinkImportData
import com.maxrave.domain.data.model.importdata.LinkImportPlaylist
import com.maxrave.domain.data.model.importdata.LinkImportSong
import com.maxrave.ktorext.getEngine
import com.maxrave.spotify.Spotify
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

enum class SpotifyLinkType {
    PLAYLIST,
    ALBUM,
}

data class SpotifyUrlTarget(
    val type: SpotifyLinkType,
    val id: String,
)

data class FetchedSpotifyPlaylist(
    val title: String,
    val thumbnailUrl: String?,
    val tracks: List<LinkImportSong>,
)

class SpotifyPlaylistImporter(
    @Suppress("UNUSED_PARAMETER") private val spotify: Spotify,
) {
    private val httpClient by lazy {
        HttpClient(getEngine()) {
            followRedirects = true
            expectSuccess = false
        }
    }

    /**
     * Fetches a public Spotify playlist or album directly via open.spotify.com/embed,
     * completely bypassing api.spotify.com/v1 rate limits (HTTP 429).
     */
    suspend fun fetchPublicSpotifyTarget(target: SpotifyUrlTarget): Result<FetchedSpotifyPlaylist> =
        runCatching {
            val segment = if (target.type == SpotifyLinkType.ALBUM) "album" else "playlist"
            val resp =
                httpClient.get("https://open.spotify.com/embed/$segment/${target.id}") {
                    header(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                    )
                    header("Accept-Language", "en-US,en;q=0.9")
                }
            if (resp.status != HttpStatusCode.OK) {
                error("Spotify HTTP ${resp.status.value} (make sure the playlist is public)")
            }
            parseEmbedHtml(resp.bodyAsText())
                ?: error("Could not read tracks from Spotify link (make sure the playlist is public)")
        }

    companion object {
        const val TUNEMYMUSIC_SPOTIFY_TO_YTM_URL =
            "https://www.tunemymusic.com/transfer/spotify-to-youtube-music"

        private val SPOTIFY_URL_REGEX =
            Regex("""open\.spotify\.com/(?:intl-[a-zA-Z-]+/)?(playlist|album)/([A-Za-z0-9]+)""")

        private val YOUTUBE_PLAYLIST_REGEX =
            Regex("""(?:youtube\.com|youtu\.be)/.*?[?&]list=([A-Za-z0-9_-]+)""")

        private val NEXT_DATA_REGEX =
            Regex(
                """<script\s+id="__NEXT_DATA__"\s+type="application/json"[^>]*>(.*?)</script>""",
                RegexOption.DOT_MATCHES_ALL,
            )

        private val TITLE_NOISE_REGEX =
            Regex(
                """\s*(?:[\(\[](?:feat\.?|ft\.?|remaster(?:ed)?|radio\s+edit|deluxe|bonus\s+track|explicit|single\s+version|album\s+version|mono|stereo)[^\)\]]*[\)\]]|-\s*(?:remaster(?:ed)?|radio\s+edit|single\s+version|album\s+version|mono|stereo|live).*)$""",
                RegexOption.IGNORE_CASE,
            )

        private val JSON_ENCODER =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        fun cleanTitleForSearch(raw: String): String {
            val normalized = raw.replace('\u00A0', ' ').trim()
            val cleaned = TITLE_NOISE_REGEX.replace(normalized, "").trim()
            return cleaned.ifBlank { normalized }
        }

        fun parseSpotifyUrl(input: String): SpotifyUrlTarget? {
            val match = SPOTIFY_URL_REGEX.find(input.trim()) ?: return null
            val type =
                when (match.groupValues[1].lowercase()) {
                    "playlist" -> SpotifyLinkType.PLAYLIST
                    "album" -> SpotifyLinkType.ALBUM
                    else -> return null
                }
            return SpotifyUrlTarget(type = type, id = match.groupValues[2])
        }

        fun extractYouTubePlaylistId(input: String): String? {
            return YOUTUBE_PLAYLIST_REGEX.find(input.trim())?.groupValues?.getOrNull(1)
        }

        fun parseEmbedHtml(html: String): FetchedSpotifyPlaylist? {
            val jsonStr = NEXT_DATA_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return null
            val root = runCatching { JSON_ENCODER.parseToJsonElement(jsonStr).jsonObject }.getOrNull() ?: return null
            val entity =
                root["props"]
                    ?.jsonObject
                    ?.get("pageProps")
                    ?.jsonObject
                    ?.get("state")
                    ?.jsonObject
                    ?.get("data")
                    ?.jsonObject
                    ?.get("entity")
                    ?.jsonObject
                    ?: return null

            val title =
                entity["name"]?.jsonPrimitive?.contentOrNull
                    ?: entity["title"]?.jsonPrimitive?.contentOrNull
                    ?: "Spotify Playlist"
            val thumb =
                entity["coverArt"]
                    ?.jsonObject
                    ?.get("sources")
                    ?.jsonArray
                    ?.firstOrNull()
                    ?.jsonObject
                    ?.get("url")
                    ?.jsonPrimitive
                    ?.contentOrNull
            val trackList = entity["trackList"] as? JsonArray ?: return null

            val songs =
                trackList.mapIndexedNotNull { index, el ->
                    val obj = el as? JsonObject ?: return@mapIndexedNotNull null
                    val rawTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: return@mapIndexedNotNull null
                    val subtitle = obj["subtitle"]?.jsonPrimitive?.contentOrNull.orEmpty().replace('\u00A0', ' ')
                    val artists =
                        subtitle
                            .split(",", "&")
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .takeIf { it.isNotEmpty() }
                    val durationMs = obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L
                    val uri = obj["uri"]?.jsonPrimitive?.contentOrNull ?: "embed_$index"
                    val explicit = obj["isExplicit"]?.jsonPrimitive?.booleanOrNull ?: false
                    LinkImportSong(
                        key = uri,
                        title = cleanTitleForSearch(rawTitle),
                        artistName = artists,
                        durationSeconds = (durationMs / 1000L).toInt().coerceAtLeast(0),
                        isExplicit = explicit,
                        thumbnails = thumb,
                    )
                }

            return if (songs.isNotEmpty()) {
                FetchedSpotifyPlaylist(title = title.replace('\u00A0', ' ').trim(), thumbnailUrl = thumb, tracks = songs)
            } else {
                null
            }
        }

        fun buildLinkImportJson(playlists: List<FetchedSpotifyPlaylist>): String {
            val allSongs = LinkedHashMap<String, LinkImportSong>()
            val importPlaylists =
                playlists.map { pl ->
                    val keys =
                        pl.tracks.map { song ->
                            if (!allSongs.containsKey(song.key)) {
                                allSongs[song.key] = song
                            }
                            song.key
                        }
                    LinkImportPlaylist(
                        title = pl.title,
                        thumbnail = pl.thumbnailUrl,
                        keys = keys,
                    )
                }
            val payload =
                LinkImportData(
                    songs = allSongs.values.toList(),
                    playlists = importPlaylists,
                )
            return JSON_ENCODER.encodeToString(payload)
        }

        fun buildYouTubeImportJson(
            title: String,
            thumbnail: String?,
            tracks: List<Track>,
        ): String {
            val uniqueTracks = tracks.filter { it.videoId.isNotBlank() }.distinctBy { it.videoId }
            val importSongs =
                uniqueTracks.map { t ->
                    ImportSong(
                        videoId = t.videoId,
                        title = t.title,
                        artistName = t.artists?.map { it.name },
                        artistId = t.artists?.mapNotNull { it.id }?.takeIf { it.size == t.artists?.size },
                        albumName = t.album?.name,
                        albumId = t.album?.id,
                        duration = t.duration.orEmpty(),
                        durationSeconds = t.durationSeconds ?: 0,
                        isExplicit = t.isExplicit,
                        thumbnails = t.thumbnails?.lastOrNull()?.url,
                    )
                }
            val payload =
                ImportData(
                    songs = importSongs,
                    playlists =
                        listOf(
                            ImportPlaylist(
                                title = title,
                                thumbnail = thumbnail ?: uniqueTracks.firstOrNull()?.thumbnails?.lastOrNull()?.url,
                                videoIds = uniqueTracks.map { it.videoId },
                            ),
                        ),
                )
            return JSON_ENCODER.encodeToString(payload)
        }
    }
}
