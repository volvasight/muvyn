package com.volvasight.muvyn.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.volvasight.muvyn.data.DownloadState
import com.volvasight.muvyn.data.plan
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.PageContent
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.SearchType
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.clockText
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.components.Cover
import com.volvasight.muvyn.ui.components.ErrorRow
import com.volvasight.muvyn.ui.components.LoadingBox
import com.volvasight.muvyn.ui.components.LoadingRow
import com.volvasight.muvyn.ui.components.LoadingShapes
import com.volvasight.muvyn.ui.components.PlayButtons
import com.volvasight.muvyn.ui.components.SectionTitle
import com.volvasight.muvyn.ui.components.SelectBottomBar
import com.volvasight.muvyn.ui.components.SelectTopBar
import com.volvasight.muvyn.ui.components.skipLine
import com.volvasight.muvyn.ui.components.SongRow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** An artist page's Top songs grid shows this many songs (three rows of two) until "Show all" is tapped. */
internal const val ARTIST_SONGS = 6

/** What an album, artist or playlist can do; [save]'s songs are null when the page isn't loaded yet. */
class PageActions(
    val open: (PageLink) -> Unit = {},
    val save: (PageLink, List<Song>?) -> Unit = { _, _ -> },
    val share: (PageLink) -> Unit = {},
    /** Saves these songs on the phone, and with export copies them to the Music folder too; [onStarted] runs once the save starts (not when the Lossless question is cancelled). */
    val saveMany: (songs: List<Song>, export: Boolean, onStarted: () -> Unit) -> Unit = { _, _, _ -> },
    /** A song's save progress, for its row; null shows none. */
    val saving: (String) -> StateFlow<DownloadState>? = { null },
    /** Select mode started or ended: the app hides the mini player and tabs meanwhile. */
    val onSelecting: (Boolean) -> Unit = {},
    /** Whether the Music folder items show (Android 10 and up). */
    val canExport: Boolean = com.volvasight.muvyn.data.canExport,
)

class PageViewModel(
    private val source: MusicSource, val link: PageLink, private val warm: (List<Song>) -> Unit = {},
    /** How many times each of these songs was played. */
    private val plays: suspend (List<String>) -> Map<String, Int> = { emptyMap() },
) : ViewModel() {
    /** Null while loading. */
    val page = MutableStateFlow<Result<PageContent>?>(null)
    /** Song id to plays, for the artist page's Top songs. */
    val counts = MutableStateFlow<Map<String, Int>>(emptyMap())
    init { load() }
    fun load() {
        page.value = null
        viewModelScope.launch {
            // the artist screen gets the richer artist page; albums and playlists open as before
            page.value = runCatching { if (link.type == SearchType.ARTISTS) source.artistPage(link) else source.page(link) }
                .onSuccess { warm(it.songs.take(3)) }
            page.value?.getOrNull()?.takeIf { link.type == SearchType.ARTISTS }?.let { c -> counts.value = runCatching { plays(c.songs.map { it.id }) }.getOrDefault(emptyMap()) }
        }
    }
}

/** The line under the name: "Radiohead\nAlbum · 12 songs", "by Ann · 28 songs" or "Artist". */
internal fun pageLine(link: PageLink, page: PageContent?): String {
    val by = page?.by ?: link.by
    val count = page?.songs?.size?.let { " · $it ${if (it == 1) "song" else "songs"}" }.orEmpty()
    return when (link.type) {
        SearchType.ARTISTS -> "Artist"
        SearchType.PLAYLISTS -> (if (by.isBlank()) "Playlist" else "by $by") + count
        else -> listOfNotNull(by.ifBlank { null }, (page?.kind ?: "Album") + count).joinToString("\n")
    }
}

/** An album or playlist page (built like your own playlists), or an artist's. */
@Composable
fun PageScreen(
    vm: PageViewModel, savedIds: Set<String>, onBack: () -> Unit, onPlay: (List<Song>, Int, String) -> Unit, onShuffle: (List<Song>, String) -> Unit,
    onMore: (Song) -> Unit, actions: PageActions, bottomInset: Dp,
    /** Artists only: whether the artist is in Your artists, and the star that adds or removes it. */
    starred: Boolean = false, onStar: () -> Unit = {},
    /** Artists only: name looks and logos; null shows the plain name. */
    artistNames: com.volvasight.muvyn.ui.names.ArtistNames? = null,
) {
    val state by vm.page.collectAsStateWithLifecycle()
    val link = vm.link
    val p = state?.getOrNull()
    if (link.type == SearchType.ARTISTS) {
        val counts by vm.counts.collectAsStateWithLifecycle()
        ArtistPage(link, p, state != null && p == null, counts, starred, onStar, onBack, onPlay, onShuffle, onMore, actions, bottomInset, vm::load, artistNameUi(artistNames, p?.name ?: link.name))
        return
    }
    val album = link.type == SearchType.ALBUMS
    var menu by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // the ticked song ids; null = not picking. Not saveable: coming back to the page must not bring old ticks back
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    val pick = picked
    SelectMode(pick != null, actions.onSelecting) { picked = null }
    val songs = p?.songs.orEmpty()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (pick != null) SelectTopBar(pick.size, songs.isNotEmpty() && pick.size == songs.size, { picked = null }, { picked = if (pick.size == songs.size) emptySet() else songs.map { it.id }.toSet() })
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = if (pick != null) SELECT_BAR_ROOM else bottomInset + 16.dp)) {
                item {
                    if (pick == null) Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        IconButton(onBack, Modifier.size(48.dp)) { Icon(Icons.Back, "Back") }
                        Box {
                            IconButton({ menu = true }, Modifier.size(48.dp)) { Icon(Icons.More, "More options") }
                            PageMenu(menu, { menu = false }, link, actions, p?.songs?.takeIf { it.isNotEmpty() }, savedIds) { picked = emptySet() }
                        }
                    }
                    Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp), Arrangement.spacedBy(16.dp), Alignment.Bottom) {
                        Cover(link.url, p?.thumbnailUrl ?: link.thumbnailUrl, null, 132.dp, shape = RoundedCornerShape(14.dp))
                        Column {
                            Text(p?.name ?: link.name, style = MaterialTheme.typography.headlineLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text(pageLine(link, p), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (!p?.songs.isNullOrEmpty() && pick == null) PlayButtons({ onPlay(p!!.songs, 0, p.name) }, { onShuffle(p!!.songs, p.name) }, Modifier.padding(start = 20.dp, top = 18.dp, bottom = 6.dp))
                }
                when {
                    // what the header and first rows will be, so the rows land where the shapes are
                    state == null -> item {
                        LoadingShapes(Modifier.padding(start = 20.dp, end = 8.dp)) {
                            Row(Modifier.padding(top = 18.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp)) {
                                LoadingBox(Modifier.size(93.dp, 48.dp), CircleShape)
                                LoadingBox(Modifier.size(111.dp, 48.dp), CircleShape)
                            }
                            repeat(5) { if (album) LoadingRow(width = 28.dp, height = 14.dp) else LoadingRow() }
                        }
                    }
                    p == null -> item { ErrorRow(link.name, vm::load, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
                    else -> {
                        itemsIndexed(p.songs) { i, s ->
                            SongRow(
                                s, s.id in savedIds, { val now = picked; if (now != null) picked = now.toggled(s.id) else onPlay(p.songs, i, p.name) }, { onMore(s) }, Modifier.padding(start = 20.dp, end = 8.dp),
                                subtitleExtra = if (album) clockText(s.durationSec * 1000) else null,
                                // one album shares one cover: the track number takes its place
                                leading = if (album) { { Text("${i + 1}", Modifier.width(28.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) } } else null,
                                selected = pick?.let { s.id in it },
                                onLongClick = { picked = setOf(s.id) },
                                saving = actions.saving(s.id)?.collectAsStateWithLifecycle()?.value,
                            )
                        }
                        if (p.songs.isEmpty() && p.albums.isEmpty()) item {
                            Text("Nothing to play here.", Modifier.padding(20.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (pick != null) SelectActions(songs.filter { it.id in pick }, savedIds, actions, Modifier.align(Alignment.BottomCenter)) { picked = null }
    }
}

/** Room under a list in select mode, so its last row scrolls clear of the select buttons. */
// shortcut: a fixed guess at the bar's height (two buttons, a line, the gesture area); measure it if rows end up hidden
internal val SELECT_BAR_ROOM = 220.dp

internal fun Set<String>.toggled(id: String) = if (id in this) this - id else this + id

/** While [on], tells the app (to hide the mini player and tabs) and lets Back end select mode. */
@Composable
internal fun SelectMode(on: Boolean, onSelecting: (Boolean) -> Unit, onEnd: () -> Unit) {
    BackHandler(on, onEnd)
    DisposableEffect(on) {
        onSelecting(on)
        onDispose { onSelecting(false) }
    }
}

/** Select mode's buttons for the [picked] songs; [onDone] ends select mode once a save starts, so cancelling the Lossless question keeps the picks. */
@Composable
internal fun SelectActions(picked: List<Song>, savedIds: Set<String>, actions: PageActions, modifier: Modifier = Modifier, onDone: () -> Unit) {
    val bulk = plan(picked, savedIds)
    SelectBottomBar(
        picked.size, picked.isNotEmpty() && bulk.toSave.isEmpty(), skipLine(bulk.alreadySaved), actions.canExport,
        { actions.saveMany(picked, false, onDone) }, { actions.saveMany(picked, true, onDone) }, modifier,
    )
}

/** Save all, Export all to Music folder and Select songs, over a line; for an album's or playlist's loaded [songs]. */
@Composable
fun BulkMenuItems(songs: List<Song>, savedIds: Set<String>, actions: PageActions, onDismiss: () -> Unit, onSelect: () -> Unit) {
    val left = plan(songs, savedIds).toSave.size
    DropdownMenuItem(
        text = { Text("Save all") }, leadingIcon = { Icon(Icons.Download, null) }, enabled = left > 0,
        trailingIcon = { Text(if (left > 0) "$left to save" else "All saved", style = MaterialTheme.typography.bodySmall) },
        onClick = { onDismiss(); actions.saveMany(songs, false) {} },
    )
    if (actions.canExport) DropdownMenuItem(
        text = { Text("Export all to Music folder") }, leadingIcon = { Icon(Icons.Folder, null) },
        onClick = { onDismiss(); actions.saveMany(songs, true) {} },
    )
    DropdownMenuItem(text = { Text("Select songs") }, leadingIcon = { Icon(Icons.SelectList, null) }, onClick = { onDismiss(); onSelect() })
    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

/** Save as playlist (albums and playlists only; [songs] null loads them first) and Share; with [onSelect] and the songs loaded, the save-many items on top. */
@Composable
fun PageMenu(open: Boolean, onDismiss: () -> Unit, link: PageLink, actions: PageActions, songs: List<Song>?, savedIds: Set<String> = emptySet(), onSelect: (() -> Unit)? = null) {
    DropdownMenu(open, onDismiss, shape = RoundedCornerShape(16.dp)) {
        if (songs != null && onSelect != null && link.type != SearchType.ARTISTS) BulkMenuItems(songs, savedIds, actions, onDismiss, onSelect)
        if (link.type != SearchType.ARTISTS) DropdownMenuItem(
            text = { Text("Save as playlist") }, leadingIcon = { Icon(Icons.Plus, null) },
            onClick = { onDismiss(); actions.save(link, songs) },
        )
        DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Share, null) }, onClick = { onDismiss(); actions.share(link) })
    }
}

/** The artist page's name controls: the stored look, the own logo file, and the official logo once looked up (only this page's artist). */
@Composable
private fun artistNameUi(names: com.volvasight.muvyn.ui.names.ArtistNames?, name: String): ArtistNameUi? {
    names ?: return null
    val key = name.trim().lowercase()
    val looks by names.looks.collectAsStateWithLifecycle()
    val look = looks[key]
    // Pair(logo, still looking); asked again when the key is added or changed
    val fanartKey by names.fanartKey.collectAsStateWithLifecycle()
    val official by androidx.compose.runtime.produceState<Pair<java.io.File?, Boolean>>(null to names.hasKey, name, fanartKey) {
        value = null to names.hasKey
        value = names.official(name) to false
    }
    val files = androidx.compose.ui.platform.LocalContext.current.contentResolver
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { names.setOwnLogo(key, files, uri) }
    }
    return ArtistNameUi(
        look, names.ownFile(look), official.first, names.hasKey,
        onStyle = { names.setStyle(key, it) }, onPickLogo = { picker.launch(arrayOf("image/png", "image/webp", "image/svg+xml", "image/jpeg")) },
        onUseOwn = { names.useOwn(key) }, onUseOfficial = { names.useOfficial(key) }, onRemoveLogo = { names.removeOwnLogo(key) }, onTint = { names.setTint(key, it) },
        looking = official.second,
    )
}
