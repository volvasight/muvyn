package com.volvasight.muvyn.ui.nowplaying

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.abs

/*
 * Poster layout and the muted music video, after Sonora (GPL-3.0,
 * github.com/kenzojulian111/Sanora-Music-Player): the video is fetched beside the audio so asking for it
 * can never delay the song, one muted ExoPlayer is rehomed between the artwork box and the blurred
 * background, and it seeks only when it has drifted more than two seconds from the song. The code here
 * is MUVYN's own; see licenses/Sonora-NOTICE.txt.
 */

/** How far the muted video may drift from the song before it is seeked back, as in Sonora. */
internal const val VIDEO_SYNC_MS = 2_000L

/** True when the video has drifted far enough from the song to be worth a seek. */
internal fun videoNeedsSeek(videoMs: Long, songMs: Long): Boolean = abs(videoMs - songMs) > VIDEO_SYNC_MS

/** The poster hero's share of the screen height, as in Sonora's curved poster. */
internal const val POSTER_HERO_SHARE = .61f

/**
 * The poster hero's height in dp: [POSTER_HERO_SHARE] of the screen, but never so tall that the controls
 * below (whose size and place are MUVYN's own) would be pushed off the bottom.
 */
internal fun posterHeroDp(screenDp: Float, bodyDp: Float): Float =
    minOf(screenDp * POSTER_HERO_SHARE, (screenDp - bodyDp).coerceAtLeast(0f))

/** The layout switch's touch area, the same in every layout. */
internal const val LAYOUT_SWITCH_SIZE_DP = 48f

/** How far the layout switch sits from the right edge, the same in every layout. */
internal const val LAYOUT_SWITCH_END_DP = 16f

/** Cover and Vinyl: how far the layout switch sits above the artwork box's bottom edge. */
internal const val LAYOUT_SWITCH_BOTTOM_DP = 12f

/**
 * Poster: how far below the status bar the layout switch sits — under the 48 dp header with 8 dp
 * of air. The poster's hero can run taller than the cover height the title row is placed from, so
 * the artwork box's bottom-right corner lands on the title row's ⋯ (and right under the Video
 * pill); the top-right corner under the header is clear of both, and of the lyric preview below.
 */
internal const val POSTER_LAYOUT_SWITCH_TOP_DP = 56f

/** Poster with the speed/sleep pills showing under the header: the switch drops below that row too. */
internal const val POSTER_LAYOUT_SWITCH_TOP_WITH_PILLS_DP = 94f

/** Where the layout switch's touch area lands, in dp from the screen's top-left. */
internal data class LayoutSwitchBoundsDp(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * The layout switch's bounds on a [widthDp]-wide screen whose artwork box is [heroDp] tall.
 * Cover and Vinyl keep it in the artwork box's bottom-right corner, which sits a clear 32 dp
 * above the title row's ⋯ there; Poster puts it top-right under the header instead (see
 * [POSTER_LAYOUT_SWITCH_TOP_DP]), below the speed/sleep pill row when [headerPills] show.
 */
internal fun layoutSwitchBoundsDp(poster: Boolean, headerPills: Boolean, widthDp: Float, heroDp: Float, statusBarDp: Float): LayoutSwitchBoundsDp {
    val right = widthDp - LAYOUT_SWITCH_END_DP
    val top = if (poster) statusBarDp + if (headerPills) POSTER_LAYOUT_SWITCH_TOP_WITH_PILLS_DP else POSTER_LAYOUT_SWITCH_TOP_DP
        else heroDp - LAYOUT_SWITCH_BOTTOM_DP - LAYOUT_SWITCH_SIZE_DP
    return LayoutSwitchBoundsDp(right - LAYOUT_SWITCH_SIZE_DP, top, right, top + LAYOUT_SWITCH_SIZE_DP)
}

/**
 * The muted video itself, centre-cropped to fill its box like a cover. A TextureView, so the blurred
 * background behind the vinyl can blur the frames too. The player is owned by the caller and rehomed
 * between boxes; this only attaches and detaches the surface.
 */
@Composable
internal fun VideoSurface(player: ExoPlayer, modifier: Modifier = Modifier) {
    var attached by remember { mutableStateOf<TextureView?>(null) }
    DisposableEffect(player) {
        onDispose {
            attached?.let { player.clearVideoTextureView(it) }
            attached = null
        }
    }
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).also { tv ->
                fun crop() {
                    val vw = player.videoSize.width
                    val vh = player.videoSize.height
                    if (vw <= 0 || vh <= 0 || tv.width <= 0 || tv.height <= 0) return
                    val scale = maxOf(tv.width.toFloat() / vw, tv.height.toFloat() / vh)
                    val m = Matrix()
                    m.setScale(scale * vw / tv.width, scale * vh / tv.height, tv.width / 2f, tv.height / 2f)
                    tv.setTransform(m)
                }
                tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        player.setVideoTextureView(tv); attached = tv; crop()
                    }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = crop()
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        if (attached === tv) { player.clearVideoTextureView(tv); attached = null }
                        return true
                    }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
                player.addListener(object : Player.Listener {
                    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) = crop()
                })
            }
        },
        modifier = modifier,
    )
}

/** The Video/Thumbnail switch on the artwork, as in Sonora: shown only when the song has a video. */
@Composable
internal fun VideoModePill(videoMode: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = .5f))
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { contentDescription = if (videoMode) "Video on. Tap to show thumbnail" else "Thumbnail on. Tap to show video" }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(if (videoMode) "Video" else "Thumbnail", style = MaterialTheme.typography.labelSmall, color = Color.White)
    }
}
