package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.importdata.LinkImportSong
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.ImportProgress
import com.maxrave.domain.repository.ImportRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.domain.utils.toTrack
import com.maxrave.simpmusic.utils.SpotifyPlaylistImporter
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.added_to_playlist
import simpmusic.composeapp.generated.resources.import_invalid_file
import kotlin.math.abs

sealed interface UnifiedImportStatus {
    data object Idle : UnifiedImportStatus

    data object LoadingSource : UnifiedImportStatus

    data class Matching(
        val processed: Int,
        val total: Int,
    ) : UnifiedImportStatus

    data class Importing(
        val processed: Int,
        val total: Int,
    ) : UnifiedImportStatus

    data class Success(
        val playlistsCreated: Int,
        val songsAdded: Int,
        val skippedDuplicates: Int = 0,
        val notFound: Int = 0,
    ) : UnifiedImportStatus

    data class Error(
        val message: String,
    ) : UnifiedImportStatus
}

data class UnifiedImportUiState(
    val isYouTubeLoggedIn: Boolean = false,
    val isLoadingYouTubeLibrary: Boolean = false,
    val youTubePlaylists: List<PlaylistsResult> = emptyList(),
    val targetLocalPlaylistId: Long? = null, // null = create new local playlist
    val status: UnifiedImportStatus = UnifiedImportStatus.Idle,
)

class UnifiedImportViewModel(
    private val dataStoreManager: DataStoreManager,
    private val spotifyImporter: SpotifyPlaylistImporter,
    private val importRepository: ImportRepository,
    private val localPlaylistRepository: LocalPlaylistRepository,
    private val playlistRepository: PlaylistRepository,
    private val searchRepository: SearchRepository,
) : BaseViewModel() {
    private val _uiState = MutableStateFlow(UnifiedImportUiState())
    val uiState: StateFlow<UnifiedImportUiState> = _uiState.asStateFlow()

    val localPlaylists: StateFlow<List<LocalPlaylistEntity>> =
        localPlaylistRepository
            .getAllLocalPlaylists()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var activeJob: Job? = null

    init {
        viewModelScope.launch {
            dataStoreManager.loggedIn.map { it == DataStoreManager.TRUE }.collect { loggedIn ->
                val wasLoggedIn = _uiState.value.isYouTubeLoggedIn
                _uiState.update { it.copy(isYouTubeLoggedIn = loggedIn) }
                if (loggedIn && (!wasLoggedIn || _uiState.value.youTubePlaylists.isEmpty())) {
                    refreshYouTubePlaylists()
                }
            }
        }
    }

    fun refreshYouTubePlaylists() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingYouTubeLibrary = true) }
            val result =
                withContext(Dispatchers.IO) {
                    runCatching { playlistRepository.getLibraryPlaylist().lastOrNull().orEmpty() }.getOrDefault(emptyList())
                }
            _uiState.update {
                it.copy(
                    isLoadingYouTubeLibrary = false,
                    youTubePlaylists = result.filter { pl -> pl.browseId.isNotBlank() },
                )
            }
        }
    }

    fun setTargetLocalPlaylist(playlistId: Long?) {
        _uiState.update { it.copy(targetLocalPlaylistId = playlistId) }
    }

    fun resetStatus() {
        activeJob?.cancel()
        activeJob = null
        _uiState.update { it.copy(status = UnifiedImportStatus.Idle) }
    }

    /**
     * Imports a playlist transferred into YouTube Music (e.g. via TuneMyMusic) directly into NURSOUND
     * — either as a new local playlist or merged into an existing NURSOUND playlist without duplicates.
     */
    fun importYouTubePlaylistById(
        browseOrPlaylistId: String,
        fallbackTitle: String? = null,
    ) {
        val cleanId = browseOrPlaylistId.removePrefix("VL").trim()
        if (cleanId.isBlank()) return

        activeJob?.cancel()
        activeJob =
            viewModelScope.launch {
                _uiState.update { it.copy(status = UnifiedImportStatus.LoadingSource) }
                val targetId = _uiState.value.targetLocalPlaylistId
                val ytResult = playlistRepository.getPlaylistData(cleanId, "views").lastOrNull()
                val browse = (ytResult as? Resource.Success)?.data?.first
                if (browse == null || browse.tracks.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            status =
                                UnifiedImportStatus.Error(
                                    (ytResult as? Resource.Error)?.message ?: "Could not load YouTube playlist",
                                ),
                        )
                    }
                    return@launch
                }

                if (targetId != null) {
                    mergeYouTubeTracksIntoLocalPlaylist(targetId, browse.tracks)
                } else {
                    val json =
                        SpotifyPlaylistImporter.buildYouTubeImportJson(
                            title = browse.title.ifBlank { fallbackTitle ?: "YouTube Playlist" },
                            thumbnail = browse.thumbnails.lastOrNull()?.url,
                            tracks = browse.tracks,
                        )
                    runCoreLinkImport(json)
                }
            }
    }

    fun importFromUrl(rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isBlank()) return

        activeJob?.cancel()
        activeJob =
            viewModelScope.launch {
                _uiState.update { it.copy(status = UnifiedImportStatus.LoadingSource) }
                val targetId = _uiState.value.targetLocalPlaylistId

                // 1. Public Spotify playlist/album URL (uses embed parser directly — zero 429!)
                val spotifyTarget = SpotifyPlaylistImporter.parseSpotifyUrl(url)
                if (spotifyTarget != null) {
                    val fetched =
                        withContext(Dispatchers.IO) {
                            spotifyImporter.fetchPublicSpotifyTarget(spotifyTarget)
                        }.getOrElse { err ->
                            _uiState.update {
                                it.copy(status = UnifiedImportStatus.Error(err.message ?: "Spotify link failed"))
                            }
                            return@launch
                        }
                    if (fetched.tracks.isEmpty()) {
                        _uiState.update { it.copy(status = UnifiedImportStatus.Error("Spotify playlist is empty")) }
                        return@launch
                    }
                    if (targetId != null) {
                        mergeSpotifyTracksIntoLocalPlaylistParallel(targetId, fetched.tracks.distinctBy { it.key })
                    } else {
                        runCoreLinkImport(SpotifyPlaylistImporter.buildLinkImportJson(listOf(fetched)))
                    }
                    return@launch
                }

                // 2. YouTube / YouTube Music playlist URL (instant import, zero matching delay!)
                val ytPlaylistId = SpotifyPlaylistImporter.extractYouTubePlaylistId(url)
                if (ytPlaylistId != null) {
                    importYouTubePlaylistById(ytPlaylistId)
                    return@launch
                }

                _uiState.update {
                    it.copy(status = UnifiedImportStatus.Error("Unsupported URL. Paste a YouTube or Spotify playlist link."))
                }
            }
    }

    private suspend fun runCoreLinkImport(jsonPayload: String) {
        val invalidMsg = getString(Res.string.import_invalid_file)
        importRepository.import(jsonPayload, invalidMsg).collect { progress ->
            val mapped =
                when (progress) {
                    is ImportProgress.Preparing -> UnifiedImportStatus.LoadingSource
                    is ImportProgress.Matching -> UnifiedImportStatus.Matching(progress.processed, progress.total)
                    is ImportProgress.Importing -> UnifiedImportStatus.Importing(progress.processed, progress.total)
                    is ImportProgress.Success ->
                        UnifiedImportStatus.Success(
                            playlistsCreated = progress.result.playlistsCreated,
                            songsAdded = progress.result.songsImported,
                            notFound = progress.result.notFound,
                        )
                    is ImportProgress.Error -> UnifiedImportStatus.Error(progress.message)
                }
            _uiState.update { it.copy(status = mapped) }
        }
    }

    private suspend fun mergeYouTubeTracksIntoLocalPlaylist(
        targetPlaylistId: Long,
        tracks: List<Track>,
    ) {
        val existingIds =
            withContext(Dispatchers.IO) {
                localPlaylistRepository.getFullPlaylistTracks(targetPlaylistId).map { it.videoId }.toMutableSet()
            }
        val addedMsg = getString(Res.string.added_to_playlist)
        var added = 0
        var skipped = 0
        val total = tracks.size
        tracks.forEachIndexed { idx, track ->
            _uiState.update { it.copy(status = UnifiedImportStatus.Importing(idx + 1, total)) }
            if (track.videoId.isBlank() || track.videoId in existingIds) {
                skipped++
            } else {
                existingIds += track.videoId
                localPlaylistRepository
                    .addTrackToLocalPlaylist(
                        id = targetPlaylistId,
                        song = track.toSongEntity(),
                        successMessage = addedMsg,
                        updatedYtMessage = addedMsg,
                        errorMessage = "Error",
                    ).lastOrNull()
                added++
            }
        }
        _uiState.update {
            it.copy(
                status =
                    UnifiedImportStatus.Success(
                        playlistsCreated = 0,
                        songsAdded = added,
                        skippedDuplicates = skipped,
                    ),
            )
        }
    }

    private suspend fun mergeSpotifyTracksIntoLocalPlaylistParallel(
        targetPlaylistId: Long,
        songs: List<LinkImportSong>,
    ) {
        val existingIds =
            withContext(Dispatchers.IO) {
                localPlaylistRepository.getFullPlaylistTracks(targetPlaylistId).map { it.videoId }.toMutableSet()
            }
        val addedMsg = getString(Res.string.added_to_playlist)
        val total = songs.size
        val matchedTracks = mutableListOf<Track>()
        var processed = 0
        var notFound = 0

        _uiState.update { it.copy(status = UnifiedImportStatus.Matching(0, total)) }

        // Parallel search in batches of 6 (~6x faster than sequential)
        songs.chunked(6).forEach { batch ->
            val batchMatches =
                withContext(Dispatchers.IO) {
                    coroutineScope {
                        batch
                            .map { song ->
                                async {
                                    val query =
                                        listOfNotNull(
                                            SpotifyPlaylistImporter.cleanTitleForSearch(song.title),
                                            song.artistName?.firstOrNull(),
                                        ).joinToString(" ")
                                    val searchResult = searchRepository.getSearchDataSong(query).lastOrNull()
                                    val candidates = (searchResult as? Resource.Success)?.data.orEmpty()
                                    val best =
                                        candidates.firstOrNull { candidate ->
                                            song.durationSeconds <= 0 ||
                                                abs((candidate.durationSeconds ?: 0) - song.durationSeconds) <= 6
                                        } ?: candidates.firstOrNull()
                                    best?.toTrack()
                                }
                            }.awaitAll()
                    }
                }
            batchMatches.forEach { track ->
                if (track != null) matchedTracks += track else notFound++
            }
            processed += batch.size
            _uiState.update { it.copy(status = UnifiedImportStatus.Matching(processed, total)) }
        }

        var added = 0
        var skipped = 0
        matchedTracks.forEachIndexed { idx, track ->
            _uiState.update { it.copy(status = UnifiedImportStatus.Importing(idx + 1, matchedTracks.size)) }
            if (track.videoId.isBlank() || track.videoId in existingIds) {
                skipped++
            } else {
                existingIds += track.videoId
                localPlaylistRepository
                    .addTrackToLocalPlaylist(
                        id = targetPlaylistId,
                        song = track.toSongEntity(),
                        successMessage = addedMsg,
                        updatedYtMessage = addedMsg,
                        errorMessage = "Error",
                    ).lastOrNull()
                added++
            }
        }

        _uiState.update {
            it.copy(
                status =
                    UnifiedImportStatus.Success(
                        playlistsCreated = 0,
                        songsAdded = added,
                        skippedDuplicates = skipped,
                        notFound = notFound,
                    ),
            )
        }
    }
}
