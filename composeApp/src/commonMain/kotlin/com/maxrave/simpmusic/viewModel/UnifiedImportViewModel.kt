package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.importdata.LinkImportSong
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.ImportProgress
import com.maxrave.domain.repository.ImportRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.domain.utils.toTrack
import com.maxrave.simpmusic.utils.FetchedSpotifyPlaylist
import com.maxrave.simpmusic.utils.SpotifyLinkType
import com.maxrave.simpmusic.utils.SpotifyPlaylistImporter
import com.maxrave.simpmusic.utils.SpotifyRemotePlaylist
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
    val isSpotifyLoggedIn: Boolean = false,
    val isLoadingSpotifyLibrary: Boolean = false,
    val spotifyPlaylists: List<SpotifyRemotePlaylist> = emptyList(),
    val spotifyLibraryError: String? = null,
    val selectedSpotifyIds: Set<String> = emptySet(),
    val targetLocalPlaylistId: Long? = null, // null = create new local playlist(s)
    val mergeSelectedIntoOne: Boolean = false,
    val customPlaylistName: String = "",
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
            dataStoreManager.spdc.map { it.isNotBlank() }.collect { loggedIn ->
                val wasLoggedIn = _uiState.value.isSpotifyLoggedIn
                _uiState.update { it.copy(isSpotifyLoggedIn = loggedIn) }
                if (loggedIn && (!wasLoggedIn || _uiState.value.spotifyPlaylists.isEmpty())) {
                    refreshSpotifyLibrary()
                }
            }
        }
    }

    fun refreshSpotifyLibrary() {
        viewModelScope.launch {
            val spdc = dataStoreManager.spdc.first()
            if (spdc.isBlank()) {
                _uiState.update {
                    it.copy(
                        isSpotifyLoggedIn = false,
                        isLoadingSpotifyLibrary = false,
                        spotifyPlaylists = emptyList(),
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(isLoadingSpotifyLibrary = true, spotifyLibraryError = null) }
            val result = withContext(Dispatchers.IO) { spotifyImporter.fetchUserSpotifyLibrary(spdc) }
            result
                .onSuccess { list ->
                    _uiState.update {
                        it.copy(
                            isLoadingSpotifyLibrary = false,
                            spotifyPlaylists = list,
                            spotifyLibraryError = null,
                        )
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingSpotifyLibrary = false,
                            spotifyLibraryError = err.message ?: "Failed to load Spotify library",
                        )
                    }
                }
        }
    }

    fun toggleSpotifySelection(id: String) {
        _uiState.update { state ->
            val next =
                if (id in state.selectedSpotifyIds) {
                    state.selectedSpotifyIds - id
                } else {
                    state.selectedSpotifyIds + id
                }
            state.copy(selectedSpotifyIds = next)
        }
    }

    fun setTargetLocalPlaylist(playlistId: Long?) {
        _uiState.update { it.copy(targetLocalPlaylistId = playlistId) }
    }

    fun setMergeSelectedIntoOne(merge: Boolean) {
        _uiState.update { it.copy(mergeSelectedIntoOne = merge) }
    }

    fun setCustomPlaylistName(name: String) {
        _uiState.update { it.copy(customPlaylistName = name) }
    }

    fun resetStatus() {
        activeJob?.cancel()
        activeJob = null
        _uiState.update { it.copy(status = UnifiedImportStatus.Idle) }
    }

    fun importSelectedSpotifyPlaylists() {
        val state = _uiState.value
        val selected = state.spotifyPlaylists.filter { it.id in state.selectedSpotifyIds }
        if (selected.isEmpty()) return

        activeJob?.cancel()
        activeJob =
            viewModelScope.launch {
                _uiState.update { it.copy(status = UnifiedImportStatus.LoadingSource) }
                val spdc = dataStoreManager.spdc.first()
                val fetched = mutableListOf<FetchedSpotifyPlaylist>()
                for (pl in selected) {
                    val res =
                        withContext(Dispatchers.IO) {
                            spotifyImporter.fetchSpotifyPlaylist(
                                playlistId = pl.id,
                                rawSpdc = spdc,
                                fallbackTitle = pl.title,
                                fallbackThumbnail = pl.thumbnailUrl,
                            )
                        }
                    res.onSuccess {
                        if (it.tracks.isNotEmpty()) fetched += it
                    }
                }
                if (fetched.isEmpty()) {
                    _uiState.update {
                        it.copy(status = UnifiedImportStatus.Error("Could not read tracks from selected Spotify playlists"))
                    }
                    return@launch
                }

                val targetId = state.targetLocalPlaylistId
                if (targetId != null) {
                    mergeSpotifyTracksIntoLocalPlaylist(
                        targetPlaylistId = targetId,
                        songs = fetched.flatMap { it.tracks }.distinctBy { it.key },
                    )
                } else {
                    val playlistsToCreate =
                        if (state.mergeSelectedIntoOne && fetched.size > 1) {
                            val mergedTitle =
                                state.customPlaylistName.trim().ifBlank {
                                    fetched.joinToString(" + ") { it.title }.take(60)
                                }
                            listOf(
                                FetchedSpotifyPlaylist(
                                    title = mergedTitle,
                                    thumbnailUrl = fetched.first().thumbnailUrl,
                                    tracks = fetched.flatMap { it.tracks }.distinctBy { it.key },
                                ),
                            )
                        } else {
                            fetched
                        }
                    runCoreLinkImport(SpotifyPlaylistImporter.buildLinkImportJson(playlistsToCreate))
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

                // 1. Check Spotify URL (playlist or album)
                val spotifyTarget = SpotifyPlaylistImporter.parseSpotifyUrl(url)
                if (spotifyTarget != null) {
                    val spdc = dataStoreManager.spdc.first()
                    val fetchedRes =
                        withContext(Dispatchers.IO) {
                            when (spotifyTarget.type) {
                                SpotifyLinkType.PLAYLIST -> spotifyImporter.fetchSpotifyPlaylist(spotifyTarget.id, spdc)
                                SpotifyLinkType.ALBUM -> spotifyImporter.fetchSpotifyAlbum(spotifyTarget.id, spdc)
                            }
                        }
                    val fetched =
                        fetchedRes.getOrElse { err ->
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
                        mergeSpotifyTracksIntoLocalPlaylist(targetId, fetched.tracks.distinctBy { it.key })
                    } else {
                        runCoreLinkImport(SpotifyPlaylistImporter.buildLinkImportJson(listOf(fetched)))
                    }
                    return@launch
                }

                // 2. Check YouTube / YouTube Music playlist URL
                val ytPlaylistId = SpotifyPlaylistImporter.extractYouTubePlaylistId(url)
                if (ytPlaylistId != null) {
                    val ytResult =
                        playlistRepository
                            .getPlaylistData(ytPlaylistId, "views")
                            .lastOrNull()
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
                                title = browse.title.ifBlank { "YouTube Playlist" },
                                thumbnail = browse.thumbnails.lastOrNull()?.url,
                                tracks = browse.tracks,
                            )
                        runCoreLinkImport(json)
                    }
                    return@launch
                }

                _uiState.update {
                    it.copy(status = UnifiedImportStatus.Error("Unsupported URL. Paste a Spotify or YouTube playlist link."))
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

    private suspend fun mergeSpotifyTracksIntoLocalPlaylist(
        targetPlaylistId: Long,
        songs: List<LinkImportSong>,
    ) {
        val existingIds =
            withContext(Dispatchers.IO) {
                localPlaylistRepository.getFullPlaylistTracks(targetPlaylistId).map { it.videoId }.toMutableSet()
            }
        val addedMsg = getString(Res.string.added_to_playlist)
        var added = 0
        var skipped = 0
        var notFound = 0
        val total = songs.size

        songs.forEachIndexed { idx, song ->
            _uiState.update { it.copy(status = UnifiedImportStatus.Matching(idx + 1, total)) }
            val query = listOfNotNull(song.title, song.artistName?.firstOrNull()).joinToString(" ")
            val searchResult = searchRepository.getSearchDataSong(query).lastOrNull()
            val candidates = (searchResult as? Resource.Success)?.data.orEmpty()
            val best =
                candidates.firstOrNull { candidate ->
                    song.durationSeconds <= 0 ||
                        abs((candidate.durationSeconds ?: 0) - song.durationSeconds) <= 8
                } ?: candidates.firstOrNull()

            if (best == null) {
                notFound++
            } else {
                val track = best.toTrack()
                if (track.videoId in existingIds) {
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
