package com.volvasight.muvyn.ui.home

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.R
import com.volvasight.muvyn.data.HttpCaps
import com.volvasight.muvyn.data.PickedArtist
import com.volvasight.muvyn.data.readCapped
import com.volvasight.muvyn.data.source.PageContent
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.clockText
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.components.Cover
import com.volvasight.muvyn.ui.components.CoverArt
import com.volvasight.muvyn.ui.components.ErrorRow
import com.volvasight.muvyn.ui.components.LoadingShapes
import com.volvasight.muvyn.ui.components.LocalImageClient
import com.volvasight.muvyn.ui.components.LocalNowPlaying
import com.volvasight.muvyn.ui.components.PlayingBars
import com.volvasight.muvyn.ui.components.coverBitmap
import com.volvasight.muvyn.ui.components.tintOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** The obsidian page: near-black under the photo, glass cards and pills on it, whatever the app's theme. */
internal val Bg = Color(0xFF0C0D10)
internal val Glass = Color.White.copy(alpha = .08f)
private val GlassBorder = Color.White.copy(alpha = .09f)
private val Muted = Color.White.copy(alpha = .62f)

/** The serif the app uses for names and headings (the onboarding names, the stats). */
@OptIn(ExperimentalTextApi::class)
internal val Bodoni = FontFamily(Font(R.font.bodonimoda, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600), FontVariation.Setting("opsz", 28f))))

/** The songs you played come first, most played first; the rest keep the order they came in. */
internal fun topSongsOrder(songs: List<Song>, counts: Map<String, Int>): List<Song> =
    songs.withIndex().sortedWith(compareByDescending<IndexedValue<Song>> { counts[it.value.id] ?: 0 }.thenBy { it.index }).map { it.value }

/**
 * The artist's photo asked for at 1080 px wide: YouTube's picture servers resize on request, so this is real detail,
 * not a stretched small one. A wide header banner keeps its shape; a square avatar stays square.
 */
internal fun heroArt(url: String?): String? {
    url ?: return null
    Regex("=w(\\d+)-h(\\d+)").find(url)?.let { m ->
        val (w, h) = m.destructured.toList().map { it.toInt() }
        val asked = if (w > h) "=w1080-h${(1080L * h / w).coerceAtLeast(1)}" else "=w1080-h1080"
        return url.replaceFirst(m.value, asked)
    }
    return url.replaceFirst(Regex("=s\\d+"), "=w1080-h1080")
}

/** The page colour under the photo: the photo's colour taken a little darker, or a quiet grey before the photo has loaded. */
internal fun pageTint(fromPhoto: Color?, page: Color, quiet: Color): Color = com.volvasight.muvyn.ui.playlists.fadeColor(fromPhoto, page, quiet)

/** The star: adds the artist to Your artists, or takes it out when it is already there. */
internal fun toggleArtist(list: List<PickedArtist>, link: PageLink): List<PickedArtist> {
    val key = link.name.trim().lowercase()
    return if (list.any { it.key == key }) list.filter { it.key != key } else list + PickedArtist(link.name, link.url, link.thumbnailUrl)
}

internal fun playsText(n: Int) = "$n ${if (n == 1) "play" else "plays"}"

/** "Single · 2026", "Album · 2024 · 12 songs", or just "Album" when the listing said nothing more. */
internal fun albumLine(a: PageLink): String {
    val parts = mutableListOf(a.releaseKind ?: "Album")
    a.year?.let { parts += it.toString() }
    a.songs?.let { parts += "$it ${if (it == 1) "song" else "songs"}" }
    return parts.joinToString(" · ")
}

private fun fetchHero(client: OkHttpClient?, url: String?): ImageBitmap? {
    val big = heroArt(url) ?: return null
    return runCatching {
        client?.newCall(Request.Builder().url(big).build())?.execute()?.use { r ->
            if (!r.isSuccessful) return@use null
            val bytes = r.body?.readCapped(HttpCaps.IMAGE_BYTES, "artist picture") ?: return@use null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
    }.getOrNull()
}

/**
 * An artist, obsidian-style: the real header photo over the top of the screen with the name and the subscriber /
 * monthly-listener / view pills on it, then Play, Shuffle and the star, the latest release, Top songs as a
 * two-column grid, Albums and Singles & EPs as separate shelves, Fans might also like, and About. The extras come
 * from the InnerTube browse; a page that fell back to the older source simply has no pills or extra shelves.
 * Back and the menu sit on the photo and scroll away with it.
 */
@Composable
internal fun ArtistPage(
    link: PageLink, p: PageContent?, failed: Boolean, counts: Map<String, Int>, starred: Boolean, onStar: () -> Unit,
    onBack: () -> Unit, onPlay: (List<Song>, Int, String) -> Unit, onShuffle: (List<Song>, String) -> Unit, onMore: (Song) -> Unit,
    actions: PageActions, bottomInset: Dp, onRetry: () -> Unit,
    names: ArtistNameUi? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val client = LocalImageClient.current
    val files = LocalContext.current.contentResolver
    val name = p?.name ?: link.name
    val photoUrl = p?.thumbnailUrl ?: link.thumbnailUrl
    val photo by produceState<ImageBitmap?>(null, photoUrl, client) {
        value = withContext(Dispatchers.IO) { fetchHero(client, photoUrl) } ?: coverBitmap(client, photoUrl, null, files)?.asImageBitmap()
    }
    val tint = remember(photo) { pageTint(photo?.let { tintOf(it.asAndroidBitmap()) }, Bg, Color(0xFF1C1F26)) }
    val songs = p?.songs.orEmpty()
    val ordered = remember(songs, counts) { topSongsOrder(songs, counts) }
    var allSongs by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var menu by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var nameSheet by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val look = names?.look
    val shown = com.volvasight.muvyn.data.shownForArtist(look, starred, names?.official != null)
    val shownLogo = when (shown) { is com.volvasight.muvyn.data.Shown.Own -> names?.ownLogo; is com.volvasight.muvyn.data.Shown.Official -> names?.official; else -> null }
    val pills = listOfNotNull(p?.subscribers, p?.monthlyListeners, p?.views)

    val list = rememberLazyListState()
    val heroH = LocalConfiguration.current.screenHeightDp.dp * .44f
    val statusH = with(density) { WindowInsets.statusBars.getTop(density).toDp() }

    // the screen hands this page the whole height, status bar included, so the photo starts at the very top
    Box(Modifier.fillMaxSize().background(Bg)) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list, contentPadding = PaddingValues(bottom = bottomInset + 16.dp),
        ) {
            item {
                // while the photo is on screen: once it scrolls away, the page's own icons come back
                com.volvasight.muvyn.ui.theme.WhiteStatusIcons()
                Box(Modifier.fillMaxWidth().height(heroH)) {
                    val img = photo
                    if (img != null) Image(img, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) else Box(Modifier.matchParentSize().background(tint))
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(colorStops = arrayOf(0f to Color.Black.copy(alpha = .45f), .22f to Color.Transparent, .52f to Color.Transparent, .72f to tint.copy(alpha = .45f), .88f to Bg.copy(alpha = .85f), 1f to Bg))))
                    // Back and the menu belong to the photo: they scroll away with it
                    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = statusH + 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        val pill = Color.Black.copy(alpha = .45f)
                        RoundButton(onBack, true, 48.dp, pill) { Icon(Icons.Back, "Back", Modifier.size(22.dp)) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // only favourite artists keep a look of their own
                            if (starred && names != null) RoundButton({ nameSheet = true }, true, 48.dp, pill) { Icon(Icons.Edit, "Change name style", Modifier.size(22.dp)) }
                            Box {
                                RoundButton({ menu = true }, true, 48.dp, pill) { Icon(Icons.More, "More options", Modifier.size(22.dp)) }
                                PageMenu(menu, { menu = false }, link, actions, null)
                            }
                        }
                    }
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp)) {
                        com.volvasight.muvyn.ui.names.StyledName(
                            name, shown, shownLogo, Color.White, tint, 44.sp,
                            fallback = look?.style ?: com.volvasight.muvyn.data.NameStyle.CLASSIC,
                        )
                        if (pills.isNotEmpty()) LazyRow(
                            Modifier.padding(top = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(pills) { text -> StatPill(text) }
                        }
                    }
                }
            }
            item {
                val ready = songs.isNotEmpty()
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp),
                    Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
                ) {
                    RoundButton({ onShuffle(songs, name) }, ready, 52.dp, Glass, Color.White) { Icon(Icons.Shuffle, "Shuffle", Modifier.size(23.dp)) }
                    // the accent on obsidian: the page is always dark, so the brand colour never clashes with it
                    RoundButton({ onPlay(ordered, 0, name) }, ready, 76.dp, scheme.primary, scheme.onPrimary) { Icon(Icons.Play, "Play", Modifier.size(34.dp)) }
                    RoundButton(onStar, true, 52.dp, Glass, if (starred) scheme.primary else Color.White) {
                        Icon(if (starred) Icons.Star else Icons.StarOutline, if (starred) "Remove from your artists" else "Add to your artists", Modifier.size(23.dp))
                    }
                }
            }
            when {
                p == null && !failed -> item {
                    // laid out exactly like what is coming — the latest-release card, the real heading unseen,
                    // then the song grid, each with the same padding and width it will have — so the first
                    // song lands where its shape was and nothing jumps
                    LoadingShapes {
                        Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(108.dp).clip(RoundedCornerShape(26.dp)).background(Glass))
                        // the real heading, unseen, so its height is the heading's height by construction
                        Box(Modifier.clearAndSetSemantics {}.graphicsLayer { alpha = 0f }) { Heading("Top songs") }
                        repeat(2) { row ->
                            Row(
                                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = if (row == 0) 4.dp else 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                repeat(2) { col ->
                                    Box(
                                        Modifier.weight(1f).aspectRatio(.82f)
                                            .then(if (row == 0 && col == 0) Modifier.testTag("artist_loading_song") else Modifier)
                                            .clip(RoundedCornerShape(20.dp)).background(Glass),
                                    )
                                }
                            }
                        }
                    }
                }
                p == null -> item { ErrorRow(link.name, onRetry, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
                else -> {
                    // the newest release by year when the browse said so; the older source's first album otherwise,
                    // labelled as nothing more than an album
                    val latest = p.latestRelease ?: p.albums.firstOrNull()
                    latest?.let { a -> item { LatestCard(a, p.latestRelease != null, actions) } }
                    if (songs.isNotEmpty()) item { Heading("Top songs") }
                    val shownSongs = if (allSongs) ordered else ordered.take(ARTIST_SONGS)
                    itemsIndexed(shownSongs.chunked(2)) { row, pair ->
                        Row(
                            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = if (row == 0) 4.dp else 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            pair.forEachIndexed { col, s ->
                                val i = row * 2 + col
                                TopSongCard(
                                    s, p.songPlays[s.id], counts[s.id] ?: 0, { onPlay(ordered, i, name) }, { onMore(s) },
                                    Modifier.weight(1f).then(if (i == 0) Modifier.testTag("artist_first_song") else Modifier),
                                )
                            }
                            if (pair.size == 1) Box(Modifier.weight(1f))
                        }
                    }
                    if (shownSongs.size < ordered.size) item {
                        Text(
                            "Show all ${ordered.size} songs",
                            Modifier.fillMaxWidth().clickable { allSongs = true }.padding(horizontal = 20.dp, vertical = 14.dp),
                            style = MaterialTheme.typography.titleSmall, color = scheme.primary,
                        )
                    }
                    if (p.albums.isNotEmpty()) item { ReleaseShelf("Albums", p.albums, actions) }
                    if (p.singlesEps.isNotEmpty()) item { ReleaseShelf("Singles & EPs", p.singlesEps, actions) }
                    if (p.fansAlsoLike.isNotEmpty()) item { FansShelf(p.fansAlsoLike, actions) }
                    p.about?.takeIf { it.isNotBlank() }?.let { about -> item { AboutCard(about) } }
                    if (songs.isEmpty() && p.albums.isEmpty() && p.singlesEps.isEmpty()) item {
                        Text("Nothing to play here.", Modifier.padding(20.dp), style = MaterialTheme.typography.bodyLarge, color = Muted)
                    }
                }
            }
        }
    }
    if (nameSheet && names != null) com.volvasight.muvyn.ui.names.NameStyleSheet(
        name, "Artist", look ?: com.volvasight.muvyn.data.NameLook(), shown, shownLogo, names.ownLogo,
        if (names.hasKey) com.volvasight.muvyn.ui.names.OfficialChoice(names.official, names.looking) else null, tint,
        backdrop = {
            photo?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) } ?: Box(Modifier.matchParentSize().background(tint))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .7f)))))
        },
        onRename = null, onStyle = names.onStyle, onPickLogo = names.onPickLogo, onUseOwn = names.onUseOwn,
        onUseOfficial = names.onUseOfficial, onRemoveLogo = names.onRemoveLogo, onTint = names.onTint, onClose = { nameSheet = false }, titleNote = name,
    )
}

/** A favourite artist's name look and what changes it; [official] is the found official logo, null while looking or when there is none. */
class ArtistNameUi(
    val look: com.volvasight.muvyn.data.NameLook?, val ownLogo: java.io.File?, val official: java.io.File?, val hasKey: Boolean,
    val onStyle: (com.volvasight.muvyn.data.NameStyle) -> Unit, val onPickLogo: () -> Unit, val onUseOwn: () -> Unit, val onUseOfficial: () -> Unit,
    val onRemoveLogo: () -> Unit, val onTint: (Boolean) -> Unit,
    /** The official logo lookup hasn't answered yet. */
    val looking: Boolean = false,
)

@Composable
internal fun RoundButton(onClick: () -> Unit, enabled: Boolean, size: Dp, fill: Color, ink: Color = Color.White, icon: @Composable () -> Unit) {
    // the circle is the button itself, so the tap area is the circle and nothing around it is drawn
    Box(
        Modifier.size(size).clip(CircleShape).background(fill).clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        Alignment.Center,
    ) { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides if (enabled) ink else ink.copy(alpha = .4f)) { icon() } }
}

/** One stat on glass over the photo: "58.8M subscribers", "354M monthly listeners", "23.8B views". */
@Composable
private fun StatPill(text: String) {
    Row(
        Modifier.clip(CircleShape).background(Color.Black.copy(alpha = .42f)).border(1.dp, GlassBorder, CircleShape)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        Text(text, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun Heading(text: String) {
    Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 30.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 4.dp, height = 22.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
        Text(
            text, Modifier.padding(start = 10.dp), fontFamily = Bodoni, fontWeight = FontWeight.SemiBold,
            fontSize = 26.sp, letterSpacing = (-.26).sp, color = Color.White,
        )
    }
}

/** The latest release on glass; the plus does what Save as playlist does on an album page. */
@Composable
private fun LatestCard(a: PageLink, isLatest: Boolean, actions: PageActions) {
    val shape = RoundedCornerShape(26.dp)
    Row(
        // the height its loading shape has, whatever the words do, so the grid below never jumps
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(108.dp).clip(shape).background(Glass).border(1.dp, GlassBorder, shape)
            .clickable(onClickLabel = "Open album") { actions.open(a) }.padding(14.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Cover(a.url, a.thumbnailUrl, null, 80.dp, radius = 16.dp)
        Column(Modifier.weight(1f)) {
            if (isLatest) Text(
                "LATEST RELEASE", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary, letterSpacing = 1.2.sp,
            )
            Text(
                a.name, Modifier.padding(top = if (isLatest) 4.dp else 0.dp),
                style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(albumLine(a), Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodyMedium, color = Muted)
        }
        RoundButton({ actions.save(a, null) }, true, 44.dp, Glass, Color.White) { Icon(Icons.Plus, "Save as playlist", Modifier.size(22.dp)) }
    }
}

/**
 * A top song as a grid card: big cover, its play count (or length when the source gave one instead), your own plays
 * in the accent colour when it has any; the one playing has moving bars over its cover.
 */
@Composable
private fun TopSongCard(s: Song, plays: String?, yourPlays: Int, onClick: () -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val now = LocalNowPlaying.current
    val current = now != null && now.id == s.id
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.clip(shape).background(Glass).border(1.dp, GlassBorder, shape)
            .clickable(onClick = if (current) now!!.open else onClick).padding(10.dp),
    ) {
        Box {
            CoverArt(s.id, s.thumbnailUrl, s.localThumbPath, Modifier.fillMaxWidth().aspectRatio(1f), RoundedCornerShape(14.dp))
            if (current) Box(
                Modifier.matchParentSize().clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = .5f)),
                contentAlignment = Alignment.Center,
            ) { PlayingBars(now!!.playing) }
            Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                RoundButton(onMore, true, 34.dp, Color.Black.copy(alpha = .45f)) { Icon(Icons.More, "More options", Modifier.size(18.dp)) }
            }
        }
        Text(
            s.title, Modifier.padding(top = 10.dp),
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = if (current) scheme.primary else Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        val line = listOfNotNull(
            plays ?: s.durationSec.takeIf { it > 0 }?.let { clockText(it * 1000) },
            yourPlays.takeIf { it > 0 }?.let { "you: ${playsText(it)}" },
        ).joinToString(" · ")
        if (line.isNotEmpty()) Text(
            line, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodySmall,
            color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Albums, or Singles & EPs: one shelf of covers with the kind and year under each. */
@Composable
private fun ReleaseShelf(title: String, releases: List<PageLink>, actions: PageActions) {
    Heading(title)
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(releases) { a ->
            Column(Modifier.width(132.dp).clickable(onClickLabel = "Open album") { actions.open(a) }) {
                Cover(a.url, a.thumbnailUrl, null, 132.dp, radius = 16.dp)
                Text(
                    a.name, Modifier.padding(top = 9.dp),
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(albumLine(a), Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Similar artists as round portraits; tapping one opens that artist's page. */
@Composable
private fun FansShelf(fans: List<PageLink>, actions: PageActions) {
    Heading("Fans might also like")
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(fans) { a ->
            Column(
                Modifier.width(104.dp).clickable(onClickLabel = "Open artist") { actions.open(a) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Cover(a.url, a.thumbnailUrl, null, 96.dp, shape = CircleShape)
                Text(
                    a.name, Modifier.padding(top = 9.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                )
                if (a.by.isNotBlank()) Text(
                    a.by, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall,
                    color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** The artist's own description on glass, folded until tapped. */
@Composable
private fun AboutCard(about: String) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Heading("About")
    val shape = RoundedCornerShape(26.dp)
    Column(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(shape).background(Glass).border(1.dp, GlassBorder, shape)
            .clickable { open = !open }.padding(18.dp),
    ) {
        Text(
            about, style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = .88f),
            maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
        )
        Text(
            if (open) "Show less" else "Read more", Modifier.padding(top = 10.dp),
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        )
    }
}
