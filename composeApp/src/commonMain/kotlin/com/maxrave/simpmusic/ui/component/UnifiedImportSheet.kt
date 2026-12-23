package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.maxrave.simpmusic.ui.icon.CheckCircle
import com.maxrave.simpmusic.ui.icon.MusicNote
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.utils.SpotifyPlaylistImporter
import com.maxrave.simpmusic.viewModel.UnifiedImportStatus
import com.maxrave.simpmusic.viewModel.UnifiedImportViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.cancel
import simpmusic.composeapp.generated.resources.tunemymusic_login_yt
import simpmusic.composeapp.generated.resources.tunemymusic_open_button
import simpmusic.composeapp.generated.resources.tunemymusic_step1
import simpmusic.composeapp.generated.resources.tunemymusic_step2
import simpmusic.composeapp.generated.resources.tunemymusic_tab
import simpmusic.composeapp.generated.resources.tunemymusic_yt_connected
import simpmusic.composeapp.generated.resources.tunemymusic_yt_playlists_hint
import simpmusic.composeapp.generated.resources.unified_import_combine_hint
import simpmusic.composeapp.generated.resources.unified_import_create_new
import simpmusic.composeapp.generated.resources.unified_import_destination
import simpmusic.composeapp.generated.resources.unified_import_done
import simpmusic.composeapp.generated.resources.unified_import_importing
import simpmusic.composeapp.generated.resources.unified_import_link_hint
import simpmusic.composeapp.generated.resources.unified_import_loading
import simpmusic.composeapp.generated.resources.unified_import_matching
import simpmusic.composeapp.generated.resources.unified_import_refresh
import simpmusic.composeapp.generated.resources.unified_import_start
import simpmusic.composeapp.generated.resources.unified_import_success_summary
import simpmusic.composeapp.generated.resources.unified_import_tab_link
import simpmusic.composeapp.generated.resources.unified_import_title

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnifiedImportSheet(
    onDismiss: () -> Unit,
    onOpenYouTubeLogin: () -> Unit,
    viewModel: UnifiedImportViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = TuneMyMusic (99% ISRC), 1 = Link (YT / Spotify)
    var linkInput by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = {
            viewModel.resetStatus()
            onDismiss()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent,
        contentColor = Color.Transparent,
        dragHandle = null,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        SheetSurface(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                SheetHandle()
                Text(
                    text = stringResource(Res.string.unified_import_title),
                    style = typo().titleMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(Res.string.unified_import_combine_hint),
                    style = typo().bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(12.dp))

                when (val status = uiState.status) {
                    UnifiedImportStatus.Idle -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                label = { Text(stringResource(Res.string.tunemymusic_tab)) },
                            )
                            FilterChip(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                label = { Text(stringResource(Res.string.unified_import_tab_link)) },
                            )
                        }

                        Spacer(Modifier.height(10.dp))

                        // Destination picker: Create New OR Merge into Existing NURSOUND playlist
                        Text(
                            text = stringResource(Res.string.unified_import_destination),
                            style = typo().labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(end = 8.dp),
                        ) {
                            item {
                                FilterChip(
                                    selected = uiState.targetLocalPlaylistId == null,
                                    onClick = { viewModel.setTargetLocalPlaylist(null) },
                                    label = { Text(stringResource(Res.string.unified_import_create_new)) },
                                )
                            }
                            items(localPlaylists, key = { it.id }) { pl ->
                                FilterChip(
                                    selected = uiState.targetLocalPlaylistId == pl.id,
                                    onClick = { viewModel.setTargetLocalPlaylist(pl.id) },
                                    label = {
                                        Text(
                                            text = pl.title,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        if (selectedTab == 0) {
                            // Step 1: Launch TuneMyMusic pre-configured for Spotify -> YouTube Music (99% ISRC accuracy)
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainer)
                                        .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(Res.string.tunemymusic_step1),
                                    style = typo().bodyMedium,
                                )
                                Text(
                                    text = stringResource(Res.string.tunemymusic_step2),
                                    style = typo().bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    onClick = {
                                        uriHandler.openUri(SpotifyPlaylistImporter.TUNEMYMUSIC_SPOTIFY_TO_YTM_URL)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(stringResource(Res.string.tunemymusic_open_button))
                                }
                            }

                            Spacer(Modifier.height(12.dp))

                            // Step 2: Pull transferred playlists straight from YouTube Music account (or open YT login)
                            if (!uiState.isYouTubeLoggedIn) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            onDismiss()
                                            onOpenYouTubeLogin()
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(stringResource(Res.string.tunemymusic_login_yt))
                                    }
                                    TextButton(onClick = { selectedTab = 1 }) {
                                        Text(stringResource(Res.string.unified_import_tab_link))
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = SimpIcons.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = stringResource(Res.string.tunemymusic_yt_connected),
                                            style = typo().labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    TextButton(onClick = { viewModel.refreshYouTubePlaylists() }) {
                                        Text(stringResource(Res.string.unified_import_refresh))
                                    }
                                }

                                if (uiState.isLoadingYouTubeLibrary) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().height(84.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                    }
                                } else if (uiState.youTubePlaylists.isNotEmpty()) {
                                    Text(
                                        text = stringResource(Res.string.tunemymusic_yt_playlists_hint),
                                        style = typo().bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    LazyColumn(
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        items(uiState.youTubePlaylists, key = { it.browseId }) { pl ->
                                            val thumbUrl = pl.thumbnails.lastOrNull()?.url
                                            Row(
                                                modifier =
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(MaterialTheme.colorScheme.surfaceContainer)
                                                        .clickable {
                                                            viewModel.importYouTubePlaylistById(pl.browseId, pl.title)
                                                        }.padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Box(
                                                    modifier =
                                                        Modifier
                                                            .size(40.dp)
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    if (!thumbUrl.isNullOrBlank()) {
                                                        AsyncImage(
                                                            model = thumbUrl,
                                                            contentDescription = pl.title,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.size(40.dp),
                                                        )
                                                    } else {
                                                        Icon(
                                                            imageVector = SimpIcons.MusicNote,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.primary,
                                                        )
                                                    }
                                                }
                                                Spacer(Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = pl.title,
                                                        style = typo().bodyMedium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    if (pl.author.isNotBlank()) {
                                                        Text(
                                                            text = pl.author,
                                                            style = typo().bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = stringResource(Res.string.unified_import_start),
                                                    style = typo().labelMedium,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            // Link mode: instant for YouTube playlists + fast 429-free parallel matching for public Spotify links!
                            OutlinedTextField(
                                value = linkInput,
                                onValueChange = { linkInput = it },
                                placeholder = { Text(stringResource(Res.string.unified_import_link_hint)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                Button(
                                    enabled = linkInput.isNotBlank(),
                                    onClick = { viewModel.importFromUrl(linkInput) },
                                ) {
                                    Text(stringResource(Res.string.unified_import_start))
                                }
                            }
                        }
                    }

                    UnifiedImportStatus.LoadingSource -> {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(Res.string.unified_import_loading), style = typo().bodyMedium)
                        }
                    }

                    is UnifiedImportStatus.Matching -> {
                        val frac = if (status.total > 0) status.processed.toFloat() / status.total else 0f
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.unified_import_matching, status.processed, status.total),
                                style = typo().bodyMedium,
                            )
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(10.dp))
                            TextButton(onClick = { viewModel.resetStatus() }) {
                                Text(stringResource(Res.string.cancel))
                            }
                        }
                    }

                    is UnifiedImportStatus.Importing -> {
                        val frac = if (status.total > 0) status.processed.toFloat() / status.total else 0f
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.unified_import_importing, status.processed, status.total),
                                style = typo().bodyMedium,
                            )
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        }
                    }

                    is UnifiedImportStatus.Success -> {
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                                    .padding(16.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.unified_import_done),
                                style = typo().titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text =
                                    stringResource(
                                        Res.string.unified_import_success_summary,
                                        status.songsAdded,
                                        status.skippedDuplicates,
                                        status.notFound,
                                    ),
                                style = typo().bodyMedium,
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = {
                                    viewModel.resetStatus()
                                    onDismiss()
                                },
                                modifier = Modifier.align(Alignment.End),
                            ) {
                                Text("OK")
                            }
                        }
                    }

                    is UnifiedImportStatus.Error -> {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        ) {
                            Text(
                                text = status.message,
                                style = typo().bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = { viewModel.resetStatus() },
                                modifier = Modifier.align(Alignment.End),
                            ) {
                                Text(stringResource(Res.string.unified_import_refresh))
                            }
                        }
                    }
                }

                EndOfModalBottomSheet()
            }
        }
    }
}
