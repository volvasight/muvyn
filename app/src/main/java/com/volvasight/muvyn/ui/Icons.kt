package com.volvasight.muvyn.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private fun line(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
    addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 2.2f,
    strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round, strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
).build()

private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
    pathData = absoluteMovesAfterClose(addPathNodes(path)), fill = SolidColor(Color.Black),
).build()

/**
 * Before Android 12 a relative move ("m") right after a closed shape starts from the wrong point, so a second shape in
 * the same icon landed off to the side (Pause drew one bar and a stray square, Next lost its bar). Every such move is
 * turned into an absolute one, which every Android version draws the same.
 */
private fun absoluteMovesAfterClose(nodes: List<PathNode>): List<PathNode> {
    var x = 0f; var y = 0f; var startX = 0f; var startY = 0f; var closed = false
    return nodes.map { n ->
        val node = if (closed && n is PathNode.RelativeMoveTo) PathNode.MoveTo(startX + n.dx, startY + n.dy) else n
        closed = node is PathNode.Close
        when (node) {
            is PathNode.MoveTo -> { x = node.x; y = node.y; startX = x; startY = y }
            is PathNode.RelativeMoveTo -> { x += node.dx; y += node.dy; startX = x; startY = y }
            is PathNode.LineTo -> { x = node.x; y = node.y }
            is PathNode.RelativeLineTo -> { x += node.dx; y += node.dy }
            is PathNode.HorizontalTo -> x = node.x
            is PathNode.RelativeHorizontalTo -> x += node.dx
            is PathNode.VerticalTo -> y = node.y
            is PathNode.RelativeVerticalTo -> y += node.dy
            is PathNode.CurveTo -> { x = node.x3; y = node.y3 }
            is PathNode.RelativeCurveTo -> { x += node.dx3; y += node.dy3 }
            is PathNode.ReflectiveCurveTo -> { x = node.x2; y = node.y2 }
            is PathNode.RelativeReflectiveCurveTo -> { x += node.dx2; y += node.dy2 }
            is PathNode.QuadTo -> { x = node.x2; y = node.y2 }
            is PathNode.RelativeQuadTo -> { x += node.dx2; y += node.dy2 }
            is PathNode.ReflectiveQuadTo -> { x = node.x; y = node.y }
            is PathNode.RelativeReflectiveQuadTo -> { x += node.dx; y += node.dy }
            is PathNode.ArcTo -> { x = node.arcStartX; y = node.arcStartY }
            is PathNode.RelativeArcTo -> { x += node.arcStartDx; y += node.arcStartDy }
            PathNode.Close -> { x = startX; y = startY }
        }
        node
    }
}

private const val SHUFFLE = "M10.59 9.17 6.12 4.7a.996.996 0 1 0-1.41 1.41l4.46 4.46 1.42-1.4zm4.76-4.32 1.19 1.19L4.7 17.88a.996.996 0 1 0 1.41 1.41L17.96 7.46l1.19 1.19a.5.5 0 0 0 .85-.36V4.5c0-.28-.22-.5-.5-.5h-3.79a.5.5 0 0 0-.36.85zm-.52 8.56-1.41 1.41 3.13 3.13-1.2 1.2a.5.5 0 0 0 .36.85h3.79c.28 0 .5-.22.5-.5v-3.79c0-.45-.54-.67-.85-.35l-1.19 1.19-3.13-3.14z"

/** Icons drawn from the same paths as design/mockup.html. */
/** Apple's Lossless mark: three ribbons of one wave. For a lossless song's sound label; wider than tall (38.14 by 24). */
private val LosslessMark: ImageVector = ImageVector.Builder("lossless", 38.14.dp, 24.dp, 38.14f, 24f).addPath(
    pathData = addPathNodes("M6.95 0.02 L7.50 0.01 L8.06 0.10 L9.33 0.64 L10.43 1.52 L11.70 3.16 L12.20 3.99 L13.04 5.65 L13.92 7.78 L14.74 10.04 L16.96 16.91 L17.91 19.35 L18.25 20.07 L19.07 21.46 L19.68 22.18 L20.04 22.50 L20.40 22.69 L20.94 22.85 L22.02 22.77 L22.62 23.28 L22.67 23.46 L22.59 23.59 L21.82 23.86 L21.12 23.96 L20.22 23.99 L19.33 23.85 L18.44 23.44 L17.78 22.95 L16.90 22.05 L15.98 20.79 L15.26 19.55 L14.66 18.32 L13.68 15.96 L11.94 10.88 L11.81 10.28 L11.05 7.94 L10.11 5.37 L9.67 4.36 L8.63 2.52 L7.84 1.66 L7.29 1.32 L6.80 1.16 L6.34 1.13 L5.42 1.39 L4.48 2.05 L3.89 2.74 L3.32 3.59 L2.49 5.24 L1.57 7.94 L0.82 11.43 L0.48 13.75 L0.30 13.94 L0.15 13.93 L0.04 13.85 L0.00 13.59 L0.33 11.48 L0.89 8.66 L1.66 5.78 L2.13 4.49 L2.63 3.34 L2.95 2.75 L3.64 1.72 L4.34 1.02 L4.77 0.68 L5.70 0.19 L6.24 0.07ZM11.91 0.02 L12.97 0.02 L13.59 0.15 L14.13 0.38 L15.06 0.97 L15.77 1.64 L16.72 2.85 L17.70 4.52 L18.99 7.37 L19.93 9.99 L22.17 16.86 L22.82 18.58 L23.44 19.99 L24.28 21.45 L25.14 22.36 L25.57 22.65 L26.13 22.83 L27.32 22.78 L27.82 23.28 L27.84 23.44 L27.74 23.56 L26.88 23.90 L26.26 23.99 L25.16 23.97 L24.41 23.77 L23.62 23.41 L23.04 23.00 L22.18 22.11 L21.46 21.20 L20.91 20.35 L20.25 19.07 L19.68 17.88 L18.88 15.90 L15.83 6.73 L15.21 5.11 L14.38 3.36 L13.51 2.12 L12.98 1.61 L12.66 1.40 L11.92 1.14 L10.89 1.25 L10.32 0.71 L10.31 0.53 L10.48 0.39 L11.15 0.12ZM16.98 0.02 L17.86 0.00 L18.65 0.12 L19.56 0.51 L20.74 1.38 L21.51 2.24 L22.28 3.38 L22.79 4.26 L23.60 5.88 L24.44 7.94 L24.98 9.40 L27.24 16.43 L28.30 19.20 L29.30 21.15 L30.07 22.11 L30.50 22.49 L30.79 22.65 L31.22 22.80 L31.76 22.85 L32.28 22.78 L32.79 22.57 L33.76 21.84 L34.73 20.63 L35.37 19.43 L35.72 18.60 L36.66 15.72 L37.14 13.67 L37.49 11.61 L37.65 10.30 L37.83 10.07 L37.96 10.06 L38.09 10.15 L38.14 10.38 L37.98 11.66 L37.58 13.51 L37.44 14.52 L36.97 16.60 L36.19 19.09 L35.64 20.43 L35.00 21.60 L34.33 22.46 L33.56 23.22 L32.95 23.59 L31.99 23.93 L30.91 24.00 L29.78 23.86 L28.91 23.45 L28.42 23.10 L27.65 22.41 L26.93 21.56 L26.00 20.09 L25.27 18.71 L24.08 15.84 L21.28 7.32 L20.49 5.21 L19.53 3.23 L18.71 2.10 L17.93 1.41 L17.65 1.28 L16.98 1.12 L16.16 1.23 L15.54 0.71 L15.53 0.53 L15.67 0.41 L16.34 0.13ZM13.36 2.95 L13.46 2.96 L13.56 3.07 L13.77 3.52 L13.35 4.47 L13.20 4.57 L13.02 4.49 L12.93 4.36 L12.84 3.88 L13.23 3.05ZM8.12 2.98 L8.24 2.99 L8.40 3.13 L8.52 3.41 L8.53 3.57 L7.76 5.13 L7.28 6.45 L6.83 7.91 L6.32 10.02 L5.96 11.89 L5.71 13.72 L5.60 13.90 L5.39 13.95 L5.26 13.85 L5.22 13.67 L5.48 11.89 L5.95 9.38 L6.51 7.01 L6.83 5.93 L7.60 3.88 L7.99 3.10ZM27.38 10.07 L27.55 10.06 L27.65 10.13 L27.71 10.56 L27.30 12.67 L27.18 13.67 L27.06 13.87 L26.96 13.80 L26.87 13.59 L26.81 13.03 L27.21 10.30ZM32.62 10.07 L32.77 10.06 L32.87 10.14 L32.92 10.51 L32.61 12.43 L31.94 15.83 L31.12 18.63 L30.17 20.94 L30.02 21.05 L29.89 20.99 L29.70 20.74 L29.64 20.35 L30.27 19.14 L31.06 17.06 L31.90 13.67 L32.43 10.28ZM11.10 10.15 L11.20 10.14 L11.30 10.35 L11.36 11.10 L10.93 13.75 L10.84 13.90 L10.69 13.94 L10.51 13.85 L10.46 13.62 L10.67 12.02 L10.94 10.58ZM24.94 19.40 L25.09 19.45 L25.34 19.99 L24.95 20.89 L24.77 21.01 L24.46 20.75 L24.39 20.40Z"), fill = SolidColor(Color.Black), pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd,
).build()

object Icons {
val Lossless = LosslessMark
val Headphones = icon("headphones", "M12 1c-4.97 0-9 4.03-9 9v7c0 1.66 1.34 3 3 3h3v-8H5v-2c0-3.87 3.13-7 7-7s7 3.13 7 7v2h-4v8h3c1.66 0 3-1.34 3-3v-7c0-4.97-4.03-9-9-9z")
    val Home = icon("home", "M12 3 3 10.5V21h6v-6h6v6h6V10.5z")
    val Saved = icon("saved", "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zm0 4v6.2l2.3-2.3 1.4 1.4L12 16l-3.7-3.7 1.4-1.4 2.3 2.3V7z")
    val List = icon("list", "M3 6h14v2H3zm0 5h14v2H3zm0 5h9v2H3zm15-5v5.3a2.7 2.7 0 1 0 2 2.6V8h3V6h-5z")
    val Search = icon("search", "M10 3a7 7 0 0 1 5.6 11.2l5.1 5.1-1.4 1.4-5.1-5.1A7 7 0 1 1 10 3zm0 2a5 5 0 1 0 0 10 5 5 0 0 0 0-10z")
    val Play = icon("play", "M8 5v14l11-7z")
    val Pause = icon("pause", "M6 5h4v14H6zm8 0h4v14h-4z")
    val Next = icon("next", "M6 6l9 6-9 6zm10 0h2v12h-2z")
    val Prev = icon("prev", "M18 6l-9 6 9 6zM6 6h2v12H6z")
    // shuffle and repeat use rounded ends (Material "Round" shapes), softer than the square-cut arrows
    val Shuffle = icon("shuffle", SHUFFLE)
    val Repeat = icon("repeat", "M7 7h10v1.79c0 .45.54.67.85.35l2.79-2.79c.2-.2.2-.51 0-.71l-2.79-2.79a.5.5 0 0 0-.85.36V5H6c-.55 0-1 .45-1 1v4c0 .55.45 1 1 1s1-.45 1-1V7zm10 10H7v-1.79c0-.45-.54-.67-.85-.35l-2.79 2.79c-.2.2-.2.51 0 .71l2.79 2.79a.5.5 0 0 0 .85-.36V19h11c.55 0 1-.45 1-1v-4c0-.55-.45-1-1-1s-1 .45-1 1v3z")
    val RepeatOne = icon("repeat_one", "M7 7h10v1.79c0 .45.54.67.85.35l2.79-2.79c.2-.2.2-.51 0-.71l-2.79-2.79a.5.5 0 0 0-.85.36V5H6c-.55 0-1 .45-1 1v4c0 .55.45 1 1 1s1-.45 1-1V7zm10 10H7v-1.79c0-.45-.54-.67-.85-.35l-2.79 2.79c-.2.2-.2.51 0 .71l2.79 2.79a.5.5 0 0 0 .85-.36V19h11c.55 0 1-.45 1-1v-4c0-.55-.45-1-1-1s-1 .45-1 1v3zm-4-2.75V9.81c0-.45-.36-.81-.81-.81a.74.74 0 0 0-.36.09l-1.49.74c-.21.1-.34.32-.34.55 0 .34.28.62.62.62h.88v3.25c0 .41.34.75.75.75s.75-.34.75-.75z")
    val Down = icon("down", "M7.4 9 12 13.6 16.6 9 18 10.4l-6 6-6-6z")
    val More = icon("more", "M12 8a2 2 0 1 0 0-4 2 2 0 0 0 0 4zm0 6a2 2 0 1 0 0-4 2 2 0 0 0 0 4zm0 6a2 2 0 1 0 0-4 2 2 0 0 0 0 4z")
    val Download = icon("download", "M11 4h2v8.2l2.6-2.6L17 11l-5 5-5-5 1.4-1.4L11 12.2zM5 18h14v2H5z")
    val Queue = icon("queue", "M3 6h12v2H3zm0 5h12v2H3zm0 5h8v2H3zm13-1v-3l5 3.5-5 3.5v-3z")
    val Plus = icon("plus", "M11 5h2v6h6v2h-6v6h-2v-6H5v-2h6z")
    val Trash = icon("trash", "M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z")
    val Mix = icon("mix", "M3 10h2v4H3zm4-3h2v10H7zm4-4h2v18h-2zm4 5h2v8h-2zm4 2h2v4h-2z")
    val Check = icon("check", "M9 16.2 4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4z")
    val Folder = icon("folder", "M10 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2zm0 2 2 2h8v10H4V6z")
    val SelectList = icon("select", "M3 5h2v2H3zm0 6h2v2H3zm0 6h2v2H3zM8 5h13v2H8zm0 6h13v2H8zm0 6h13v2H8z")
    /** Material's empty and ticked check boxes (the mockup draws its box in CSS). */
    val CheckBox = icon("checkbox", "M19 5v14H5V5h14m0-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z")
    val CheckBoxOn = icon("checkbox_on", "M19 3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.11 0 2-.9 2-2V5c0-1.1-.89-2-2-2zm-9 14-5-5 1.41-1.41L10 14.17l7.59-7.59L19 8l-8 8z")
    val Link = icon("link", "M3.9 12c0-1.71 1.39-3.1 3.1-3.1h4V7H7c-2.76 0-5 2.24-5 5s2.24 5 5 5h4v-1.9H7c-1.71 0-3.1-1.39-3.1-3.1zM8 13h8v-2H8v2zm9-6h-4v1.9h4c1.71 0 3.1 1.39 3.1 3.1s-1.39 3.1-3.1 3.1h-4V17h4c2.76 0 5-2.24 5-5s-2.24-5-5-5z")
    val Close = icon("close", "M19 6.41 17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z")
    val Tune = icon("tune", "M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z")
    val Sort = icon("sort", "M3 6h18v2H3zm3 5h12v2H6zm4 5h4v2h-4z")
    val DragHandle = icon("drag", "M4 8h16v2H4zm0 6h16v2H4z")
    val Reorder = icon("reorder", "M8 3 4 7h3v8h2V7h3zm9 6h-2v8h-3l4 4 4-4h-3z")
    val Upload = icon("upload", "M11 20V8.8l-4.3 4.3-1.4-1.4L12 5l6.7 6.7-1.4 1.4L13 8.8V20z")
    val Output = icon("output", "M17 2H7a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V4a2 2 0 0 0-2-2zm-5 2a2 2 0 1 1 0 4 2 2 0 0 1 0-4zm0 16a5 5 0 1 1 0-10 5 5 0 0 1 0 10zm0-8a3 3 0 1 0 0 6 3 3 0 0 0 0-6z")
    val ScreenOn = icon("screen_on", "M12 7a5 5 0 1 0 0 10 5 5 0 0 0 0-10zM2 13h2a1 1 0 0 0 0-2H2a1 1 0 0 0 0 2zm18 0h2a1 1 0 0 0 0-2h-2a1 1 0 0 0 0 2zM11 2v2a1 1 0 0 0 2 0V2a1 1 0 0 0-2 0zm0 18v2a1 1 0 0 0 2 0v-2a1 1 0 0 0-2 0zM5.99 4.58a1 1 0 0 0-1.41 1.41l1.06 1.06a1 1 0 0 0 1.41-1.41zm12.37 12.37a1 1 0 0 0-1.41 1.41l1.06 1.06a1 1 0 0 0 1.41-1.41zm1.06-10.96a1 1 0 0 0-1.41-1.41l-1.06 1.06a1 1 0 0 0 1.41 1.41zM7.05 18.36a1 1 0 0 0-1.41-1.41l-1.06 1.06a1 1 0 0 0 1.41 1.41z")
    val Speed = icon("speed", "M12 4a9 9 0 0 0-7.8 13.5l1.7-1A7 7 0 1 1 19 12h2a9 9 0 0 0-9-8zm4.6 3.4-5.4 3.9a2 2 0 1 0 2.4 2.4z")
    val Clock = icon("clock", "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zm0 2a7 7 0 1 1 0 14 7 7 0 0 1 0-14zm-1 2v6l5 3 1-1.7-4-2.4V7z")
    val Settings = icon("settings", "M19.4 13a7.6 7.6 0 0 0 0-2l2.1-1.6-2-3.5-2.5 1a7.4 7.4 0 0 0-1.7-1L15 3h-4l-.4 2.7a7.4 7.4 0 0 0-1.7 1l-2.5-1-2 3.5L6.6 11a7.6 7.6 0 0 0 0 2l-2.1 1.6 2 3.5 2.5-1c.5.4 1.1.7 1.7 1L11 21h4l.4-2.7c.6-.3 1.2-.6 1.7-1l2.5 1 2-3.5zM13 15.5A3.5 3.5 0 1 1 13 8.5a3.5 3.5 0 0 1 0 7z")
    val Back = icon("back", "M20 11H7.8l5.6-5.6L12 4l-8 8 8 8 1.4-1.4L7.8 13H20z")
    val Note = icon("note", "M12 3v10.6A4 4 0 1 0 14 17V7h4V3z")
    val Phone = icon("phone", "M7 1h10a2 2 0 0 1 2 2v18a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V3a2 2 0 0 1 2-2zm0 4v14h10V5z")
    val Share = icon("share", "M18 16.08c-.76 0-1.44.3-1.96.77L8.91 12.7c.05-.23.09-.46.09-.7s-.04-.47-.09-.7l7.05-4.11c.54.5 1.25.81 2.04.81 1.66 0 3-1.34 3-3s-1.34-3-3-3-3 1.34-3 3c0 .24.04.47.09.7L8.04 9.81C7.5 9.31 6.79 9 6 9c-1.66 0-3 1.34-3 3s1.34 3 3 3c.79 0 1.5-.31 2.04-.81l7.12 4.16c-.05.21-.08.43-.08.65 0 1.61 1.31 2.92 2.92 2.92s2.92-1.31 2.92-2.92-1.31-2.92-2.92-2.92z")
    val Picture = icon("picture", "M21 19V5c0-1.1-.9-2-2-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2zM8.5 13.5l2.5 3.01L14.5 12l4.5 6H5l3.5-4.5z")
    val Edit = icon("edit", "M3 17.25V21h3.75L17.81 9.94l-3.75-3.75zM20.71 7.04a1 1 0 0 0 0-1.41l-2.34-2.34a1 1 0 0 0-1.41 0l-1.83 1.83 3.75 3.75z")
    val None = icon("none", "M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zM4 12a8 8 0 0 1 12.9-6.31L5.69 16.9A7.9 7.9 0 0 1 4 12zm8 8a7.9 7.9 0 0 1-4.9-1.69L18.31 7.1A8 8 0 0 1 12 20z")
    /** The one mark for Smart shuffle's suggestions, everywhere. */
    val Sparkle = icon("sparkle", "M12 3c.8 5.4 3.6 8.3 9 9-5.4.8-8.2 3.6-9 9-.8-5.4-3.6-8.2-9-9 5.4-.7 8.2-3.6 9-9z")
    /** The shuffle arrows a touch smaller, with the sparkle in the top-left corner. */
    val SmartShuffle = ImageVector.Builder("smart_shuffle", 24.dp, 24.dp, 24f, 24f)
        .addGroup(scaleX = .82f, scaleY = .82f, translationX = 4.2f, translationY = 4.2f)
        .addPath(addPathNodes(SHUFFLE), fill = SolidColor(Color.Black)).clearGroup()
        .addPath(addPathNodes("M5 .8c.35 2.3 1.4 3.35 3.7 3.7-2.3.35-3.35 1.4-3.7 3.7C4.65 5.9 3.6 4.85 1.3 4.5 3.6 4.15 4.65 3.1 5 .8z"), fill = SolidColor(Color.Black))
        .build()
    // Trim: a wall with an arrow leaving it (start here), an arrow running into a wall (end here), scissors, the whole song back
    val StartHere = icon("start_here", "M4 5h2v14H4zm5 6h8.2l-2.6-2.6L16 7l5 5-5 5-1.4-1.4 2.6-2.6H9z")
    val EndHere = icon("end_here", "M18 5h2v14h-2zM3 11h8.2L8.6 8.4 10 7l5 5-5 5-1.4-1.4 2.6-2.6H3z")
    val Cut = icon("cut", "M9.64 7.64c.23-.5.36-1.05.36-1.64 0-2.21-1.79-4-4-4S2 3.79 2 6s1.79 4 4 4c.59 0 1.14-.13 1.64-.36L10 12l-2.36 2.36C7.14 14.13 6.59 14 6 14c-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4c0-.59-.13-1.14-.36-1.64L12 14l7 7h3v-1L9.64 7.64zM6 8c-1.1 0-2-.89-2-2s.9-2 2-2 2 .89 2 2-.9 2-2 2zm0 12c-1.1 0-2-.89-2-2s.9-2 2-2 2 .89 2 2-.9 2-2 2zM19 3l-6 6 2 2 7-7V3h-3z")
    val Whole = icon("whole", "M12 5V1L7 6l5 5V7c3.31 0 6 2.69 6 6s-2.69 6-6 6-6-2.69-6-6H4c0 4.42 3.58 8 8 8s8-3.58 8-8-3.58-8-8-8z")
    val Star = icon("star", "M12 3.5l2.6 5.4 5.9.8-4.3 4.1 1.1 5.9L12 16.9 6.7 19.7l1.1-5.9L3.5 9.7l5.9-.8z")
    /** The same star drawn as an outline, for an artist not in Your artists yet. */
    val StarOutline = ImageVector.Builder("star_outline", 24.dp, 24.dp, 24f, 24f).addPath(
        addPathNodes("M12 3.5l2.6 5.4 5.9.8-4.3 4.1 1.1 5.9L12 16.9 6.7 19.7l1.1-5.9L3.5 9.7l5.9-.8z"), stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
        strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round, strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
    ).build()
    /** Line icons for the story's Share row: an arrow going on, and one going down to a tray. */
    val SendOn = line("send_on", "M14 5l6 6-6 6M20 11H10a6 6 0 0 0-6 6v1")
    val SaveDown = line("save_down", "M12 4v11M7 10l5 5 5-5M5 20h14")
    val Palette = icon("palette", "M12 3a9 9 0 0 0 0 18c1.1 0 2-.9 2-2 0-.5-.2-1-.5-1.3-.3-.3-.5-.7-.5-1.2 0-1.1.9-2 2-2h2.4c2.2 0 4-1.8 4-4 0-4.4-4-7.5-9.4-7.5zm-5.5 9a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zm3-4a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zm5 0a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zm3 4a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3z")
    val Lyrics = icon("lyrics", "M3 6h18v2H3zm0 5h18v2H3zm0 5h11v2H3z")
    val Storage = icon("storage", "M12 3C7.58 3 4 4.79 4 7s3.58 4 8 4 8-1.79 8-4-3.58-4-8-4zM4 9v3c0 2.21 3.58 4 8 4s8-1.79 8-4V9c0 2.21-3.58 4-8 4S4 11.21 4 9zm0 5v3c0 2.21 3.58 4 8 4s8-1.79 8-4v-3c0 2.21-3.58 4-8 4s-8-1.79-8-4z")
    val History = icon("history", "M13 3a9 9 0 0 0-9 9H1l3.89 3.89.07.14L9 12H6c0-3.87 3.13-7 7-7s7 3.13 7 7-3.13 7-7 7c-1.93 0-3.68-.79-4.94-2.06l-1.42 1.42A8.954 8.954 0 0 0 13 21a9 9 0 0 0 0-18zm-1 5v5l4.28 2.54.72-1.21-3.5-2.08V8z")
    val Info = icon("info", "M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm1 15h-2v-6h2zm0-8h-2V7h2z")
    val Radio = icon("radio", "M7.76 16.24C6.67 15.16 6 13.66 6 12s.67-3.16 1.76-4.24l1.42 1.42C8.45 9.9 8 10.9 8 12c0 1.1.45 2.1 1.17 2.83l-1.41 1.41zm8.48 0C17.33 15.16 18 13.66 18 12s-.67-3.16-1.76-4.24l-1.42 1.42C15.55 9.9 16 10.9 16 12c0 1.1-.45 2.1-1.17 2.83l1.41 1.41zM12 10c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm8 2c0 2.21-.9 4.21-2.35 5.65l1.42 1.42C20.88 17.26 22 14.76 22 12s-1.12-5.26-2.93-7.07l-1.42 1.42C19.1 7.79 20 9.79 20 12zM6.35 6.35L4.93 4.93C3.12 6.74 2 9.24 2 12s1.12 5.26 2.93 7.07l1.42-1.42C4.9 16.21 4 14.21 4 12s.9-4.21 2.35-5.65z")
    val Chevron =icon("chevron", "M9.4 6 8 7.4l4.6 4.6L8 16.6 9.4 18l6-6z")
    /** The round ⋯ on Now playing: the same three dots as [More], lying down. */
    val Dots = icon("dots", "M6 10a2 2 0 1 0 0 4 2 2 0 0 0 0-4zm6 0a2 2 0 1 0 0 4 2 2 0 0 0 0-4zm6 0a2 2 0 1 0 0 4 2 2 0 0 0 0-4z")
    /** Now playing's lyrics button: a speech bubble with two marks cut out ([Lyrics] stays the list for Settings). */
    val LyricsBubble = ImageVector.Builder("lyrics_bubble", 24.dp, 24.dp, 24f, 24f).addPath(
        addPathNodes("M6 3h12a3 3 0 0 1 3 3v9a3 3 0 0 1-3 3h-7l-5 4v-4a3 3 0 0 1-3-3V6a3 3 0 0 1 3-3zM8.5 8v4h2V8zm5 0v4h2V8z"),
        fill = SolidColor(Color.Black), pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd,
    ).build()
    // what the sound plays through, on Now playing's output button: the phone's speaker is [Output], over-ear is [Headphones]
    /** A record: the disc with its centre hole cut out, for Now playing's cover/vinyl switch. */
    val Vinyl = ImageVector.Builder("vinyl", 24.dp, 24.dp, 24f, 24f).addPath(
        addPathNodes("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zM12 9.2a2.8 2.8 0 1 0 0 5.6 2.8 2.8 0 0 0 0-5.6zM12 5.6a6.4 6.4 0 1 0 0 12.8 6.4 6.4 0 0 0 0-12.8zM12 6.9a5.1 5.1 0 1 0 0 10.2 5.1 5.1 0 0 0 0-10.2z"),
        fill = SolidColor(Color.Black), pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd,
    ).build()
    /** A poster: a tall picture with a curved lower edge, for Now playing's layout switch. */
    val Poster = icon("poster", "M5 2h14a2 2 0 0 1 2 2v13.2c-5.6 2.8-11.4 2.8-18 0V4a2 2 0 0 1 2-2zm3 4a2 2 0 1 0 0 4 2 2 0 0 0 0-4zm-3 10.6c2-2.6 4-3.9 6-3.9s4 1.3 6 3.9c1.2-.5 2.4-1.1 3.5-1.9V4H4v11.1c.3.2.7.4 1 .5z")
    /** Translate: the material glyph, for the lyrics translation toggle. */
    val Translate = icon("translate", "M12.87 15.07l-2.54-2.51.03-.03c1.74-1.94 2.98-4.17 3.71-6.53H17V4h-7V2H8v2H1v1.99h11.17C11.5 7.92 10.44 9.75 9 11.35 8.07 10.2 7.3 9 6.69 7.61l-1.15.92C6.09 10.1 6.93 11.48 8 12.68l-2.63 2.62 1.41 1.41L10 13.5l1.22 1.22zM18.5 10h-2L12 22h2l1.12-3h4.75L21 22h2l-4.5-12zm-2.62 7l1.62-4.33L19.12 17h-3.24z")
    val Earbuds = icon("earbuds", "M7.5 3a4.5 4.5 0 0 0-1 8.89V19a2 2 0 0 0 4 0v-8.15A4.5 4.5 0 0 0 7.5 3zm9 0a4.5 4.5 0 0 1 1 8.89V19a2 2 0 0 1-4 0v-8.15A4.5 4.5 0 0 1 16.5 3z")
    /** Material's microphone, for voice search and control. */
    val Mic = icon("mic", "M12 14c1.66 0 3-1.34 3-3V5c0-1.66-1.34-3-3-3S9 3.34 9 5v6c0 1.66 1.34 3 3 3zm5.91-3c-.49 0-.9.36-.98.85C16.52 14.2 14.47 16 12 16s-4.52-1.8-4.93-4.15c-.08-.49-.49-.85-.98-.85-.61 0-1.09.54-1 1.14.49 3 2.89 5.35 5.91 5.78V20c0 .55.45 1 1 1s1-.45 1-1v-2.08c3.02-.43 5.42-2.78 5.91-5.78.1-.6-.39-1.14-1-1.14z")
}
