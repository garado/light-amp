package com.garado.amp.ui.screens

import android.view.KeyEvent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.garado.amp.App
import com.garado.amp.ui.components.AppIcons
import com.garado.amp.ui.components.ListScreen
import com.garado.amp.ui.components.ScrollableList
import com.garado.amp.ui.components.TrackRow
import com.garado.amp.data.Playlist
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import kotlinx.coroutines.launch

class AddToPlaylistScreen(
    sealed: SealedLightActivity,
    /** One or many. A multi-selection adds in list order. */
    private val trackIds: List<String>,
    /** Narrowed to one playlist folder; null is the top level, laid out like the Playlists tab. */
    private val folder: String? = null,
) : SimpleLightScreen<Unit>(sealed) {

    constructor(sealed: SealedLightActivity, trackId: String) : this(sealed, listOf(trackId))

    // While casting, the rocker belongs to the speaker. See handleVolumeKey.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        App.playback.handleVolumeKey(keyCode) || super.onKeyDown(keyCode, event)

    @Composable
    override fun Content() {
        // Not the server's own: Plex refuses to add to a smart playlist, so
        // offering it here would be a row that only ever fails.
        // Same order as the Playlists tab.
        val playlists = App.sortedPlaylists.collectAsState().value.items.filterNot { it.readOnly }
        val folderOf by App.playlistFolders.collectAsState()
        val starred by App.starredPlaylists.collectAsState()
        if (folder == null) LaunchedEffect(Unit) { App.library.refreshPlaylists() }

        ListScreen(onBack = { goBack() }, title = folder ?: "Add to Playlist") {
            // Rows identical to the Playlists tab's; see LibraryShell's PlaylistsTab.
            ScrollableList(modifier = Modifier.fillMaxSize()) {
                if (folder != null) {
                    items(playlists.filter { folderOf[it.id] == folder }, key = { it.id }) { PlaylistPick(it) }
                    return@ScrollableList
                }
                // First, and shown even with no playlists yet: "these songs are a
                // new playlist" is at least as common a reason to be here as
                // filing them into an existing one.
                // A library row, so its title lines up with the playlists under it.
                item {
                    TrackRow(
                        title = "New Playlist",
                        subtitle = "",
                        coverArtId = null,
                        fallback = AppIcons.Add,
                        onClick = { createAndAdd() },
                    )
                }
                // Starred-and-ungrouped first, then folders, then the rest, as on the tab.
                val byFolder = playlists.filter { folderOf[it.id] != null }.groupBy { folderOf[it.id]!! }
                items(playlists.filter { folderOf[it.id] == null && it.id in starred }, key = { "star:${it.id}" }) { PlaylistPick(it, starred = true) }
                items(byFolder.keys.sorted(), key = { "folder:$it" }) { name ->
                    val count = byFolder[name]!!.size
                    TrackRow(
                        title = name,
                        subtitle = if (count == 1) "1 playlist" else "$count playlists",
                        coverArtId = null,
                        showIcon = false,
                        onClick = { openFolder(name) },
                    )
                }
                items(playlists.filter { folderOf[it.id] == null && it.id !in starred }, key = { it.id }) { PlaylistPick(it) }
            }
        }
    }

    /** The Playlists tab's row, picking instead of opening. */
    @Composable
    private fun PlaylistPick(playlist: Playlist, starred: Boolean = false) {
        val downloaded by App.library.downloadedPlaylistIds.collectAsState()
        TrackRow(
            title = if (starred) "★  ${playlist.name}" else playlist.name,
            subtitle = "",
            coverArtId = playlist.coverArtId,
            fallback = AppIcons.QueueMusic,
            downloaded = playlist.id in downloaded,
            onClick = { addTo(playlist.id) },
        )
    }

    private fun openFolder(name: String) {
        navigateTo<Unit>(
            { AddToPlaylistScreen(it, trackIds, folder = name) },
            // Only called when a playlist was picked there; backing out stays here.
            resultCallback = { goBack(Unit) },
        )
    }

    private fun createAndAdd() {
        navigateTo<String?>(
            { TextEntryScreen(it, title = "New Playlist") },
            resultCallback = { name ->
                if (name.isNullOrBlank()) return@navigateTo
                App.scope.launch {
                    // The songs are part of the create rather than a second pass:
                    // a failed create then can't half-succeed, and Plex won't make
                    // a playlist any other way.
                    // Through the repository, so a local source writes an m3u8
                    // and a server source posts to the server.
                    App.library.createPlaylist(name, trackIds)
                }
                goBack(Unit)
            },
        )
    }

    private fun addTo(playlistId: String) {
        App.scope.launch {
            addSequentially(playlistId)
            App.library.refreshPlaylists()
        }
        // Unit rather than the default null: the result is how a caller tells
        // "added" from "backed out".
        goBack(Unit)
    }

    /**
     * Sequential rather than concurrent: updatePlaylist appends, so parallel
     * calls would race the order.
     */
    private suspend fun addSequentially(playlistId: String) {
        trackIds.forEach { App.library.addToPlaylist(playlistId, it) }
    }
}
