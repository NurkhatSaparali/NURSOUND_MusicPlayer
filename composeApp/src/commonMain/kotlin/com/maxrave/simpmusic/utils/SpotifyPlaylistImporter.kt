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
import kotlinx.serialization.json.intOrNull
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

data class SpotifyRemotePlaylist(
    val id: String,
    val title: String,
    val owner: String,
    val thumbnailUrl: String?,
    val trackCount: Int,
    val isLikedSongs: Boolean = false,
)

data class FetchedSpotifyPlaylist(
    val title: String,
    val thumbnailUrl: String?,
    val tracks: List<LinkImportSong>,
)

class SpotifyPlaylistImporter(
    private val spotify: Spotify,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    private val httpClient by lazy {
        HttpClient(getEngine()) {
            followRedirects = true
            expectSuccess = false
        }
    }

    suspend fun fetchUserSpotifyLibrary(rawSpdc: String): Result<List<SpotifyRemotePlaylist>> =
        runCatching {
            val (accessToken, clientToken) = resolveTokens(rawSpdc)
            val playlists = mutableListOf<SpotifyRemotePlaylist>()

            // 1. Fetch Liked Songs count
            val likedResp =
                httpClient.get("https://api.spotify.com/v1/me/tracks?limit=1") {
                    applySpotifyHeaders(accessToken, clientToken)
                }
            if (likedResp.status == HttpStatusCode.OK) {
                val root = json.parseToJsonElement(likedResp.bodyAsText()).jsonObject
                val totalLiked = root["total"]?.jsonPrimitive?.intOrNull ?: 0
                if (totalLiked > 0) {
                    playlists +=
                        SpotifyRemotePlaylist(
                            id = LIKED_SONGS_ID,
                            title = "Spotify Liked Songs",
                            owner = "Spotify",
                            thumbnailUrl = null,
                            trackCount = totalLiked,
                            isLikedSongs = true,
                        )
                }
            }

            // 2. Fetch all user playlists (public + private) with pagination
            var nextUrl: String? = "https://api.spotify.com/v1/me/playlists?limit=50"
            var pages = 0
            while (nextUrl != null && pages < 10) {
                pages++
                val resp =
                    httpClient.get(nextUrl) {
                        applySpotifyHeaders(accessToken, clientToken)
                    }
                if (resp.status != HttpStatusCode.OK) {
                    if (playlists.isEmpty()) {
                        error("Spotify API HTTP ${resp.status.value}")
                    }
                    break
                }
                val root = json.parseToJsonElement(resp.bodyAsText()).jsonObject
                val items = root["items"]?.jsonArray.orEmpty()
                for (el in items) {
                    val obj = el as? JsonObject ?: continue
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Spotify Playlist" }
                    val owner =
                        obj["owner"]?.jsonObject?.get("display_name")?.jsonPrimitive?.contentOrNull
                            ?: obj["owner"]?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
                            ?: "Spotify"
                    val thumb =
                        obj["images"]?.jsonArray?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                    val total = obj["tracks"]?.jsonObject?.get("total")?.jsonPrimitive?.intOrNull ?: 0
                    playlists +=
                        SpotifyRemotePlaylist(
                            id = id,
                            title = name,
                            owner = owner,
                            thumbnailUrl = thumb,
                            trackCount = total,
                        )
                }
                nextUrl = root["next"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
            }
            playlists
        }

    suspend fun fetchSpotifyPlaylist(
        playlistId: String,
        rawSpdc: String?,
        fallbackTitle: String = "Spotify Playlist",
        fallbackThumbnail: String? = null,
    ): Result<FetchedSpotifyPlaylist> =
        runCatching {
            val cleanSpdc = extractSpdcValue(rawSpdc)
            if (playlistId == LIKED_SONGS_ID) {
                require(!cleanSpdc.isNullOrBlank()) { "Spotify login required for Liked Songs" }
                val (accessToken, clientToken) = resolveTokens(cleanSpdc)
                return@runCatching fetchPaginatedTracksApi(
                    initialUrl = "https://api.spotify.com/v1/me/tracks?limit=50",
                    accessToken = accessToken,
                    clientToken = clientToken,
                    title = fallbackTitle,
                    thumbnailUrl = fallbackThumbnail,
                    isAlbum = false,
                )
            }

            if (!cleanSpdc.isNullOrBlank()) {
                val apiAttempt =
                    runCatching {
                        val (accessToken, clientToken) = resolveTokens(cleanSpdc)
                        val metaResp =
                            httpClient.get("https://api.spotify.com/v1/playlists/$playlistId?fields=name,images") {
                                applySpotifyHeaders(accessToken, clientToken)
                            }
                        var title = fallbackTitle
                        var thumb = fallbackThumbnail
                        if (metaResp.status == HttpStatusCode.OK) {
                            val metaObj = json.parseToJsonElement(metaResp.bodyAsText()).jsonObject
                            title = metaObj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: title
                            thumb = metaObj["images"]?.jsonArray?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull ?: thumb
                        }
                        fetchPaginatedTracksApi(
                            initialUrl = "https://api.spotify.com/v1/playlists/$playlistId/tracks?limit=100",
                            accessToken = accessToken,
                            clientToken = clientToken,
                            title = title,
                            thumbnailUrl = thumb,
                            isAlbum = false,
                        )
                    }
                if (apiAttempt.isSuccess && apiAttempt.getOrNull()?.tracks?.isNotEmpty() == true) {
                    return@runCatching apiAttempt.getOrThrow()
                }
            }

            // Fallback: public Spotify Embed page (works with zero Spotify login!)
            fetchFromSpotifyEmbed(SpotifyLinkType.PLAYLIST, playlistId)
        }

    suspend fun fetchSpotifyAlbum(
        albumId: String,
        rawSpdc: String?,
    ): Result<FetchedSpotifyPlaylist> =
        runCatching {
            val cleanSpdc = extractSpdcValue(rawSpdc)
            if (!cleanSpdc.isNullOrBlank()) {
                val apiAttempt =
                    runCatching {
                        val (accessToken, clientToken) = resolveTokens(cleanSpdc)
                        val metaResp =
                            httpClient.get("https://api.spotify.com/v1/albums/$albumId") {
                                applySpotifyHeaders(accessToken, clientToken)
                            }
                        if (metaResp.status == HttpStatusCode.OK) {
                            val root = json.parseToJsonElement(metaResp.bodyAsText()).jsonObject
                            val title = root["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "Spotify Album"
                            val thumb = root["images"]?.jsonArray?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                            val tracksObj = root["tracks"]?.jsonObject
                            val items = tracksObj?.get("items")?.jsonArray.orEmpty()
                            val parsed =
                                items.mapIndexedNotNull { idx, el ->
                                    parseTrackObject(
                                        trackObj = el as? JsonObject ?: return@mapIndexedNotNull null,
                                        fallbackKey = "${albumId}_$idx",
                                        fallbackAlbum = title,
                                        fallbackThumb = thumb,
                                    )
                                }
                            if (parsed.isNotEmpty()) {
                                return@runCatching FetchedSpotifyPlaylist(title, thumb, parsed)
                            }
                        }
                        error("Album API empty")
                    }
                if (apiAttempt.isSuccess) return@runCatching apiAttempt.getOrThrow()
            }
            fetchFromSpotifyEmbed(SpotifyLinkType.ALBUM, albumId)
        }

    private suspend fun fetchPaginatedTracksApi(
        initialUrl: String,
        accessToken: String,
        clientToken: String,
        title: String,
        thumbnailUrl: String?,
        isAlbum: Boolean,
    ): FetchedSpotifyPlaylist {
        val tracks = mutableListOf<LinkImportSong>()
        var nextUrl: String? = initialUrl
        var page = 0
        while (nextUrl != null && page < 10) {
            page++
            val resp =
                httpClient.get(nextUrl) {
                    applySpotifyHeaders(accessToken, clientToken)
                }
            if (resp.status != HttpStatusCode.OK) {
                if (tracks.isEmpty()) error("Spotify tracks HTTP ${resp.status.value}")
                break
            }
            val root = json.parseToJsonElement(resp.bodyAsText()).jsonObject
            val items = root["items"]?.jsonArray.orEmpty()
            for (el in items) {
                val itemObj = el as? JsonObject ?: continue
                val trackObj = if (isAlbum) itemObj else itemObj["track"] as? JsonObject ?: continue
                val parsed =
                    parseTrackObject(
                        trackObj = trackObj,
                        fallbackKey = "${title.hashCode()}_${tracks.size}",
                        fallbackAlbum = if (isAlbum) title else null,
                        fallbackThumb = thumbnailUrl,
                    )
                if (parsed != null) tracks += parsed
            }
            nextUrl = root["next"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
        }
        return FetchedSpotifyPlaylist(
            title = title,
            thumbnailUrl = thumbnailUrl,
            tracks = tracks,
        )
    }

    private suspend fun fetchFromSpotifyEmbed(
        type: SpotifyLinkType,
        id: String,
    ): FetchedSpotifyPlaylist {
        val segment = if (type == SpotifyLinkType.ALBUM) "album" else "playlist"
        val resp =
            httpClient.get("https://open.spotify.com/embed/$segment/$id") {
                header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                )
            }
        if (resp.status != HttpStatusCode.OK) {
            error("Spotify embed HTTP ${resp.status.value}")
        }
        return parseEmbedHtml(resp.bodyAsText())
            ?: error("Could not parse tracks from Spotify link")
    }

    private suspend fun resolveTokens(rawSpdc: String): Pair<String, String> {
        val spdc = extractSpdcValue(rawSpdc) ?: error("Missing Spotify session cookie (sp_dc)")
        val personal =
            spotify.getPersonalTokenWithTotp(spdc).getOrNull()
                ?: spotify.getPersonalToken(spdc).getOrNull()
                ?: error("Spotify login expired — please sign in to Spotify again in Settings")
        val accessToken = personal.accessToken?.takeIf { it.isNotBlank() }
            ?: error("Empty Spotify access token")
        val clientToken = spotify.getClientToken().getOrNull()?.grantedToken?.token.orEmpty()
        return accessToken to clientToken
    }

    private fun io.ktor.client.request.HttpRequestBuilder.applySpotifyHeaders(
        accessToken: String,
        clientToken: String,
    ) {
        header("Authorization", "Bearer $accessToken")
        if (clientToken.isNotBlank()) {
            header("Client-Token", clientToken)
        }
        header("App-platform", "WebPlayer")
        header("Accept", "application/json")
        header(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        )
    }

    private fun parseTrackObject(
        trackObj: JsonObject,
        fallbackKey: String,
        fallbackAlbum: String?,
        fallbackThumb: String?,
    ): LinkImportSong? {
        val title = trackObj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val id = trackObj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: fallbackKey
        val artists =
            trackObj["artists"]
                ?.jsonArray
                ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { n -> n.isNotBlank() } }
                ?.takeIf { it.isNotEmpty() }
        val albumObj = trackObj["album"] as? JsonObject
        val albumName = albumObj?.get("name")?.jsonPrimitive?.contentOrNull ?: fallbackAlbum
        val thumb =
            albumObj?.get("images")?.jsonArray?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                ?: fallbackThumb
        val durationMs = trackObj["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0L
        val isExplicit = trackObj["explicit"]?.jsonPrimitive?.booleanOrNull ?: false
        return LinkImportSong(
            key = id,
            title = title,
            artistName = artists,
            albumName = albumName,
            durationSeconds = (durationMs / 1000L).toInt().coerceAtLeast(0),
            isExplicit = isExplicit,
            thumbnails = thumb,
        )
    }

    companion object {
        const val LIKED_SONGS_ID = "__nursound_spotify_liked__"

        private val SPOTIFY_URL_REGEX =
            Regex("""open\.spotify\.com/(?:intl-[a-zA-Z-]+/)?(playlist|album)/([A-Za-z0-9]+)""")

        private val YOUTUBE_PLAYLIST_REGEX =
            Regex("""(?:youtube\.com|youtu\.be)/.*?[?&]list=([A-Za-z0-9_-]+)""")

        private val NEXT_DATA_REGEX =
            Regex("""<script\s+id="__NEXT_DATA__"\s+type="application/json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

        private val JSON_ENCODER =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        fun extractSpdcValue(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            val match = Regex("""sp_dc=([^;\s]+)""").find(trimmed)
            return (match?.groupValues?.getOrNull(1) ?: trimmed).takeIf { it.isNotBlank() }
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
                    val songTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                    val subtitle = obj["subtitle"]?.jsonPrimitive?.contentOrNull.orEmpty()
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
                        title = songTitle,
                        artistName = artists,
                        durationSeconds = (durationMs / 1000L).toInt().coerceAtLeast(0),
                        isExplicit = explicit,
                        thumbnails = thumb,
                    )
                }

            return if (songs.isNotEmpty()) {
                FetchedSpotifyPlaylist(title = title, thumbnailUrl = thumb, tracks = songs)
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
