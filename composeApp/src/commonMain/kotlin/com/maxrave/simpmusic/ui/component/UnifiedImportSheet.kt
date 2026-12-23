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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.maxrave.simpmusic.ui.icon.MusicNote
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.UnifiedImportStatus
import com.maxrave.simpmusic.viewModel.UnifiedImportViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.cancel
import simpmusic.composeapp.generated.resources.log_in_to_spotify
import simpmusic.composeapp.generated.resources.unified_import_combine_hint
import simpmusic.composeapp.generated.resources.unified_import_create_new
import simpmusic.composeapp.generated.resources.unified_import_destination
import simpmusic.composeapp.generated.resources.unified_import_done
import simpmusic.composeapp.generated.resources.unified_import_importing
import simpmusic.composeapp.generated.resources.unified_import_link_hint
import simpmusic.composeapp.generated.resources.unified_import_loading
import simpmusic.composeapp.generated.resources.unified_import_matching
import simpmusic.composeapp.generated.resources.unified_import_merge_selected
import simpmusic.composeapp.generated.resources.unified_import_refresh
import simpmusic.composeapp.generated.resources.unified_import_spotify_login_desc
import simpmusic.composeapp.generated.resources.unified_import_start
import simpmusic.composeapp.generated.resources.unified_import_success_summary
import simpmusic.composeapp.generated.resources.unified_import_tab_link
import simpmusic.composeapp.generated.resources.unified_import_tab_spotify
import simpmusic.composeapp.generated.resources.unified_import_title

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnifiedImportSheet(
    onDismiss: () -> Unit,
    onOpenSpotifyLogin: () -> Unit,
    viewModel: UnifiedImportViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = My Spotify, 1 = Link (YT / Spotify)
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
                        // Mode tabs: My Spotify (login) vs Paste Link (YouTube / Spotify)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                label = { Text(stringResource(Res.string.unified_import_tab_spotify)) },
                            )
                            FilterChip(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                label = { Text(stringResource(Res.string.unified_import_tab_link)) },
                            )
                        }

                        Spacer(Modifier.height(12.dp))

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
                            if (!uiState.isSpotifyLoggedIn) {
                                Column(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainer)
                                            .padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = stringResource(Res.string.unified_import_spotify_login_desc),
                                        style = typo().bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Button(
                                        onClick = {
                                            onDismiss()
                                            onOpenSpotifyLogin()
                                        },
                                    ) {
                                        Text(stringResource(Res.string.log_in_to_spotify))
                                    }
                                }
                            } else if (uiState.isLoadingSpotifyLibrary) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(120.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator()
                                }
                            } else if (uiState.spotifyLibraryError != null) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = uiState.spotifyLibraryError.orEmpty(),
                                        color = MaterialTheme.colorScheme.error,
                                        style = typo().bodySmall,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { viewModel.refreshSpotifyLibrary() }) {
                                            Text(stringResource(Res.string.unified_import_refresh))
                                        }
                                        Button(
                                            onClick = {
                                                onDismiss()
                                                onOpenSpotifyLogin()
                                            },
                                        ) {
                                            Text(stringResource(Res.string.log_in_to_spotify))
                                        }
                                    }
                                }
                            } else {
                                if (uiState.selectedSpotifyIds.size > 1 && uiState.targetLocalPlaylistId == null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = stringResource(Res.string.unified_import_merge_selected),
                                            style = typo().bodyMedium,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Switch(
                                            checked = uiState.mergeSelectedIntoOne,
                                            onCheckedChange = viewModel::setMergeSelectedIntoOne,
                                        )
                                    }
                                }

                                LazyColumn(
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    items(uiState.spotifyPlaylists, key = { it.id }) { pl ->
                                        val checked = pl.id in uiState.selectedSpotifyIds
                                        Row(
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(
                                                        if (checked) {
                                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                                        } else {
                                                            MaterialTheme.colorScheme.surfaceContainer
                                                        },
                                                    ).clickable { viewModel.toggleSpotifySelection(pl.id) }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                modifier =
                                                    Modifier
                                                        .size(42.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (!pl.thumbnailUrl.isNullOrBlank()) {
                                                    AsyncImage(
                                                        model = pl.thumbnailUrl,
                                                        contentDescription = pl.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.size(42.dp),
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
                                                Text(
                                                    text = "${pl.owner} · ${pl.trackCount}",
                                                    style = typo().bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                )
                                            }
                                            Checkbox(
                                                checked = checked,
                                                onCheckedChange = { viewModel.toggleSpotifySelection(pl.id) },
                                            )
                                        }
                                    }
                                }

                                Spacer(Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(onClick = { viewModel.refreshSpotifyLibrary() }) {
                                        Text(stringResource(Res.string.unified_import_refresh))
                                    }
                                    Button(
                                        enabled = uiState.selectedSpotifyIds.isNotEmpty(),
                                        onClick = { viewModel.importSelectedSpotifyPlaylists() },
                                    ) {
                                        Text(stringResource(Res.string.unified_import_start))
                                    }
                                }
                            }
                        } else {
                            // Link mode: supports Spotify playlist/album AND YouTube/YT Music playlist links!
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
