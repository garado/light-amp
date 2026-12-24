package com.garado.amp.ui.screens

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import com.garado.amp.ui.LightType
import com.garado.amp.ui.components.AppText
import com.garado.amp.ui.components.TextRole
import com.garado.amp.ui.components.appClickable
import com.garado.amp.ui.px
import com.garado.amp.ui.pxSp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.garado.amp.App
import com.garado.amp.data.PendingAction
import com.garado.amp.data.db.TrackEntity
import com.garado.amp.ui.components.ListScreen
import com.garado.amp.ui.components.ScrollableList
import com.garado.amp.ui.components.SectionLabel
import com.garado.amp.ui.components.TextRow
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/** Plays (and likes/ratings) queued while the server was unreachable, with a manual send. */
class UnsentPlaysScreen(sealed: SealedLightActivity) : SimpleLightScreen<Unit>(sealed) {

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        App.playback.handleVolumeKey(keyCode) || super.onKeyDown(keyCode, event)

    // Held on the screen, since a confirmation page tears the composition down.
    private var actions by mutableStateOf<List<PendingAction>>(emptyList())
    private var tracks by mutableStateOf<Map<String, TrackEntity>>(emptyMap())
    private var status by mutableStateOf<String?>(null)
    private var sending by mutableStateOf(false)

    private suspend fun reload() {
        actions = App.pending.load()
        tracks = App.library.tracksByIds(
            actions.filter { it.kind == PendingAction.Kind.SCROBBLE }.map { it.id },
        )
    }

    private fun send() {
        if (sending) return
        sending = true
        App.scope.launch {
            status = if (!App.library.canSendPending()) {
                "Data Mode doesn't allow sending on this connection"
            } else {
                val sent = runCatching { App.library.flushPending() }.getOrDefault(0)
                val left = App.pending.count.value
                val note = App.pending.lastError.value
                when {
                    left == 0 && note == null -> "Sent $sent"
                    left == 0 -> "Sent $sent; $note"
                    else -> "Sent $sent, $left left: " + (note ?: "server unreachable")
                }
            }
            reload()
            sending = false
        }
    }

    @Composable
    override fun Content() {
        val count by App.pending.count.collectAsState()
        LaunchedEffect(count) { reload() }
        val plays = actions.filter { it.kind == PendingAction.Kind.SCROBBLE }
        val others = actions.size - plays.size

        ListScreen(onBack = { goBack() }, title = "Unsent Plays") {
            Box(modifier = Modifier.weight(1f)) {
                ScrollableList(modifier = Modifier.fillMaxSize()) {
                    status?.let { item { SectionLabel(it) } }
                    if (actions.isEmpty()) {
                        item { TextRow(title = "Nothing waiting") }
                        return@ScrollableList
                    }
                    if (plays.isNotEmpty()) item { SectionLabel("${plays.size} plays (oldest first)") }
                    items(plays) { action ->
                        val track = tracks[action.id]
                        TextRow(
                            title = track?.title ?: action.id,
                            subtitle = listOfNotNull(track?.artist, listenedAt(action.atMs)).joinToString(" · "),
                            onLongClick = { confirmRemove(action, track?.title ?: action.id) },
                        )
                    }
                    if (others > 0) item { TextRow(title = "+ $others likes/ratings waiting") }
                }
            }
            val enabled = !sending && actions.isNotEmpty()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (enabled) Modifier.appClickable(onClick = { send() }) else Modifier)
                    .padding(vertical = px(40)),
                contentAlignment = Alignment.Center,
            ) {
                AppText(
                    if (sending) "SENDING…" else "SEND NOW",
                    pxSp(LightType.COPY_PX),
                    role = TextRole.Button,
                    weight = FontWeight.Normal,
                    dim = !enabled,
                )
            }
        }
    }

    private fun confirmRemove(action: PendingAction, name: String) {
        navigateTo<Boolean>(
            {
                ConfirmScreen(
                    it,
                    title = "Remove Play",
                    message = "Drop this play of \"$name\" without sending it. It can't be undone.",
                    confirmLabel = "Remove",
                )
            },
            resultCallback = { confirmed ->
                if (confirmed == true) App.scope.launch { App.pending.remove(action) }
            },
        )
    }
}

/** "Dec 3, 14:22", with the year added when it isn't this one. */
private fun listenedAt(ms: Long): String {
    val then = Calendar.getInstance().apply { timeInMillis = ms }
    val sameYear = then.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)
    val pattern = if (sameYear) "MMM d, HH:mm" else "MMM d yyyy, HH:mm"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
}
