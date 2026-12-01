package io.github.devasenan134.isaipetti.ui.social

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.devasenan134.isaipetti.R
import io.github.devasenan134.isaipetti.data.ChatMessage
import io.github.devasenan134.isaipetti.data.Conversation
import io.github.devasenan134.isaipetti.data.Friend
import io.github.devasenan134.isaipetti.ui.components.LocalApp

// What's been shared in a chat, like WhatsApp's "Media, links and docs" (web/src/social/ChatInfo.tsx): a row
// on the chat's info sheet with the newest pictures, opening tabs of photos and GIFs, links, songs and voice
// messages. Each one can be opened (picture, link, song, recording) or found in the chat.

private const val PAGE = 60
private val TABS = listOf("media" to "Media", "links" to "Links", "songs" to "Songs", "voice" to "Voice")
private val LINK = Regex("""\b(?:https?://|www\.)[^\s<>"']+""", RegexOption.IGNORE_CASE)

/** The web addresses in a message's text, in order (an address starting "www." gets https:// in front). */
fun linksIn(text: String): List<String> = LINK.findAll(text)
    .map { it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'', '"') }
    .map { if (it.startsWith("www.", ignoreCase = true)) "https://$it" else it }
    .toList()

/** A DM's info: who it's with, and what's been shared. Groups have the shared row in their members sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInfoSheet(conversation: Conversation, me: Long?, friend: Friend?, onOpenShared: () -> Unit, onDismiss: () -> Unit) {
    val other = conversation.members.firstOrNull { it.id != me } ?: return
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(other.displayName, other.username, size = 96.dp, online = friend?.online == true, user = other)
            Text(
                other.displayName,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                "@${other.username}" + if (friend?.online == true) " · Online" else "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            friend?.nowPlaying?.let {
                Text(
                    "♪ Listening to ${it.title}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        SharedRow(conversation.id, onOpenShared, Modifier.padding(top = 12.dp, bottom = 24.dp))
    }
}

/** "Media, links and songs ›" with the newest few pictures under it. */
@Composable
fun SharedRow(conversationId: Long, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val api = LocalApp.current.social.api
    var recent by remember { mutableStateOf(emptyList<ChatMessage>()) }
    LaunchedEffect(conversationId) {
        runCatching { api.shared(conversationId, "media") }.onSuccess { recent = it.take(4) }
    }
    Column(modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Media, links and songs", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
        if (recent.isNotEmpty()) {
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                recent.forEach { ChatPicture(it, Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(6.dp))) }
                // Keep each the same size when there are fewer than four.
                repeat(4 - recent.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

/** The tabs of what's been shared, newest first, loading more as you scroll to the end. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedSheet(conversation: Conversation, me: Long?, onJump: (Long) -> Unit, onDismiss: () -> Unit) {
    val api = LocalApp.current.social.api
    val uri = LocalUriHandler.current
    val voicePlayer = rememberVoicePlayer(rememberCoroutineScope())
    var tab by remember { mutableStateOf("media") }
    var items by remember { mutableStateOf<List<ChatMessage>?>(null) }
    var more by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<ChatMessage?>(null) }
    var loadingAfter by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(conversation.id, tab) {
        items = null
        loadingAfter = null
        failed = false
        runCatching { api.shared(conversation.id, tab) }
            .onSuccess { items = it; more = it.size >= PAGE }
            .onFailure { failed = true }
    }
    // Asked for by the last item when it's shown; the key stops it asking twice for the same page.
    val last = items?.lastOrNull()?.id
    LaunchedEffect(loadingAfter) {
        val before = loadingAfter ?: return@LaunchedEffect
        runCatching { api.shared(conversation.id, tab, before) }
            .onSuccess { page -> items = items.orEmpty() + page; more = page.size >= PAGE }
            .onFailure { more = false }
    }
    fun loadMore() { if (more && last != null && loadingAfter != last) loadingAfter = last }
    fun who(m: ChatMessage) = (if (m.sender.id == me) "You" else m.sender.displayName) + " · " + chatTime(m.createdAt)
    fun jump(id: Long) { viewing = null; onJump(id) }

    viewing?.let { m -> MediaGallery(m, me, onDismiss = { viewing = null }, seed = items, seedMore = more, onJump = { jump(it) }) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            Text("Media, links and songs", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp))
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TABS.forEach { (key, label) ->
                    FilterChip(selected = tab == key, onClick = { tab = key }, label = { Text(label) })
                }
            }
            val list = items
            val empty = when (tab) {
                "media" -> "No photos or GIFs yet"
                "links" -> "No links yet"
                "songs" -> "No songs shared yet"
                else -> "No voice messages yet"
            }
            when {
                failed -> Hint("Couldn't load this right now")
                list == null -> Hint("Loading…")
                list.isEmpty() -> Hint(empty)
                tab == "media" -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    byMonth(list).forEach { (month, group) ->
                        item(key = "h-$month", span = { GridItemSpan(maxLineSpan) }) { MonthHeading(month, Modifier.padding(top = 8.dp)) }
                        items(group, key = { it.id }) { m ->
                            ChatPicture(m, Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).clickable { viewing = m })
                        }
                    }
                    if (more) item(span = { GridItemSpan(maxLineSpan) }) { LaunchedEffect(last) { loadMore() } }
                }
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                    // A message can have more than one link: each gets a row.
                    byMonth(list).forEach { (month, group) ->
                        item(key = "h-$month") { MonthHeading(month, Modifier.padding(start = 16.dp, top = 8.dp)) }
                        val rows = if (tab == "links") group.flatMap { m -> linksIn(m.body).mapIndexed { i, url -> Triple(m, url, "${m.id}-$i") } }
                        else group.map { Triple(it, null, "${it.id}") }
                        items(rows, key = { it.third }) { (m, url) ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .then(if (url != null) Modifier.clickable { runCatching { uri.openUri(url) } } else Modifier)
                                    .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    when {
                                        url != null -> LinkLine(url)
                                        m.song != null -> SongCard(m.song)
                                        m.voiceMs != null -> VoiceMessage(m, voicePlayer)
                                    }
                                    Text(
                                        who(m),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        modifier = Modifier.padding(top = 2.dp, start = if (url != null) 56.dp else 0.dp),
                                    )
                                }
                                IconButton(onClick = { jump(m.id) }) { Icon(painterResource(R.drawable.ic_chat), contentDescription = "Show in chat") }
                            }
                        }
                    }
                    if (more) item { LaunchedEffect(last) { loadMore() } }
                }
            }
        }
    }
}

/** Items under headings like WhatsApp's: "This week", "This month", then "October" (and "October 2025" from other years), newest first. */
private fun byMonth(items: List<ChatMessage>): List<Pair<String, List<ChatMessage>>> {
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.LocalDate.now(zone)
    return items.groupBy { m ->
        val day = java.time.Instant.ofEpochMilli(m.createdAt).atZone(zone).toLocalDate()
        when {
            day.isAfter(today.minusDays(7)) -> "This week"
            day.year == today.year && day.month == today.month -> "This month"
            day.year == today.year -> day.format(java.time.format.DateTimeFormatter.ofPattern("LLLL"))
            else -> day.format(java.time.format.DateTimeFormatter.ofPattern("LLLL yyyy"))
        }
    }.toList()
}

@Composable
private fun MonthHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(bottom = 6.dp),
    )
}

/** A link's site in bold and the whole address under it. */
@Composable
private fun LinkLine(url: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(R.drawable.ic_link), contentDescription = null) }
        Column(Modifier.padding(start = 12.dp)) {
            val host = runCatching { java.net.URI(url).host?.removePrefix("www.") }.getOrNull() ?: url
            Text(host, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(24.dp),
    )
}
