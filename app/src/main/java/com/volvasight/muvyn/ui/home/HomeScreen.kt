package com.volvasight.muvyn.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volvasight.muvyn.data.db.PlaylistWithCounts
import com.volvasight.muvyn.data.hourKind
import com.volvasight.muvyn.data.TimeMix
import com.volvasight.muvyn.data.pickTimeMixes
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.db.toEntity
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.PlayerUiState
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.components.CoverArt
import com.volvasight.muvyn.ui.components.CoverMosaic
import com.volvasight.muvyn.ui.components.ErrorRow
import com.volvasight.muvyn.ui.components.CardRowShape
import com.volvasight.muvyn.ui.components.FADE_MS
import com.volvasight.muvyn.ui.components.fadeIn
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.volvasight.muvyn.ui.components.LoadingBox
import com.volvasight.muvyn.ui.components.LoadingRow
import com.volvasight.muvyn.ui.components.LoadingShapes
import com.volvasight.muvyn.ui.components.PlaylistTile
import com.volvasight.muvyn.ui.components.SectionTitle
import com.volvasight.muvyn.ui.components.SongRow
import com.volvasight.muvyn.ui.splashTarget
import java.time.LocalTime

@Composable
fun HomeScreen(
    vm: HomeViewModel, onMore: (Song) -> Unit, bottomInset: Dp,
    modifier: Modifier = Modifier, onOpenSettings: () -> Unit = {},
    /** The year of the Muvyn Wrapped story that is ready, shown as a small button beside Settings; null for none. */
    recapYear: Int? = null, onRecap: () -> Unit = {},
    listening: @Composable () -> Unit = {}, top: @Composable () -> Unit = {},
    artists: ArtistsHome = ArtistsHome(), onOpenArtist: (com.volvasight.muvyn.data.PickedArtist) -> Unit = {}, onPickArtists: () -> Unit = {},
    player: PlayerUiState = PlayerUiState(), onToggle: () -> Unit = {}, onPause: () -> Unit = {}, onOpenPlayer: () -> Unit = {},
    playlists: List<PlaylistWithCounts> = emptyList(), libraryRead: Boolean = true, covers: Map<Long, List<SongEntity>> = emptyMap(),
    onOpenPlaylist: (Long) -> Unit = {}, onPlayPlaylist: (PlaylistWithCounts) -> Unit = {},
    onSearch: () -> Unit = {}, onImport: () -> Unit = {}, onMood: (Mood) -> Unit = {},
    onForYouMore: (Song) -> Unit = onMore,
    /** Opens an album/artist page (a new release from a starred artist). */
    onOpenPage: (com.volvasight.muvyn.data.source.PageLink) -> Unit = {},
    /** The name typed on the first-launch name page, for the greeting; empty when none was given. */
    name: String = "",
) {
    val recent by vm.recentOrNull.collectAsStateWithLifecycle()
    val forYou by vm.forYou.collectAsStateWithLifecycle()
    val shelves by vm.shelves.collectAsStateWithLifecycle()
    // Home is on screen: For you may rebuild, and holds a new list back once its row has been touched
    DisposableEffect(vm) { vm.homeVisible(true); onDispose { vm.homeVisible(false) } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.homeVisible(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.homeVisible(false) }
    val saved by vm.savedIds.collectAsStateWithLifecycle()
    val savedRead by vm.savedRead.collectAsStateWithLifecycle()
    val most by vm.mostPlayed.collectAsStateWithLifecycle()
    val mixes by vm.timeMixes.collectAsStateWithLifecycle()
    HomeContent(
        recent = recent.orEmpty(), loading = recent == null || !savedRead || !libraryRead, savedIds = saved, mostPlayed = most.orEmpty(), mostRead = most != null, timeMixes = pickTimeMixes(mixes, LocalTime.now().hour),
        onPlay = vm::play, onMore = onMore, modifier = modifier, bottomInset = bottomInset,
        onOpenSettings = onOpenSettings, recapYear = recapYear, onRecap = onRecap, listening = listening, top = top,
        artists = artists, onOpenArtist = onOpenArtist, onPickArtists = onPickArtists,
        player = player, onToggle = onToggle, onPause = onPause, onOpenPlayer = onOpenPlayer, playlists = playlists, covers = covers,
        onOpenPlaylist = onOpenPlaylist, onPlayPlaylist = onPlayPlaylist, onSearch = onSearch, onImport = onImport, onMood = onMood,
        forYou = forYou, onForYouMore = onForYouMore, onForYouTouched = vm::forYouTouched, name = name,
        shelves = shelves, onOpenPage = onOpenPage,
    )
}

@Composable
fun HomeContent(
    recent: List<SongEntity>, savedIds: Set<String>,
    onPlay: (List<Song>, Int, String) -> Unit, onMore: (Song) -> Unit,
    modifier: Modifier = Modifier, bottomInset: Dp = 0.dp,
    mostPlayed: List<SongEntity> = emptyList(), mostRead: Boolean = true, onOpenSettings: () -> Unit = {}, recapYear: Int? = null, onRecap: () -> Unit = {},
    /** The history, saved songs or playlists aren't read yet, so nothing can be said about this person. */
    loading: Boolean = false,
    /** Shown under the greeting: the update card when there is one. */
    top: @Composable () -> Unit = {},
    /** Shown under the hero: the ways into Your rotation and Radio. */
    listening: @Composable () -> Unit = {},
    /** The artists picked on first launch, and their songs. */
    artists: ArtistsHome = ArtistsHome(), onOpenArtist: (com.volvasight.muvyn.data.PickedArtist) -> Unit = {}, onPickArtists: () -> Unit = {},
    player: PlayerUiState = PlayerUiState(), onToggle: () -> Unit = {}, onPause: () -> Unit = {}, onOpenPlayer: () -> Unit = {},
    playlists: List<PlaylistWithCounts> = emptyList(), covers: Map<Long, List<SongEntity>> = emptyMap(),
    onOpenPlaylist: (Long) -> Unit = {}, onPlayPlaylist: (PlaylistWithCounts) -> Unit = {},
    onSearch: () -> Unit = {}, onImport: () -> Unit = {}, onMood: (Mood) -> Unit = {},
    /** Mixes of the songs most played at a time of day, already picked for the hour. */
    timeMixes: List<TimeMix> = emptyList(),
    /** The name typed on the first-launch name page, for the greeting; empty when none was given. */
    name: String = "",
    /** For you: null while it's read for the first time, empty when there is none. */
    forYou: List<Song>? = emptyList(), onForYouMore: (Song) -> Unit = onMore, onForYouTouched: () -> Unit = {},
    /** The browse shelves: because you listened, new from your artists, trending. An empty row simply isn't there. */
    shelves: com.volvasight.muvyn.data.HomeShelvesState = com.volvasight.muvyn.data.HomeShelvesState(),
    onOpenPage: (com.volvasight.muvyn.data.source.PageLink) -> Unit = {},
) {
    val songs = recent.map { it.toSong() }
    // a song that has run to its end is back to being the last one played
    val inPlayer = player.current?.takeUnless { player.ended }
    val heroSong = inPlayer ?: songs.firstOrNull()
    // nothing played yet: the newest playlist with songs takes the hero, and leaves the row below
    val heroList = if (heroSong == null) playlists.filter { it.songCount > 0 }.maxByOrNull { it.id } else null
    val otherSongs = recent.withIndex().filter { it.value.id != heroSong?.id }
    val otherLists = playlists.filter { it.id != heroList?.id }.sortedByDescending { it.id }
    // shapes were up and the real shelves are replacing them: the rows fade in once, then nothing animates
    val shapes = loading || artists.loading || !mostRead
    var hadShapes by remember { mutableStateOf(false) }
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(shapes) { if (shapes) hadShapes = true else { delay(FADE_MS + 100L); settled = true } }
    val fade = hadShapes && !settled
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomInset + 20.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Greeting(name, Modifier.weight(1f).splashTarget("greeting"))
                recapYear?.let { com.volvasight.muvyn.ui.muvynwrapped.RecapYearButton(it, onRecap) }
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface).clickable(onClickLabel = "Settings", onClick = onOpenSettings),
                    Alignment.Center,
                ) { Icon(Icons.Settings, "Settings", Modifier.size(22.dp)) }
            }
        }
        item { top() }
        when {
            heroSong != null -> item {
                val status = when {
                    inPlayer == null -> HeroStatus.LAST_PLAYED
                    player.isPlaying -> HeroStatus.ACTIVE
                    player.failed -> HeroStatus.FAILED
                    player.wantsPlay && player.buffering -> HeroStatus.ACTIVE
                    else -> HeroStatus.PAUSED
                }
                val again = { onPlay(songs, 0, "Recently played") }
                SongHero(heroSong, status, if (inPlayer == null) again else onOpenPlayer, when (status) {
                    HeroStatus.LAST_PLAYED -> again
                    HeroStatus.ACTIVE -> onPause
                    else -> onToggle
                })
            }
            loading -> item { HeroShape() }
            heroList != null -> item {
                Hero(
                    heroList.name, "${heroList.songCount} ${if (heroList.songCount == 1) "song" else "songs"}",
                    { CoverMosaic(covers[heroList.id].orEmpty(), Modifier.fillMaxSize(), custom = com.volvasight.muvyn.ui.components.playlistCoverPath(heroList)) },
                    "Your playlist", Icons.Play, "Play", "Open playlist", { onOpenPlaylist(heroList.id) }, { onPlayPlaylist(heroList) },
                )
            }
            artists.songs.isNotEmpty() -> item {
                val list = artists.songs
                val play = { onPlay(list, 0, "From your artists") }
                val who = list.map { it.artist }.distinct().size
                Hero(
                    "Songs from your artists", "${list.size} ${if (list.size == 1) "song" else "songs"}, $who ${if (who == 1) "artist" else "artists"}",
                    { CoverMosaic(remember(list) { list.take(4).map { it.toEntity() } }, Modifier.fillMaxSize()) },
                    "Start here", Icons.Play, "Play", "Play", play, play,
                )
            }
            artists.loading -> item { HeroShape() }
            artists.artists.isEmpty() -> item { StartCard(onSearch, onImport, onPickArtists) }
        }
        // reads not finished: each shelf is a shape of its real size in its real place, and goes if its read comes back empty
        if (loading) {
            item { CardRowShape(140.dp, 9.dp, title = "Recently played", splashKey = "card") }
            if (forYou == null) item { CardRowShape(140.dp, 9.dp, title = "For you") }
            item { CardRowShape(132.dp, 8.dp, title = "Your playlists") }
            artistItems(artists, onOpenArtist, { list, i -> onPlay(list, i, "From your artists") }, onPickArtists)
            mostPlayedShape()
            item { LoadingShapes { SectionTitle("Keep listening"); LoadingBox(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(86.dp), RoundedCornerShape(20.dp)) } }
            // the moods depend on how much was played, so they wait for the read
            return@LazyColumn
        }
        item { listening() }
        if (otherSongs.isNotEmpty()) {
            item { SectionTitle("Recently played") }
            item {
                LazyRow(Modifier.fadeIn(fade), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(otherSongs, key = { _, it -> it.value.id }) { at, (i, s) ->
                        RecentCard(s, { onPlay(songs, i, "Recently played") }, { onMore(songs[i]) }, if (at < 3) "card$at" else null)
                    }
                }
            }
        }
        if (forYou == null) item { CardRowShape(140.dp, 9.dp, title = "For you") }
        else if (forYou.isNotEmpty()) {
            item { SectionTitle("For you") }
            item {
                val row = rememberLazyListState()
                LaunchedEffect(row) { snapshotFlow { row.isScrollInProgress }.collect { if (it) onForYouTouched() } }
                LazyRow(Modifier.fadeIn(fade), state = row, contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(forYou, key = { _, s -> "fy-" + s.id }) { i, s ->
                        RecentCard(s.toEntity(), { onForYouTouched(); onPlay(forYou, i, "Recommendation") }, { onForYouTouched(); onForYouMore(s) })
                    }
                }
            }
        }
        // the browse shelves: no shapes and no errors — a shelf that has nothing to say isn't there
        if (shelves.because.isNotEmpty() && shelves.becauseArtist.isNotBlank()) {
            val title = "Because you listened to ${shelves.becauseArtist}"
            item { SectionTitle(title) }
            item {
                LazyRow(Modifier.fadeIn(fade), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(shelves.because, key = { _, s -> "because-" + s.id }) { i, s ->
                        RecentCard(s.toEntity(), { onPlay(shelves.because, i, title) }, { onMore(s) })
                    }
                }
            }
        }
        if (shelves.releases.isNotEmpty()) {
            item { SectionTitle("New from your artists") }
            item {
                LazyRow(Modifier.fadeIn(fade), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(shelves.releases, key = { it.url }) { a -> ReleaseCard(a) { onOpenPage(a) } }
                }
            }
        }
        if (shelves.trending.isNotEmpty()) {
            item { SectionTitle("Trending in Indonesia") }
            item {
                LazyRow(Modifier.fadeIn(fade), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(shelves.trending, key = { _, s -> "trending-" + s.id }) { i, s ->
                        RecentCard(s.toEntity(), { onPlay(shelves.trending, i, "Trending in Indonesia") }, { onMore(s) })
                    }
                }
            }
        }
        if (otherLists.isNotEmpty()) {
            item { SectionTitle("Your playlists") }
            item {
                LazyRow(Modifier.fadeIn(fade), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(otherLists, key = { it.id }) { p -> PlaylistTile(p, covers[p.id].orEmpty(), { onOpenPlaylist(p.id) }, Modifier.width(132.dp), large = false) }
                }
            }
        }
        artistItems(artists, onOpenArtist, { list, i -> onPlay(list, i, "From your artists") }, onPickArtists, fade)
        // the start card already offers this when no artists are picked
        if (recent.isEmpty() && playlists.isEmpty() && artists.artists.isNotEmpty()) item {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)) {
                ImportWay(onImport)
            }
        }
        if (!mostRead) mostPlayedShape()
        // five or nothing: a top list of two isn't a top list yet
        else if (mostPlayed.size >= 5) {
            item { SectionTitle("Most played") }
            val top = mostPlayed.map { it.toSong() }
            itemsIndexed(top, key = { _, s -> "most-" + s.id }) { i, s ->
                Row(Modifier.fadeIn(fade).padding(start = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", Modifier.width(22.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SongRow(s, s.id in savedIds, { onPlay(top, i, "Most played") }, { onMore(s) }, Modifier.padding(start = 6.dp, end = 8.dp), localCover = mostPlayed[i].thumbPath)
                }
            }
        }
        if (songs.isNotEmpty() || timeMixes.isNotEmpty()) item { SectionTitle("Keep listening") }
        if (songs.isNotEmpty()) item {
            val s = recent[0]
            // one song queued alone: when it ends, the player adds similar songs, so this plays as a mix
            MixCard({ CoverArt(s.id, s.thumbnailUrl, s.thumbPath, it, RoundedCornerShape(10.dp)) }, "Mix from ${s.title}", "Plays it, then similar songs", Modifier.fadeIn(fade)) {
                onPlay(listOf(songs[0]), 0, "Mix from ${songs[0].title}")
            }
        }
        items(timeMixes, key = { "time-" + it.kind }) { m ->
            MixCard({ CoverMosaic(m.songs.take(4), it.clip(RoundedCornerShape(10.dp)), large = false) }, m.title, m.line, Modifier.fadeIn(fade).padding(top = 10.dp)) {
                onPlay(m.songs.map { it.toSong() }, 0, m.title)
            }
        }
        // built into the app, so they cost nothing until tapped; once there's history, Search has them
        if (recent.size < MOODS_UNTIL_PLAYED) {
            item { MoodsTitle(onSearch) }
            moodTiles(MOODS.take(if (recent.isEmpty() && artists.songs.isEmpty()) 6 else 4), onMood)
        }
    }
}

private fun LazyListScope.mostPlayedShape() {
    item { LoadingShapes { SectionTitle("Most played"); repeat(5) { LoadingRow(Modifier.padding(start = 48.dp, end = 20.dp)) } } }
}

/** Past this many songs in the history, Home has enough of your own to show. */
private const val MOODS_UNTIL_PLAYED = 5

/**
 * "Good night Abah." for [hour] and the [name] the listener typed on the first-launch name page (never a fixed
 * name): only the name wears [accent], the listener's chosen accent colour, and the rest of the greeting stays
 * in the ordinary text colour. With no name it is "Good night." with the full stop in [accent], as before.
 * The splash writes the same words.
 */
fun greetingText(hour: Int, accent: Color, name: String = "") = buildAnnotatedString {
    val part = hourKind(hour).lowercase()
    val shown = com.volvasight.muvyn.data.cleanName(name)
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    append("Good $part")
    if (shown.isEmpty()) withStyle(SpanStyle(color = accent)) { append(".") }
    else {
        append(" ")
        withStyle(SpanStyle(color = accent)) { append(shown) }
        append(".")
    }
}

@Composable
private fun Greeting(name: String, modifier: Modifier = Modifier) {
    Text(greetingText(LocalTime.now().hour, MaterialTheme.colorScheme.primary, name), modifier, style = MaterialTheme.typography.displaySmall)
}

/** [ACTIVE] is playing, or loading with the intent to play: either way the button must be able to stop it. */
private enum class HeroStatus { ACTIVE, PAUSED, FAILED, LAST_PLAYED }

/** A song as the hero. The button and the picture say what the player is doing; a failed song says so in place of the artist. */
@Composable
private fun SongHero(s: Song, status: HeroStatus, onOpen: () -> Unit, onControl: () -> Unit) {
    val active = status == HeroStatus.ACTIVE
    Hero(
        s.title, if (status == HeroStatus.FAILED) "Couldn't play" else s.artist,
        {
            CoverArt(s.id, s.thumbnailUrl, s.localThumbPath, Modifier.fillMaxSize().then(if (status == HeroStatus.PAUSED) Modifier.greyed() else Modifier), wide = true)
            if (status == HeroStatus.PAUSED) Box(Modifier.fillMaxSize().background(Color(0x47000000)))
        },
        "Last played",
        if (active) Icons.Pause else Icons.Play,
        when (status) { HeroStatus.LAST_PLAYED -> "Play again"; HeroStatus.FAILED -> "Try again"; HeroStatus.PAUSED -> "Play"; else -> "Pause" },
        if (status == HeroStatus.LAST_PLAYED) "Play again" else "Open Now playing",
        onOpen, onControl, accent = active, subtitleAbove = true,
    )
}

/** The picture goes grey, so a paused song looks switched off at a glance. Drawn once; nothing here moves. */
private fun Modifier.greyed() = drawWithCache {
    val paint = Paint().apply { colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(.45f) }) }
    onDrawWithContent { drawIntoCanvas { it.saveLayer(size.toRect(), paint); drawContent(); it.restore() } }
}

/**
 * Home B, Kyra's pick: the hero cover full-width with the Poster curve sweeping its lower
 * edge and the lime curve line riding that edge, artist above the title below the curve, and the
 * round play button overlapping the curve's end. Grows with very large text.
 */
@Composable
private fun Hero(
    title: String, subtitle: String, art: @Composable () -> Unit, tag: String,
    controlIcon: ImageVector, controlLabel: String, openLabel: String, onOpen: () -> Unit, onControl: () -> Unit, accent: Boolean = false, subtitleAbove: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp).fillMaxWidth().splashTarget("hero")) {
        Box(Modifier.fillMaxWidth().height(248.dp).clip(PosterHeroShape).clickable(onClickLabel = openLabel, onClick = onOpen)) {
            Box(Modifier.matchParentSize()) { art() }
            // always dark at the top, in both themes: the tag sits on a picture
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(0f to Color(0x6108090C), .34f to Color(0x1408090C), .72f to Color(0x5908090C), 1f to Color(0x8C08090C)),
                ),
            )
            Text(
                tag.uppercase(), Modifier.padding(start = 16.dp, top = 16.dp),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp),
                color = Color.White,
            )
            // the lime line riding the Poster curve along the hero's lower edge
            Canvas(Modifier.matchParentSize()) {
                val path = Path().apply {
                    moveTo(0f, posterCurveY(0f, size))
                    for (step in 1..48) {
                        val x = size.width * step / 48f
                        lineTo(x, posterCurveY(x, size))
                    }
                }
                drawPath(path, scheme.primary, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                val dotX = size.width * .62f
                drawCircle(scheme.primary, 5.dp.toPx(), Offset(dotX, posterCurveY(dotX, size)))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClickLabel = openLabel, onClick = onOpen)) {
                // Kyra: on the song hero the artist sits above the title, same size and colour
                if (subtitleAbove && subtitle.isNotBlank()) Text(subtitle, Modifier.padding(bottom = 2.dp), style = MaterialTheme.typography.titleMedium, color = scheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(title, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!subtitleAbove && subtitle.isNotBlank()) Text(subtitle, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.titleMedium, color = scheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.size(62.dp).clip(CircleShape).background(scheme.primary)
                    .clickable(onClickLabel = controlLabel, role = Role.Button, onClick = onControl),
                Alignment.Center,
            ) { Icon(controlIcon, controlLabel, Modifier.size(30.dp), tint = scheme.onPrimary) }
        }
    }
}

/** The Poster curve across the hero: high at the left, sweeping down flat to the right. */
private fun posterCurveY(x: Float, size: Size): Float {
    val t = (x / size.width).coerceIn(0f, 1f)
    return size.height * (.64f + .32f * t * t * (3f - 2f * t))
}

/** The hero cover clipped by the Poster curve at its lower edge, rounded at the top. */
private val PosterHeroShape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { 22.dp.toPx() }
        val path = Path().apply {
            moveTo(0f, r)
            quadraticBezierTo(0f, 0f, r, 0f)
            lineTo(size.width - r, 0f)
            quadraticBezierTo(size.width, 0f, size.width, r)
            lineTo(size.width, posterCurveY(size.width, size))
            for (step in 47 downTo 0) {
                val x = size.width * step / 48f
                lineTo(x, posterCurveY(x, size))
            }
            close()
        }
        return Outline.Generic(path)
    }
}

@Composable
private fun HeroShape() {
    LoadingShapes { LoadingBox(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp).fillMaxWidth().height(330.dp).splashTarget("hero"), RoundedCornerShape(22.dp)) }
}

/** Nothing played, no artists, no playlists: says so, and what to do. */
@Composable
private fun StartCard(onSearch: () -> Unit, onImport: () -> Unit, onPickArtists: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp).fillMaxWidth().splashTarget("hero").clip(RoundedCornerShape(22.dp)).background(scheme.surface)) {
        Text("Nothing played yet", Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 2.dp), style = MaterialTheme.typography.headlineSmall)
        Text("What you play shows up here.", Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        HorizontalDivider(color = scheme.outlineVariant)
        Way(Icons.Search, "Search for a song", "Any song, artist or album", onSearch)
        HorizontalDivider(color = scheme.outlineVariant)
        ImportWay(onImport)
        HorizontalDivider(color = scheme.outlineVariant)
        Way(Icons.List, "Pick your artists", "Choose artists for Home", onPickArtists)
    }
}

@Composable
private fun ImportWay(onImport: () -> Unit) = Way(Icons.Link, "Import a Spotify playlist", "Public link", onImport)

@Composable
private fun Way(icon: ImageVector, title: String, line: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(onClick = onClick).padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(scheme.primary.copy(alpha = .16f)), Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = scheme.primary)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(line, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Icon(Icons.Chevron, null, tint = scheme.onSurfaceVariant)
    }
}

@Composable
private fun MoodsTitle(onSeeAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Moods and genres", Modifier.weight(1f).padding(top = 12.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineSmall)
        Text(
            "See all", Modifier.clip(CircleShape).clickable(onClick = onSeeAll, role = Role.Button).padding(horizontal = 12.dp, vertical = 12.dp),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentCard(s: SongEntity, onPlay: () -> Unit, onMore: () -> Unit, splashKey: String? = null) {
    Column(Modifier.width(140.dp).combinedClickable(onClickLabel = "Play", onLongClickLabel = "More options", onLongClick = onMore, onClick = onPlay)) {
        Box {
            CoverArt(s.id, s.thumbnailUrl, s.thumbPath, Modifier.size(140.dp).splashTarget(splashKey), RoundedCornerShape(14.dp), shelf = true)
            Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(34.dp).clip(CircleShape).background(Color(0xB80C0D10)), Alignment.Center) {
                Icon(Icons.Play, null, Modifier.size(18.dp), tint = Color.White)
            }
        }
        Text(s.title, Modifier.padding(top = 9.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(s.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A starred artist's newest release; tapping it opens the album page, as on the artist page. */
@Composable
private fun ReleaseCard(a: com.volvasight.muvyn.data.source.PageLink, onOpen: () -> Unit) {
    Column(Modifier.width(140.dp).clickable(onClickLabel = "Open album", onClick = onOpen)) {
        CoverArt(a.url, a.thumbnailUrl, null, Modifier.size(140.dp), RoundedCornerShape(14.dp), shelf = true)
        Text(a.name, Modifier.padding(top = 9.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            listOf(a.by, albumLine(a)).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MixCard(art: @Composable (Modifier) -> Unit, title: String, line: String, modifier: Modifier, onPlay: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        // grows with very large text instead of cutting the words off
        modifier.padding(horizontal = 20.dp).fillMaxWidth().heightIn(min = 86.dp).clip(RoundedCornerShape(20.dp))
            .background(Brush.horizontalGradient(listOf(scheme.primary.copy(alpha = .22f), scheme.surface), endX = 900f))
            .background(scheme.surface.copy(alpha = .35f))
            .clickable(onClickLabel = "Play mix", onClick = onPlay)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        art(Modifier.size(54.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Box(Modifier.size(44.dp).clip(CircleShape).background(scheme.primary), Alignment.Center) {
            Icon(Icons.Mix, null, Modifier.size(22.dp), tint = scheme.onPrimary)
        }
    }
}

