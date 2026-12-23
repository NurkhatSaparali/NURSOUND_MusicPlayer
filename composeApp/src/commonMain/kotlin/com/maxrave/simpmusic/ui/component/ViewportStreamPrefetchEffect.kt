package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.maxrave.simpmusic.utils.StreamPrefetchManager
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import org.koin.compose.koinInject

/**
 * Observes [lazyListState] and, once scrolling settles for [debounceMs], asks
 * [StreamPrefetchManager] to pre-resolve the YouTube stream URLs for the visible tracks
 * currently on screen (metadata only, zero audio bytes).
 */
@OptIn(FlowPreview::class)
@Composable
fun ViewportStreamPrefetchEffect(
    lazyListState: LazyListState,
    visibleVideoIdsProvider: () -> List<String>,
    debounceMs: Long = 350L,
) {
    val prefetchManager = koinInject<StreamPrefetchManager>()
    val latestProvider by rememberUpdatedState(visibleVideoIdsProvider)

    LaunchedEffect(lazyListState) {
        snapshotFlow {
            if (lazyListState.isScrollInProgress) {
                null
            } else {
                latestProvider()
            }
        }.filterNotNull()
            .distinctUntilChanged()
            .debounce(debounceMs)
            .collect { ids ->
                if (ids.isNotEmpty()) {
                    prefetchManager.prefetchViewport(ids)
                }
            }
    }
}

/**
 * Convenience overload for playlist/album `LazyColumn`s whose track item keys follow the
 * `"<videoId>item_<suffix>"` pattern.
 */
@Composable
fun ViewportStreamPrefetchByKeyEffect(
    lazyListState: LazyListState,
    debounceMs: Long = 350L,
) {
    ViewportStreamPrefetchEffect(
        lazyListState = lazyListState,
        debounceMs = debounceMs,
        visibleVideoIdsProvider = {
            lazyListState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                val key = info.key as? String ?: return@mapNotNull null
                val sep = key.indexOf("item_")
                if (sep <= 0) null else key.substring(0, sep).takeIf { it.isNotBlank() }
            }
        },
    )
}
