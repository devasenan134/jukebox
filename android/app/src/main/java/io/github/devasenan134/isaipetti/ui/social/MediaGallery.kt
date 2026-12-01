package io.github.devasenan134.isaipetti.ui.social

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.devasenan134.isaipetti.R
import io.github.devasenan134.isaipetti.data.ChatMessage
import io.github.devasenan134.isaipetti.ui.components.LocalApp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// A chat's photos and GIFs full screen, like WhatsApp's (web/src/social/MediaViewer.tsx): swipe through all of
// them, oldest on the left; pinch or double-tap to zoom and drag to look around; swipe down to close; tap to hide
// the bars. A strip of thumbnails at the bottom, and Show in chat, Forward and Save at the top.

private const val PAGE = 60
private const val ZOOM = 2.5f

/**
 * [start] is the picture to show first. [seed] is the chat's media already loaded (newest first, as the server
 * sends it) and [seedMore] whether there's older; without it, the media is loaded until [start] is found.
 * [onJump] goes to a message in the chat (the gallery closes first).
 */
@Composable
fun MediaGallery(
    start: ChatMessage,
    me: Long?,
    onDismiss: () -> Unit,
    seed: List<ChatMessage>? = null,
    seedMore: Boolean = true,
    onJump: ((Long) -> Unit)? = null,
) {
    val context = LocalContext.current
    val social = LocalApp.current.social
    val api = social.api
    val scope = rememberCoroutineScope()
    val conversationId = start.conversationId
    val seeded = seed?.any { it.id == start.id } == true
    var items by remember { mutableStateOf(if (seeded) seed!! else listOf(start)) }
    var more by remember { mutableStateOf(seeded && seedMore) }
    var currentId by remember { mutableLongStateOf(start.id) }
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var forwarding by remember { mutableStateOf<ChatMessage?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }

    // Opened from the chat: load the chat's media, newest first, until the picture tapped is among it.
    LaunchedEffect(Unit) {
        if (seeded) return@LaunchedEffect
        var all = emptyList<ChatMessage>()
        var hasMore = true
        var guard = 0
        while (hasMore && guard++ < 30 && all.none { it.id == start.id }) {
            val page = runCatching { api.shared(conversationId, "media", all.lastOrNull()?.id) }.getOrNull() ?: return@LaunchedEffect
            all = all + page
            hasMore = page.size >= PAGE
        }
        if (all.none { it.id == start.id }) all = (all + start).sortedByDescending { it.id }
        items = all
        more = hasMore
    }

    // Left to right is oldest to newest.
    val list = items.asReversed()
    val pager = rememberPagerState(initialPage = list.indexOfFirst { it.id == currentId }.coerceAtLeast(0)) { list.size }
    val latestList by rememberUpdatedState(list)
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.collect { page -> latestList.getOrNull(page)?.let { currentId = it.id } }
    }
    // Older pictures go on the left: keep showing the same one when they arrive.
    LaunchedEffect(list.size) {
        val i = list.indexOfFirst { it.id == currentId }
        if (i >= 0 && i != pager.currentPage) pager.scrollToPage(i)
    }
    // Near the oldest: load older ones.
    LaunchedEffect(pager.currentPage, more, items.size) {
        val oldest = items.lastOrNull() ?: return@LaunchedEffect
        if (pager.currentPage > 2 || !more) return@LaunchedEffect
        runCatching { api.shared(conversationId, "media", oldest.id) }
            .onSuccess { page -> items = items + page.filter { m -> items.none { it.id == m.id } }; more = page.size >= PAGE }
            .onFailure { more = false }
    }
    val index = list.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
    val current = list.getOrNull(index) ?: start

    forwarding?.let { target ->
        ForwardDialog(
            onForward = { to ->
                forwarding = null
                scope.launch {
                    runCatching { api.forward(conversationId, target.id, to) }
                        .onSuccess {
                            social.refreshConversationsSoon()
                            Toast.makeText(context, if (to.size == 1) "Forwarded" else "Forwarded to ${to.size} chats", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { Toast.makeText(context, it.message ?: "Couldn't forward it", Toast.LENGTH_SHORT).show() }
                }
            },
            onDismiss = { forwarding = null },
        )
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 1f - (dragY / 1000f).coerceIn(0f, 0.6f)))
                // Swipe down (when not zoomed in) to close.
                .draggable(
                    orientation = Orientation.Vertical,
                    enabled = !zoomed,
                    state = rememberDraggableState { delta -> dragY = (dragY + delta).coerceAtLeast(0f) },
                    onDragStopped = {
                        if (dragY > 300f) onDismiss()
                        else animate(dragY, 0f) { value, _ -> dragY = value }
                    },
                ),
        ) {
            HorizontalPager(
                state = pager,
                userScrollEnabled = !zoomed,
                beyondViewportPageCount = 1,
                key = { list.getOrNull(it)?.id ?: it },
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    translationY = dragY
                    val shrink = 1f - (dragY / 3000f).coerceIn(0f, 0.25f)
                    scaleX = shrink
                    scaleY = shrink
                },
            ) { page ->
                list.getOrNull(page)?.let { m ->
                    ZoomablePicture(
                        m,
                        isCurrent = page == pager.currentPage,
                        onTap = { chrome = !chrome },
                        onZoomed = { if (page == pager.currentPage) zoomed = it },
                    )
                }
            }

            AnimatedVisibility(chrome && dragY == 0f, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close", tint = Color.White) }
                    Avatar(current.sender.displayName, current.sender.username, size = 36.dp, user = current.sender)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(
                            if (current.sender.id == me) "You" else current.sender.displayName,
                            color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            whenSent(current.createdAt, DateFormat.is24HourFormat(context)) +
                                if (list.size > 1) " · ${index + 1} of ${list.size}${if (more) "+" else ""}" else "",
                            color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        )
                    }
                    if (onJump != null) {
                        IconButton(onClick = { onDismiss(); onJump(current.id) }) {
                            Icon(painterResource(R.drawable.ic_chat), contentDescription = "Show in chat", tint = Color.White)
                        }
                    }
                    IconButton(onClick = { forwarding = current }) {
                        Icon(painterResource(R.drawable.ic_forward), contentDescription = "Forward", tint = Color.White)
                    }
                    IconButton(onClick = {
                        scope.launch {
                            val saved = runCatching { saveToPhone(context, api.downloadImage(current), "isaipetti-${current.id}") }
                            Toast.makeText(context, saved.fold({ "Saved to Pictures" }, { it.message ?: "Couldn't save it" }), Toast.LENGTH_SHORT).show()
                        }
                    }) { Icon(painterResource(R.drawable.ic_download), contentDescription = "Save", tint = Color.White) }
                }
            }

            AnimatedVisibility(chrome && dragY == 0f, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))))
                        .navigationBarsPadding()
                        .padding(top = 20.dp, bottom = 12.dp),
                ) {
                    if (current.body.isNotBlank()) {
                        Text(
                            current.body,
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 0.dp).padding(bottom = 10.dp),
                        )
                    }
                    if (list.size > 1) {
                        Strip(list, index, onPick = { scope.launch { pager.animateScrollToPage(it) } })
                    }
                }
            }
        }
    }
}

/** One picture that can be pinched or double-tapped to zoom, and moved around while zoomed in. */
@Composable
private fun ZoomablePicture(message: ChatMessage, isCurrent: Boolean, onTap: () -> Unit, onZoomed: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val reportZoom by rememberUpdatedState(onZoomed)
    // Swiped away: it's back to normal size when you come back.
    LaunchedEffect(isCurrent) {
        if (!isCurrent) { scale = 1f; offset = Offset.Zero }
    }
    LaunchedEffect(scale > 1f) { reportZoom(scale > 1f) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { at ->
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero } else {
                            scale = ZOOM
                            offset = (Offset(size.width / 2f, size.height / 2f) - at) * (ZOOM - 1f)
                        }
                    },
                )
            }
            // Two fingers zoom; while zoomed in, one finger moves the picture (so the pager doesn't swipe).
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                            offset = if (scale == 1f) Offset.Zero else offset + event.calculatePan()
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        ChatPicture(
            message,
            Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
            contentScale = ContentScale.Fit,
        )
    }
}

/** The thumbnails along the bottom; the one shown is outlined and kept in view. */
@Composable
private fun Strip(list: List<ChatMessage>, index: Int, onPick: (Int) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(index) { state.animateScrollToItem((index - 3).coerceAtLeast(0)) }
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(list, key = { _, m -> m.id }) { i, m ->
            val shape = RoundedCornerShape(6.dp)
            ChatPicture(
                m,
                Modifier.size(if (i == index) 52.dp else 48.dp)
                    .clip(shape)
                    .then(if (i == index) Modifier.border(BorderStroke(2.dp, Color.White), shape) else Modifier.alpha(0.6f))
                    .clickable { onPick(i) },
            )
        }
    }
}

/** "Today, 14:05", "Yesterday, 09:12" or "28 Nov 2026, 21:40". */
private fun whenSent(millis: Long, is24Hour: Boolean): String {
    val zone = ZoneId.systemDefault()
    val time = Instant.ofEpochMilli(millis).atZone(zone)
    val clock = time.format(DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a"))
    val today = LocalDate.now(zone)
    return when (time.toLocalDate()) {
        today -> "Today, $clock"
        today.minusDays(1) -> "Yesterday, $clock"
        else -> time.format(DateTimeFormatter.ofPattern("d MMM yyyy")) + ", " + clock
    }
}
