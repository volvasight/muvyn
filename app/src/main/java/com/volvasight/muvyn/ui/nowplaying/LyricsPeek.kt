package com.volvasight.muvyn.ui.nowplaying

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.Lyrics
import com.volvasight.muvyn.data.indexAt
import com.volvasight.muvyn.ui.Icons

/** The line the peek shows: the one being sung (the first one before it starts), or a plain song's first line; null without lyrics. */
internal fun peekLine(lyrics: Lyrics?, at: Long): String? = when (lyrics) {
    is Lyrics.Timed -> lyrics.lines.takeIf { it.isNotEmpty() }?.let { it[it.indexAt(at).coerceAtLeast(0)].text.ifBlank { "♪" } }
    is Lyrics.Plain -> lyrics.lines.firstOrNull { it.isNotBlank() }
    null -> null
}

/**
 * The lyrics translation toggle, sitting in the lyrics part of every layout (the peek on Cover
 * and Vinyl, beside the poster's words, the lyrics page's header) so it never needs a trip to
 * Settings. It writes the same setting Settings shows — on by default — so the two never disagree.
 */
@Composable
internal fun TranslateButton(on: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 48.dp, plain: Boolean = false) {
    Box(
        // plain sideways: no background behind it, like the lyrics/queue/speaker glyphs
        modifier.size(size).clip(RoundedCornerShape(14.dp)).let { if (on && !plain) it.background(Dim) else it }
            .clickable(role = Role.Button, onClick = { onToggle(!on) })
            .semantics { contentDescription = "Translate lyrics"; selected = on },
        Alignment.Center,
    ) {
        Icon(
            Icons.Translate, null, Modifier.size(if (size < 48.dp) 20.dp else 22.dp),
            tint = if (on) MaterialTheme.colorScheme.primary else Faint.copy(alpha = .55f),
        )
    }
}

/**
 * Under the title: a note, the line being sung, the translate toggle and ">". Tapping the line
 * opens lyrics mode. The row keeps its height with no lyrics too, so the controls don't move
 * between songs or while lyrics load.
 */
@Composable
internal fun LyricsPeek(
    lyrics: LyricsUi, sung: () -> Long, onShowAll: () -> Unit, onRetry: () -> Unit = {},
    modifier: Modifier = Modifier, big: Boolean = false,
    translate: Boolean = true, onTranslate: (Boolean) -> Unit = {},
) {
    val ready = (lyrics as? LyricsUi.Ready)?.lyrics
    // changes only when the sung line does, so the position ticks stop here
    val line by remember(ready, sung) { derivedStateOf { peekLine(ready, sung()) } }
    // the poster layout's preview: the sung line large under the hero, two lines tall, same tap to open
    val base = modifier.fillMaxWidth().heightIn(min = if (big) 72.dp else 48.dp).testTag("lyrics peek")
    Row(base, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            when {
                line != null -> Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClickLabel = "Show all lyrics", onClick = onShowAll)
                        // one stop for a screen reader, reading the line being sung; the rest isn't read out as it changes
                        .clearAndSetSemantics { role = Role.Button; contentDescription = "Show all lyrics. $line"; onClick("Show all lyrics") { onShowAll(); true } },
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                ) {
                    Icon(Icons.Note, null, Modifier.size(20.dp), tint = Faint)
                    Crossfade(line, Modifier.weight(1f), animationSpec = tween(150), label = "lyric peek") { t ->
                        Text(
                            t.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = if (big) 24.sp else 16.sp, lineHeight = if (big) 30.sp else 22.sp, fontWeight = FontWeight.Bold,
                            ),
                            maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // no line to show: a quiet row of the same shape, so there is no hole under the title
                lyrics == LyricsUi.Loading -> QuietPeek(Modifier.fillMaxWidth(), "Looking for lyrics…")
                lyrics == LyricsUi.Failed -> QuietPeek(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Try again", onClick = onRetry),
                    "Couldn't load lyrics · Try again",
                )
                else -> QuietPeek(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = "Show all lyrics", onClick = onShowAll),
                    "Lyrics",
                )
            }
        }
        TranslateButton(translate, onTranslate)
        if (lyrics != LyricsUi.Loading) Icon(Icons.Chevron, null, Modifier.size(18.dp), tint = Faint)
    }
}

@Composable
private fun QuietPeek(modifier: Modifier, text: String) {
    Row(modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(Icons.Note, null, Modifier.size(20.dp), tint = Faint)
        Text(text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold), color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
