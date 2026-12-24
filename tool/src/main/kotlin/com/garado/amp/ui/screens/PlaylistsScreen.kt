package com.garado.amp.ui.screens

import android.view.KeyEvent
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import com.garado.amp.App
import com.garado.amp.data.Track
import com.garado.amp.data.shuffled
import com.garado.amp.ui.components.AppArtwork
import com.garado.amp.ui.components.AppHeader
import com.garado.amp.ui.components.AppIcon
import com.garado.amp.ui.components.AppIcons
import com.garado.amp.ui.components.LibraryList
import com.garado.amp.ui.components.AppText
import com.garado.amp.ui.components.HeaderAction
import com.garado.amp.ui.components.PlayAllRow
import com.garado.amp.ui.components.SelectionHeader
import com.garado.amp.ui.components.SelectionState
import com.garado.amp.ui.components.rowClickable
import com.garado.amp.ui.components.rememberSelection
import com.garado.amp.ui.pxSp
import com.garado.amp.ui.LightType
import com.garado.amp.ui.components.ROW_GAP_PX
import com.garado.amp.ui.components.ROW_SUB_LINE_PX
import com.garado.amp.ui.components.ROW_SUB_PX
import com.garado.amp.ui.components.ROW_TITLE_LINE_PX
import com.garado.amp.ui.components.ROW_TITLE_PX
import com.garado.amp.ui.px
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightThemeTokens
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

class PlaylistDetailScreen(
    sealed: SealedLightActivity,
    private val playlistId: String,
    private val playlistName: String,
) : SimpleLightScreen<Unit>(sealed) {

    // Held on the screen instance so edits survive push/pop of the track-options sheet.
    private val tracks = mutableStateOf<List<Track>?>(null)

    /** The name as it is now, since the playlist can be renamed while open; names the queue. */
    private fun currentName(): String =
        App.library.playlists.value.firstOrNull { it.id == playlistId }?.name ?: playlistName

    // While casting, the rocker belongs to the speaker, see handleVolumeKey.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        App.playback.handleVolumeKey(keyCode) || super.onKeyDown(keyCode, event)

    @Composable
    override fun Content() {
        LaunchedEffect(playlistId) {
            if (tracks.value == null) {
                // Show the last known songs at once, then swap in the server's answer.
                val cached = App.library.cachedPlaylistTracks(playlistId)?.takeIf { it.isNotEmpty() }
                if (cached != null) tracks.value = cached
                val live = App.library.playlistTracks(playlistId)
                // Skipped if an edit replaced the list meanwhile, since live may predate it.
                if (tracks.value == null || tracks.value === cached) tracks.value = live
            }
        }

        val selection = rememberSelection("playlist:$playlistId")

        // Read from the store, not the constructor arg, since the corner menu can rename
        // the playlist while this screen is open.
        val liveName = App.library.playlists.collectAsState().value
            .firstOrNull { it.id == playlistId }?.name ?: playlistName

        LibrarySubPage(LibraryPage.PLAYLIST, liveName) {
            if (selection.active) {
                SelectionHeader(
                    selection = selection,
                    onDelete = {
                        removeSongs(selection.selected)
                        // Stay in edit mode with an empty selection after deleting.
                        selection.begin()
                    },
                    onConfirm = {
                        openSelectionActions(
                            selection.pick(tracks.value.orEmpty()) { it.id },
                            selection,
                        )
                    },
                )
            } else {
                AppHeader(
                    onBack = { goBack() },
                    title = liveName,
                    // Corner menu opens playlist actions (play/rename/delete), not a sort.
                    // A playlist always plays in its own order.
                    rightAction = HeaderAction(
                        AppIcons.MoreHoriz,
                        onLongClick = { go { SettingsScreen(it) } },
                    ) {
                        go { PlaylistActionsScreen(it, playlistId, liveName, fromDetail = true) }
                    },
                    fitTitle = true,
                )
            }
            when (val list = tracks.value) {
                null -> Centered("Loading…")
                else -> if (list.isEmpty()) Centered("Empty playlist") else TrackList(list, selection)
            }
        }
    }

    @Composable
    private fun TrackList(list: List<Track>, selection: SelectionState) {
        val editing = selection.active
        var draggingIndex by remember { mutableStateOf<Int?>(null) }
        var dragOffsetY by remember { mutableStateOf(0f) }
        val rowPx = with(LocalDensity.current) { px(160).toPx() }

        LibraryList(
            anchor = "playlist:$playlistId",
            headerCount = if (editing) 0 else 2,
                modifier = Modifier.fillMaxSize(),
            ) {
            if (!editing) {
                item {
                    PlayAllRow(LightIcons.SHUFFLE, "Shuffle") {
                        App.playback.playQueue(shuffled(list), 0, name = currentName())
                        go { NowPlayingScreen(it) }
                    }
                }
                item { PlayAllRow(AppIcons.Dehaze, "Edit") { selection.begin() } }
            }
            itemsIndexed(list, key = { i, t -> "$i-${t.id}" }) { index, track ->
                val isDragging = index == draggingIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(px(160))
                        .zIndex(if (isDragging) 1f else 0f)
                        .graphicsLayer { translationY = if (isDragging) dragOffsetY else 0f }
                        .rowClickable(
                            onClick = {
                                if (editing) {
                                    selection.toggle(track.id)
                                } else {
                                    if (App.playback.currentTrack.value?.id != track.id) {
                                        App.playback.playQueue(list, index, name = currentName())
                                    }
                                    go { NowPlayingScreen(it) }
                                }
                            },
                            onLongClick = {
                                if (editing) return@rowClickable
                                go {
                                    TrackActionsScreen(
                                        it, track.id,
                                        onSelect = { selection.begin(track.id) },
                                        onRemoveFromPlaylist = { removeSong(index) },
                                    )
                                }
                            },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (editing) {
                        val checked = track.id in selection.selected
                        Box(Modifier.size(px(128)), contentAlignment = Alignment.Center) {
                            AppIcon(
                                if (checked) AppIcons.Selected else AppIcons.Unselected,
                                size = px(66),
                                tint = if (checked) {
                                    LightThemeTokens.colors.content
                                } else {
                                    LightThemeTokens.colors.contentSecondary
                                },
                            )
                        }
                    } else {
                        AppArtwork(track.coverArtId, size = px(128))
                    }
                    Spacer(Modifier.width(px(ROW_GAP_PX)))
                    Column(Modifier.weight(1f)) {
                        AppText(track.title, pxSp(ROW_TITLE_PX), lineHeight = pxSp(ROW_TITLE_LINE_PX), maxLines = 1)
                        AppText(track.artist, pxSp(ROW_SUB_PX), lineHeight = pxSp(ROW_SUB_LINE_PX), dim = true, maxLines = 1)
                    }
                    if (editing) AppIcon(
                        AppIcons.Dehaze,
                        size = px(51),
                        modifier = Modifier.pointerInput(list.size) {
                            detectDragGestures(
                                onDragStart = { draggingIndex = index; dragOffsetY = 0f },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragOffsetY += amount.y
                                },
                                onDragEnd = {
                                    val from = draggingIndex
                                    if (from != null) {
                                        val target = (from + (dragOffsetY / rowPx).roundToInt())
                                            .coerceIn(0, list.lastIndex)
                                        if (target != from) reorder(from, target)
                                    }
                                    draggingIndex = null
                                    dragOffsetY = 0f
                                },
                                onDragCancel = { draggingIndex = null; dragOffsetY = 0f },
                            )
                        },
                    )
                }
            }
        }
    }

    @Composable
    private fun Centered(text: String) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AppText(text, pxSp(LightType.DETAIL_PX), dim = true)
        }
    }

    private fun removeSong(index: Int) {
        val current = tracks.value ?: return
        if (index !in current.indices) return
        tracks.value = current.toMutableList().apply { removeAt(index) }
        App.scope.launch {
            App.library.removeFromPlaylistAt(playlistId, index)
            App.library.refreshPlaylists()
        }
    }

    /** Rewrites the playlist with survivors instead of per-index removal, which can't be batched. */
    private fun removeSongs(ids: Set<String>) {
        val current = tracks.value ?: return
        if (ids.isEmpty()) return
        val remaining = current.filterNot { it.id in ids }
        if (remaining.size == current.size) return
        tracks.value = remaining
        App.scope.launch {
            App.library.reorderPlaylist(playlistId, remaining.map { it.id })
            App.library.refreshPlaylists()
        }
    }

    private fun reorder(from: Int, to: Int) {
        val current = tracks.value ?: return
        if (from !in current.indices || to !in current.indices || from == to) return
        val newList = current.toMutableList().apply { add(to, removeAt(from)) }
        tracks.value = newList
        App.scope.launch {
            App.library.reorderPlaylist(playlistId, newList.map { it.id })
            App.library.refreshPlaylists()
        }
    }
}
