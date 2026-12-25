package io.github.eltancex.ftsfilemanager.ui.fluent2

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class FluentIcon {
    ArrowLeft,
    ArrowRight,
    ArrowUp,
    Refresh,
    ChevronRight,
    ChevronDown,
    Add,
    Dismiss,
    Search,
    Cut,
    Copy,
    Paste,
    Rename,
    Delete,
    Sort,
    ViewDetails,
    ViewCompact,
    ViewGrid,
    Eye,
    EyeOff,
    SplitPane,
    PanelRight,
    PanelRightDetails,
    PanelRightPreview,
    MoreHorizontal,
    MoreVertical,
    Shield,
    Drive,
    Pin,
    Home,
    Terminal,
    Sun,
    Moon,
    Keyboard,
    MousePointer,
    TouchPointer,
    Check,
    Info,
    Edit,
    FolderAdd,
    FileAdd,
    Menu,
    Settings,
    OpenInNew,
    Network,
    MusicNote,
    Play,
    Pause,
    SkipPrevious,
    SkipNext,
    Repeat,
    RepeatOne,
    Shuffle,
    QueueList,
    ChevronUp,
    Undo,
    Redo,
    Power,
    VideoFilm,
    Fullscreen,
    FullscreenExit,
    VolumeUp,
    VolumeOff,
    PageSingle,
    PageTwoSpread,
    FontGlyph,
}

@Composable
fun FluentGlyph(
    icon: FluentIcon,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (icon) {
            FluentIcon.ArrowLeft -> {
                drawLine(tint, Offset(w * 0.8f, h * 0.5f), Offset(w * 0.22f, h * 0.5f), stroke.width, StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.48f, h * 0.24f)
                        lineTo(w * 0.2f, h * 0.5f)
                        lineTo(w * 0.48f, h * 0.76f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.ArrowRight -> {
                drawLine(tint, Offset(w * 0.2f, h * 0.5f), Offset(w * 0.78f, h * 0.5f), stroke.width, StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.52f, h * 0.24f)
                        lineTo(w * 0.8f, h * 0.5f)
                        lineTo(w * 0.52f, h * 0.76f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.ArrowUp -> {
                drawLine(tint, Offset(w * 0.5f, h * 0.82f), Offset(w * 0.5f, h * 0.22f), stroke.width, StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.24f, h * 0.48f)
                        lineTo(w * 0.5f, h * 0.2f)
                        lineTo(w * 0.76f, h * 0.48f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Refresh -> {
                drawArc(
                    color = tint,
                    startAngle = -55f,
                    sweepAngle = 295f,
                    useCenter = false,
                    topLeft = Offset(w * 0.18f, h * 0.18f),
                    size = Size(w * 0.64f, h * 0.64f),
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.68f, h * 0.14f)
                        lineTo(w * 0.82f, h * 0.3f)
                        lineTo(w * 0.62f, h * 0.34f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.ChevronRight -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.38f, h * 0.24f)
                        lineTo(w * 0.66f, h * 0.5f)
                        lineTo(w * 0.38f, h * 0.76f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.ChevronDown -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.24f, h * 0.38f)
                        lineTo(w * 0.5f, h * 0.66f)
                        lineTo(w * 0.76f, h * 0.38f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Add -> {
                drawLine(tint, Offset(w * 0.5f, h * 0.2f), Offset(w * 0.5f, h * 0.8f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.2f, h * 0.5f), Offset(w * 0.8f, h * 0.5f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Dismiss -> {
                drawLine(tint, Offset(w * 0.26f, h * 0.26f), Offset(w * 0.74f, h * 0.74f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.74f, h * 0.26f), Offset(w * 0.26f, h * 0.74f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Search -> {
                drawCircle(tint, radius = w * 0.26f, center = Offset(w * 0.44f, h * 0.44f), style = stroke)
                drawLine(tint, Offset(w * 0.64f, h * 0.64f), Offset(w * 0.84f, h * 0.84f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Cut -> {
                drawCircle(tint, radius = w * 0.13f, center = Offset(w * 0.3f, h * 0.72f), style = stroke)
                drawCircle(tint, radius = w * 0.13f, center = Offset(w * 0.3f, h * 0.28f), style = stroke)
                drawLine(tint, Offset(w * 0.41f, h * 0.34f), Offset(w * 0.84f, h * 0.74f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.41f, h * 0.66f), Offset(w * 0.84f, h * 0.26f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Copy -> {
                drawRoundRect(
                    tint,
                    topLeft = Offset(w * 0.34f, h * 0.3f),
                    size = Size(w * 0.48f, h * 0.54f),
                    cornerRadius = CornerRadius(w * 0.08f),
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.66f, h * 0.3f)
                        lineTo(w * 0.66f, h * 0.2f)
                        lineTo(w * 0.22f, h * 0.2f)
                        lineTo(w * 0.22f, h * 0.68f)
                        lineTo(w * 0.34f, h * 0.68f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Paste -> {
                drawRoundRect(
                    tint,
                    topLeft = Offset(w * 0.2f, h * 0.24f),
                    size = Size(w * 0.6f, h * 0.62f),
                    cornerRadius = CornerRadius(w * 0.09f),
                    style = stroke,
                )
                drawRoundRect(
                    tint,
                    topLeft = Offset(w * 0.36f, h * 0.14f),
                    size = Size(w * 0.28f, h * 0.16f),
                    cornerRadius = CornerRadius(w * 0.05f),
                    style = stroke,
                )
            }
            FluentIcon.Rename, FluentIcon.Edit -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.2f, h * 0.8f)
                        lineTo(w * 0.38f, h * 0.76f)
                        lineTo(w * 0.8f, h * 0.34f)
                        lineTo(w * 0.66f, h * 0.2f)
                        lineTo(w * 0.24f, h * 0.62f)
                        close()
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Delete -> {
                drawLine(tint, Offset(w * 0.18f, h * 0.28f), Offset(w * 0.82f, h * 0.28f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.18f), Offset(w * 0.62f, h * 0.18f), stroke.width, StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.27f, h * 0.28f)
                        lineTo(w * 0.32f, h * 0.82f)
                        lineTo(w * 0.68f, h * 0.82f)
                        lineTo(w * 0.73f, h * 0.28f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Sort -> {
                drawLine(tint, Offset(w * 0.34f, h * 0.22f), Offset(w * 0.34f, h * 0.78f), stroke.width, StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.2f, h * 0.36f)
                        lineTo(w * 0.34f, h * 0.2f)
                        lineTo(w * 0.48f, h * 0.36f)
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.66f, h * 0.22f), Offset(w * 0.66f, h * 0.78f), stroke.width, StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.52f, h * 0.64f)
                        lineTo(w * 0.66f, h * 0.8f)
                        lineTo(w * 0.8f, h * 0.64f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.ViewDetails -> {
                for (y in listOf(0.28f, 0.5f, 0.72f)) {
                    drawCircle(tint, radius = w * 0.055f, center = Offset(w * 0.2f, h * y))
                    drawLine(tint, Offset(w * 0.34f, h * y), Offset(w * 0.84f, h * y), stroke.width, StrokeCap.Round)
                }
            }
            FluentIcon.ViewCompact -> {
                for (y in listOf(0.22f, 0.41f, 0.6f, 0.79f)) {
                    drawLine(tint, Offset(w * 0.18f, h * y), Offset(w * 0.82f, h * y), stroke.width, StrokeCap.Round)
                }
            }
            FluentIcon.ViewGrid -> {
                val r = CornerRadius(w * 0.06f)
                val s = Size(w * 0.28f, h * 0.28f)
                drawRoundRect(tint, Offset(w * 0.18f, h * 0.18f), s, r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.54f, h * 0.18f), s, r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.18f, h * 0.54f), s, r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.54f, h * 0.54f), s, r, style = stroke)
            }
            FluentIcon.Eye -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.14f, h * 0.5f)
                        quadraticTo(w * 0.5f, h * 0.18f, w * 0.86f, h * 0.5f)
                        quadraticTo(w * 0.5f, h * 0.82f, w * 0.14f, h * 0.5f)
                    },
                    tint,
                    style = stroke,
                )
                drawCircle(tint, radius = w * 0.12f, center = Offset(w * 0.5f, h * 0.5f))
            }
            FluentIcon.EyeOff -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.14f, h * 0.5f)
                        quadraticTo(w * 0.5f, h * 0.22f, w * 0.86f, h * 0.5f)
                        quadraticTo(w * 0.5f, h * 0.78f, w * 0.14f, h * 0.5f)
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.2f, h * 0.2f), Offset(w * 0.8f, h * 0.8f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.SplitPane -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.14f, h * 0.2f),
                    Size(w * 0.72f, h * 0.6f),
                    CornerRadius(w * 0.08f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.5f, h * 0.2f), Offset(w * 0.5f, h * 0.8f), stroke.width)
            }
            FluentIcon.PanelRight, FluentIcon.PanelRightDetails -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.14f, h * 0.2f),
                    Size(w * 0.72f, h * 0.6f),
                    CornerRadius(w * 0.08f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.56f, h * 0.2f), Offset(w * 0.56f, h * 0.8f), stroke.width)
                if (icon == FluentIcon.PanelRightDetails) {
                    val lineStroke = stroke.width * 0.85f
                    drawLine(tint, Offset(w * 0.65f, h * 0.36f), Offset(w * 0.78f, h * 0.36f), lineStroke, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.65f, h * 0.5f), Offset(w * 0.78f, h * 0.5f), lineStroke, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.65f, h * 0.64f), Offset(w * 0.75f, h * 0.64f), lineStroke, StrokeCap.Round)
                }
            }
            FluentIcon.PanelRightPreview -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.14f, h * 0.2f),
                    Size(w * 0.72f, h * 0.6f),
                    CornerRadius(w * 0.08f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.52f, h * 0.2f), Offset(w * 0.52f, h * 0.8f), stroke.width)
            }
            FluentIcon.MoreHorizontal -> {
                for (x in listOf(0.24f, 0.5f, 0.76f)) {
                    drawCircle(tint, radius = w * 0.075f, center = Offset(w * x, h * 0.5f))
                }
            }
            FluentIcon.MoreVertical -> {
                for (y in listOf(0.24f, 0.5f, 0.76f)) {
                    drawCircle(tint, radius = w * 0.075f, center = Offset(w * 0.5f, h * y))
                }
            }
            FluentIcon.Shield -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.5f, h * 0.14f)
                        lineTo(w * 0.82f, h * 0.26f)
                        lineTo(w * 0.82f, h * 0.52f)
                        quadraticTo(w * 0.82f, h * 0.74f, w * 0.5f, h * 0.86f)
                        quadraticTo(w * 0.18f, h * 0.74f, w * 0.18f, h * 0.52f)
                        lineTo(w * 0.18f, h * 0.26f)
                        close()
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Drive -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.14f, h * 0.28f),
                    Size(w * 0.72f, h * 0.44f),
                    CornerRadius(w * 0.09f),
                    style = stroke,
                )
                drawCircle(tint, radius = w * 0.055f, center = Offset(w * 0.72f, h * 0.56f))
            }
            FluentIcon.Pin -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.34f, h * 0.18f)
                        lineTo(w * 0.66f, h * 0.18f)
                        lineTo(w * 0.62f, h * 0.46f)
                        lineTo(w * 0.76f, h * 0.56f)
                        lineTo(w * 0.24f, h * 0.56f)
                        lineTo(w * 0.38f, h * 0.46f)
                        close()
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.5f, h * 0.56f), Offset(w * 0.5f, h * 0.86f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Home -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.16f, h * 0.48f)
                        lineTo(w * 0.5f, h * 0.18f)
                        lineTo(w * 0.84f, h * 0.48f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.26f, h * 0.42f)
                        lineTo(w * 0.26f, h * 0.82f)
                        lineTo(w * 0.74f, h * 0.82f)
                        lineTo(w * 0.74f, h * 0.42f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Terminal -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.14f, h * 0.2f),
                    Size(w * 0.72f, h * 0.6f),
                    CornerRadius(w * 0.08f),
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.28f, h * 0.38f)
                        lineTo(w * 0.42f, h * 0.5f)
                        lineTo(w * 0.28f, h * 0.62f)
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.5f, h * 0.62f), Offset(w * 0.7f, h * 0.62f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Sun -> {
                drawCircle(tint, radius = w * 0.2f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                val rays = listOf(
                    Offset(0.5f, 0.12f) to Offset(0.5f, 0.2f),
                    Offset(0.5f, 0.8f) to Offset(0.5f, 0.88f),
                    Offset(0.12f, 0.5f) to Offset(0.2f, 0.5f),
                    Offset(0.8f, 0.5f) to Offset(0.88f, 0.5f),
                    Offset(0.22f, 0.22f) to Offset(0.28f, 0.28f),
                    Offset(0.72f, 0.72f) to Offset(0.78f, 0.78f),
                    Offset(0.78f, 0.22f) to Offset(0.72f, 0.28f),
                    Offset(0.28f, 0.72f) to Offset(0.22f, 0.78f),
                )
                rays.forEach { (a, b) ->
                    drawLine(tint, Offset(w * a.x, h * a.y), Offset(w * b.x, h * b.y), stroke.width, StrokeCap.Round)
                }
            }
            FluentIcon.Moon -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.62f, h * 0.18f)
                        cubicTo(w * 0.32f, h * 0.22f, w * 0.2f, h * 0.56f, w * 0.44f, h * 0.78f)
                        cubicTo(w * 0.6f, h * 0.9f, w * 0.82f, h * 0.8f, w * 0.84f, h * 0.64f)
                        cubicTo(w * 0.64f, h * 0.7f, w * 0.48f, h * 0.52f, w * 0.62f, h * 0.18f)
                        close()
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Keyboard -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.12f, h * 0.26f),
                    Size(w * 0.76f, h * 0.48f),
                    CornerRadius(w * 0.08f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.3f, h * 0.6f), Offset(w * 0.7f, h * 0.6f), stroke.width, StrokeCap.Round)
                for (x in listOf(0.28f, 0.44f, 0.6f, 0.74f)) {
                    drawCircle(tint, radius = w * 0.04f, center = Offset(w * x, h * 0.42f))
                }
            }
            FluentIcon.MousePointer -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.26f, h * 0.16f)
                        lineTo(w * 0.26f, h * 0.78f)
                        lineTo(w * 0.44f, h * 0.62f)
                        lineTo(w * 0.6f, h * 0.86f)
                        lineTo(w * 0.7f, h * 0.8f)
                        lineTo(w * 0.55f, h * 0.56f)
                        lineTo(w * 0.78f, h * 0.56f)
                        close()
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.TouchPointer -> {
                drawCircle(tint, radius = w * 0.24f, center = Offset(w * 0.5f, h * 0.38f), style = stroke)
                drawLine(tint, Offset(w * 0.5f, h * 0.38f), Offset(w * 0.5f, h * 0.84f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Check -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.2f, h * 0.52f)
                        lineTo(w * 0.42f, h * 0.74f)
                        lineTo(w * 0.82f, h * 0.28f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Info -> {
                drawCircle(tint, radius = w * 0.36f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawCircle(tint, radius = w * 0.045f, center = Offset(w * 0.5f, h * 0.34f))
                drawLine(tint, Offset(w * 0.5f, h * 0.46f), Offset(w * 0.5f, h * 0.68f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.FolderAdd -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.14f, h * 0.28f)
                        lineTo(w * 0.42f, h * 0.28f)
                        lineTo(w * 0.5f, h * 0.38f)
                        lineTo(w * 0.86f, h * 0.38f)
                        lineTo(w * 0.86f, h * 0.78f)
                        lineTo(w * 0.14f, h * 0.78f)
                        close()
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.5f, h * 0.48f), Offset(w * 0.5f, h * 0.68f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.4f, h * 0.58f), Offset(w * 0.6f, h * 0.58f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.FileAdd -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.24f, h * 0.16f)
                        lineTo(w * 0.58f, h * 0.16f)
                        lineTo(w * 0.78f, h * 0.36f)
                        lineTo(w * 0.78f, h * 0.84f)
                        lineTo(w * 0.24f, h * 0.84f)
                        close()
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.5f, h * 0.46f), Offset(w * 0.5f, h * 0.7f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.58f), Offset(w * 0.62f, h * 0.58f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Menu -> {
                for (y in listOf(0.28f, 0.5f, 0.72f)) {
                    drawLine(tint, Offset(w * 0.18f, h * y), Offset(w * 0.82f, h * y), stroke.width, StrokeCap.Round)
                }
            }
            FluentIcon.Settings -> {
                val cx = w * 0.5f
                val cy = h * 0.5f
                val outerR = w * 0.36f
                val toothOuter = w * 0.43f
                val toothInner = w * 0.31f
                drawCircle(tint, radius = w * 0.145f, center = Offset(cx, cy), style = stroke)
                drawCircle(tint, radius = outerR * 0.88f, center = Offset(cx, cy), style = stroke)
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val dx = kotlin.math.cos(rad).toFloat()
                    val dy = kotlin.math.sin(rad).toFloat()
                    drawLine(
                        color = tint,
                        start = Offset(cx + dx * toothInner, cy + dy * toothInner),
                        end = Offset(cx + dx * toothOuter, cy + dy * toothOuter),
                        strokeWidth = stroke.width * 1.15f,
                        cap = StrokeCap.Round,
                    )
                }
            }
            FluentIcon.OpenInNew -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.48f, h * 0.22f)
                        lineTo(w * 0.22f, h * 0.22f)
                        lineTo(w * 0.22f, h * 0.78f)
                        lineTo(w * 0.78f, h * 0.78f)
                        lineTo(w * 0.78f, h * 0.52f)
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.46f, h * 0.54f), Offset(w * 0.8f, h * 0.2f), stroke.width, StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.56f, h * 0.2f)
                        lineTo(w * 0.8f, h * 0.2f)
                        lineTo(w * 0.8f, h * 0.44f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Network -> {
                // Network drive: top server/drive box + bottom T-connector line
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.16f, h * 0.18f),
                    size = Size(w * 0.68f, h * 0.36f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke,
                )
                drawCircle(tint, radius = w * 0.045f, center = Offset(w * 0.7f, h * 0.36f))
                drawLine(tint, Offset(w * 0.5f, h * 0.54f), Offset(w * 0.5f, h * 0.78f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.78f), Offset(w * 0.82f, h * 0.78f), stroke.width, StrokeCap.Round)
                drawCircle(tint, radius = w * 0.06f, center = Offset(w * 0.5f, h * 0.78f))
            }
            FluentIcon.MusicNote -> {
                // Beamed eighth notes
                drawLine(tint, Offset(w * 0.38f, h * 0.68f), Offset(w * 0.38f, h * 0.24f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.60f), Offset(w * 0.78f, h * 0.18f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.24f), Offset(w * 0.78f, h * 0.18f), stroke.width * 1.25f, StrokeCap.Round)
                drawCircle(tint, radius = w * 0.13f, center = Offset(w * 0.28f, h * 0.70f))
                drawCircle(tint, radius = w * 0.13f, center = Offset(w * 0.68f, h * 0.62f))
            }
            FluentIcon.Play -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.28f, h * 0.20f)
                        lineTo(w * 0.80f, h * 0.50f)
                        lineTo(w * 0.28f, h * 0.80f)
                        close()
                    },
                    tint,
                )
            }
            FluentIcon.Pause -> {
                val barW = w * 0.17f
                val corner = CornerRadius(w * 0.05f, w * 0.05f)
                drawRoundRect(tint, Offset(w * 0.24f, h * 0.20f), Size(barW, h * 0.60f), corner)
                drawRoundRect(tint, Offset(w * 0.59f, h * 0.20f), Size(barW, h * 0.60f), corner)
            }
            FluentIcon.SkipPrevious -> {
                drawLine(tint, Offset(w * 0.24f, h * 0.24f), Offset(w * 0.24f, h * 0.76f), stroke.width * 1.25f, StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.78f, h * 0.24f)
                        lineTo(w * 0.36f, h * 0.50f)
                        lineTo(w * 0.78f, h * 0.76f)
                        close()
                    },
                    tint,
                )
            }
            FluentIcon.SkipNext -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.22f, h * 0.24f)
                        lineTo(w * 0.64f, h * 0.50f)
                        lineTo(w * 0.22f, h * 0.76f)
                        close()
                    },
                    tint,
                )
                drawLine(tint, Offset(w * 0.76f, h * 0.24f), Offset(w * 0.76f, h * 0.76f), stroke.width * 1.25f, StrokeCap.Round)
            }
            FluentIcon.Repeat -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.22f, h * 0.44f)
                        lineTo(w * 0.22f, h * 0.34f)
                        quadraticTo(w * 0.22f, h * 0.26f, w * 0.32f, h * 0.26f)
                        lineTo(w * 0.76f, h * 0.26f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.66f, h * 0.16f)
                        lineTo(w * 0.78f, h * 0.26f)
                        lineTo(w * 0.66f, h * 0.36f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.78f, h * 0.56f)
                        lineTo(w * 0.78f, h * 0.66f)
                        quadraticTo(w * 0.78f, h * 0.74f, w * 0.68f, h * 0.74f)
                        lineTo(w * 0.24f, h * 0.74f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.34f, h * 0.64f)
                        lineTo(w * 0.22f, h * 0.74f)
                        lineTo(w * 0.34f, h * 0.84f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.RepeatOne -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.20f, h * 0.44f)
                        lineTo(w * 0.20f, h * 0.32f)
                        quadraticTo(w * 0.20f, h * 0.24f, w * 0.30f, h * 0.24f)
                        lineTo(w * 0.76f, h * 0.24f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.66f, h * 0.14f)
                        lineTo(w * 0.78f, h * 0.24f)
                        lineTo(w * 0.66f, h * 0.34f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.80f, h * 0.56f)
                        lineTo(w * 0.80f, h * 0.68f)
                        quadraticTo(w * 0.80f, h * 0.76f, w * 0.70f, h * 0.76f)
                        lineTo(w * 0.24f, h * 0.76f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.34f, h * 0.66f)
                        lineTo(w * 0.22f, h * 0.76f)
                        lineTo(w * 0.34f, h * 0.86f)
                    },
                    tint,
                    style = stroke,
                )
                // Center "1" indicator
                drawLine(tint, Offset(w * 0.50f, h * 0.39f), Offset(w * 0.50f, h * 0.61f), stroke.width * 1.15f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.44f, h * 0.43f), Offset(w * 0.50f, h * 0.39f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Shuffle -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.16f, h * 0.30f)
                        lineTo(w * 0.36f, h * 0.30f)
                        lineTo(w * 0.62f, h * 0.70f)
                        lineTo(w * 0.82f, h * 0.70f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.16f, h * 0.70f)
                        lineTo(w * 0.36f, h * 0.70f)
                        lineTo(w * 0.62f, h * 0.30f)
                        lineTo(w * 0.82f, h * 0.30f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.72f, h * 0.20f)
                        lineTo(w * 0.83f, h * 0.30f)
                        lineTo(w * 0.72f, h * 0.40f)
                    },
                    tint,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.72f, h * 0.60f)
                        lineTo(w * 0.83f, h * 0.70f)
                        lineTo(w * 0.72f, h * 0.80f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.QueueList -> {
                drawLine(tint, Offset(w * 0.16f, h * 0.26f), Offset(w * 0.84f, h * 0.26f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.16f, h * 0.50f), Offset(w * 0.64f, h * 0.50f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.16f, h * 0.74f), Offset(w * 0.52f, h * 0.74f), stroke.width, StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.68f, h * 0.58f)
                        lineTo(w * 0.88f, h * 0.70f)
                        lineTo(w * 0.68f, h * 0.82f)
                        close()
                    },
                    tint,
                )
            }
            FluentIcon.ChevronUp -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.24f, h * 0.62f)
                        lineTo(w * 0.5f, h * 0.34f)
                        lineTo(w * 0.76f, h * 0.62f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.Undo -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.40f, h * 0.22f)
                        lineTo(w * 0.18f, h * 0.40f)
                        lineTo(w * 0.40f, h * 0.58f)
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.20f, h * 0.40f), Offset(w * 0.58f, h * 0.40f), stroke.width, StrokeCap.Round)
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.38f, h * 0.40f),
                    size = Size(w * 0.42f, h * 0.40f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.42f, h * 0.80f), Offset(w * 0.59f, h * 0.80f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Redo -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.60f, h * 0.22f)
                        lineTo(w * 0.82f, h * 0.40f)
                        lineTo(w * 0.60f, h * 0.58f)
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.80f, h * 0.40f), Offset(w * 0.42f, h * 0.40f), stroke.width, StrokeCap.Round)
                drawArc(
                    color = tint,
                    startAngle = 90f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.20f, h * 0.40f),
                    size = Size(w * 0.42f, h * 0.40f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.41f, h * 0.80f), Offset(w * 0.58f, h * 0.80f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.Power -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.14f), Offset(w * 0.50f, h * 0.48f), stroke.width, StrokeCap.Round)
                drawArc(
                    color = tint,
                    startAngle = -52f,
                    sweepAngle = 284f,
                    useCenter = false,
                    topLeft = Offset(w * 0.18f, h * 0.22f),
                    size = Size(w * 0.64f, h * 0.64f),
                    style = stroke,
                )
            }
            FluentIcon.VideoFilm -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.12f, h * 0.20f),
                    size = Size(w * 0.76f, h * 0.60f),
                    cornerRadius = CornerRadius(w * 0.10f),
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.43f, h * 0.36f)
                        lineTo(w * 0.65f, h * 0.50f)
                        lineTo(w * 0.43f, h * 0.64f)
                        close()
                    },
                    tint,
                )
            }
            FluentIcon.Fullscreen -> {
                // Top-left corner
                drawPath(
                    Path().apply {
                        moveTo(w * 0.16f, h * 0.38f)
                        lineTo(w * 0.16f, h * 0.16f)
                        lineTo(w * 0.38f, h * 0.16f)
                    },
                    tint,
                    style = stroke,
                )
                // Top-right corner
                drawPath(
                    Path().apply {
                        moveTo(w * 0.62f, h * 0.16f)
                        lineTo(w * 0.84f, h * 0.16f)
                        lineTo(w * 0.84f, h * 0.38f)
                    },
                    tint,
                    style = stroke,
                )
                // Bottom-left corner
                drawPath(
                    Path().apply {
                        moveTo(w * 0.16f, h * 0.62f)
                        lineTo(w * 0.16f, h * 0.84f)
                        lineTo(w * 0.38f, h * 0.84f)
                    },
                    tint,
                    style = stroke,
                )
                // Bottom-right corner
                drawPath(
                    Path().apply {
                        moveTo(w * 0.62f, h * 0.84f)
                        lineTo(w * 0.84f, h * 0.84f)
                        lineTo(w * 0.84f, h * 0.62f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.FullscreenExit -> {
                // Top-left inward corner
                drawPath(
                    Path().apply {
                        moveTo(w * 0.38f, h * 0.16f)
                        lineTo(w * 0.38f, h * 0.38f)
                        lineTo(w * 0.16f, h * 0.38f)
                    },
                    tint,
                    style = stroke,
                )
                // Top-right inward corner
                drawPath(
                    Path().apply {
                        moveTo(w * 0.62f, h * 0.16f)
                        lineTo(w * 0.62f, h * 0.38f)
                        lineTo(w * 0.84f, h * 0.38f)
                    },
                    tint,
                    style = stroke,
                )
                // Bottom-left inward corner
                drawPath(
                    Path().apply {
                        moveTo(w * 0.16f, h * 0.62f)
                        lineTo(w * 0.38f, h * 0.62f)
                        lineTo(w * 0.38f, h * 0.84f)
                    },
                    tint,
                    style = stroke,
                )
                // Bottom-right inward corner
                drawPath(
                    Path().apply {
                        moveTo(w * 0.84f, h * 0.62f)
                        lineTo(w * 0.62f, h * 0.62f)
                        lineTo(w * 0.62f, h * 0.84f)
                    },
                    tint,
                    style = stroke,
                )
            }
            FluentIcon.VolumeUp -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.14f, h * 0.40f)
                        lineTo(w * 0.32f, h * 0.40f)
                        lineTo(w * 0.52f, h * 0.22f)
                        lineTo(w * 0.52f, h * 0.78f)
                        lineTo(w * 0.32f, h * 0.60f)
                        lineTo(w * 0.14f, h * 0.60f)
                        close()
                    },
                    tint,
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = -45f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.54f, h * 0.34f),
                    size = Size(w * 0.18f, h * 0.32f),
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = -50f,
                    sweepAngle = 100f,
                    useCenter = false,
                    topLeft = Offset(w * 0.60f, h * 0.22f),
                    size = Size(w * 0.28f, h * 0.56f),
                    style = stroke,
                )
            }
            FluentIcon.VolumeOff -> {
                drawPath(
                    Path().apply {
                        moveTo(w * 0.14f, h * 0.40f)
                        lineTo(w * 0.32f, h * 0.40f)
                        lineTo(w * 0.52f, h * 0.22f)
                        lineTo(w * 0.52f, h * 0.78f)
                        lineTo(w * 0.32f, h * 0.60f)
                        lineTo(w * 0.14f, h * 0.60f)
                        close()
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.66f, h * 0.36f), Offset(w * 0.88f, h * 0.64f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.88f, h * 0.36f), Offset(w * 0.66f, h * 0.64f), stroke.width, StrokeCap.Round)
            }
            FluentIcon.PageSingle -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.24f, h * 0.14f),
                    size = Size(w * 0.52f, h * 0.72f),
                    cornerRadius = CornerRadius(w * 0.07f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.36f, h * 0.36f), Offset(w * 0.64f, h * 0.36f), stroke.width * 0.85f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.36f, h * 0.52f), Offset(w * 0.64f, h * 0.52f), stroke.width * 0.85f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.36f, h * 0.68f), Offset(w * 0.54f, h * 0.68f), stroke.width * 0.85f, StrokeCap.Round)
            }
            FluentIcon.PageTwoSpread -> {
                val r = CornerRadius(w * 0.06f)
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.12f, h * 0.18f),
                    size = Size(w * 0.35f, h * 0.64f),
                    cornerRadius = r,
                    style = stroke,
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.53f, h * 0.18f),
                    size = Size(w * 0.35f, h * 0.64f),
                    cornerRadius = r,
                    style = stroke,
                )
            }
            FluentIcon.FontGlyph -> {
                // Crisp typography "Aa" glyph
                drawPath(
                    Path().apply {
                        moveTo(w * 0.14f, h * 0.78f)
                        lineTo(w * 0.34f, h * 0.22f)
                        lineTo(w * 0.54f, h * 0.78f)
                    },
                    tint,
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.21f, h * 0.60f), Offset(w * 0.47f, h * 0.60f), stroke.width, StrokeCap.Round)
                drawCircle(
                    color = tint,
                    radius = w * 0.13f,
                    center = Offset(w * 0.72f, h * 0.65f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.85f, h * 0.50f), Offset(w * 0.85f, h * 0.78f), stroke.width, StrokeCap.Round)
            }
        }
    }
}

enum class FileIconCategory {
    FOLDER,
    SYMLINK,
    CODE,
    DOCUMENT,
    ARCHIVE,
    IMAGE,
    AUDIO,
    VIDEO,
    APK,
    PDF,
    FONT,
    BINARY,
}

@Composable
fun FluentFileBadgeIcon(
    category: FileIconCategory,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    val colors = FluentThemeAccessor.colors
    Spacer(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val w = this.size.width
                val h = this.size.height
                when (category) {
                    FileIconCategory.FOLDER -> {
                        val back = buildWin11FolderBackPath(w, h)
                        val frontTopLeft = Offset(w * 0.1f, h * 0.4f)
                        val frontSize = Size(w * 0.8f, h * 0.44f)
                        val frontCorner = CornerRadius(w * 0.1f, w * 0.1f)
                        val backColor = colors.folderAmber
                        val frontColor = colors.folderAmberFront
                        onDrawBehind {
                            drawPath(back, backColor)
                            drawRoundRect(frontColor, frontTopLeft, frontSize, frontCorner)
                        }
                    }
                    FileIconCategory.SYMLINK -> {
                        val back = buildWin11FolderBackPath(w, h)
                        val frontTopLeft = Offset(w * 0.1f, h * 0.4f)
                        val frontSize = Size(w * 0.8f, h * 0.44f)
                        val frontCorner = CornerRadius(w * 0.1f, w * 0.1f)
                        val stroke = Stroke(width = w * 0.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        val arrow = Path().apply {
                            moveTo(w * 0.52f, h * 0.74f)
                            lineTo(w * 0.78f, h * 0.48f)
                            moveTo(w * 0.58f, h * 0.48f)
                            lineTo(w * 0.78f, h * 0.48f)
                            lineTo(w * 0.78f, h * 0.68f)
                        }
                        val backColor = colors.symlinkCyan.copy(alpha = 0.75f)
                        val frontColor = colors.symlinkCyan
                        onDrawBehind {
                            drawPath(back, backColor)
                            drawRoundRect(frontColor, frontTopLeft, frontSize, frontCorner)
                            drawPath(arrow, Color.White, style = stroke)
                        }
                    }
                    FileIconCategory.AUDIO -> {
                        // Distinctive rose-crimson Fluent 2 audio card with bold beamed double-note emblem
                        val rose = colors.audioRose
                        val fillTint = rose.copy(alpha = if (colors.isDark) 0.20f else 0.13f)
                        val cardTopLeft = Offset(w * 0.10f, h * 0.12f)
                        val cardSize = Size(w * 0.80f, h * 0.76f)
                        val cardCorner = CornerRadius(w * 0.18f, w * 0.18f)
                        val borderStroke = Stroke(width = w * 0.075f, join = StrokeJoin.Round)
                        val stemW = w * 0.085f
                        val beamW = w * 0.125f
                        val leftStemBottom = Offset(w * 0.42f, h * 0.68f)
                        val leftStemTop = Offset(w * 0.42f, h * 0.30f)
                        val rightStemBottom = Offset(w * 0.72f, h * 0.62f)
                        val rightStemTop = Offset(w * 0.72f, h * 0.25f)
                        val leftHead = Offset(w * 0.34f, h * 0.70f)
                        val rightHead = Offset(w * 0.64f, h * 0.64f)
                        val headRadius = w * 0.105f
                        onDrawBehind {
                            drawRoundRect(fillTint, cardTopLeft, cardSize, cardCorner)
                            drawRoundRect(rose, cardTopLeft, cardSize, cardCorner, style = borderStroke)
                            drawLine(rose, leftStemBottom, leftStemTop, stemW, StrokeCap.Round)
                            drawLine(rose, rightStemBottom, rightStemTop, stemW, StrokeCap.Round)
                            drawLine(rose, leftStemTop, rightStemTop, beamW, StrokeCap.Round)
                            drawCircle(rose, radius = headRadius, center = leftHead)
                            drawCircle(rose, radius = headRadius, center = rightHead)
                        }
                    }
                    FileIconCategory.VIDEO -> {
                        // Distinctive orange Fluent 2 filmstrip frame with centered Play triangle
                        val orange = colors.videoOrange
                        val fillTint = orange.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
                        val frameTopLeft = Offset(w * 0.08f, h * 0.16f)
                        val frameSize = Size(w * 0.84f, h * 0.68f)
                        val frameCorner = CornerRadius(w * 0.14f, w * 0.14f)
                        val borderStroke = Stroke(width = w * 0.075f, join = StrokeJoin.Round)
                        val railLeftX = w * 0.22f
                        val railRightX = w * 0.78f
                        val railW = w * 0.06f
                        val playPath = Path().apply {
                            moveTo(w * 0.41f, h * 0.34f)
                            lineTo(w * 0.67f, h * 0.50f)
                            lineTo(w * 0.41f, h * 0.66f)
                            close()
                        }
                        val notchYs = listOf(0.30f, 0.50f, 0.70f)
                        val notchSize = Size(w * 0.07f, h * 0.09f)
                        val notchCorner = CornerRadius(w * 0.02f, w * 0.02f)
                        onDrawBehind {
                            drawRoundRect(fillTint, frameTopLeft, frameSize, frameCorner)
                            drawRoundRect(orange, frameTopLeft, frameSize, frameCorner, style = borderStroke)
                            drawLine(orange.copy(alpha = 0.7f), Offset(railLeftX, h * 0.18f), Offset(railLeftX, h * 0.82f), railW)
                            drawLine(orange.copy(alpha = 0.7f), Offset(railRightX, h * 0.18f), Offset(railRightX, h * 0.82f), railW)
                            for (ny in notchYs) {
                                drawRoundRect(orange, Offset(w * 0.115f, h * ny - notchSize.height * 0.5f), notchSize, notchCorner)
                                drawRoundRect(orange, Offset(w * 0.815f, h * ny - notchSize.height * 0.5f), notchSize, notchCorner)
                            }
                            drawPath(playPath, orange)
                        }
                    }
                    FileIconCategory.ARCHIVE -> {
                        // Distinctive purple Fluent 2 zippered archive parcel with staggered zipper teeth and pull tab
                        val purple = colors.archivePurple
                        val fillTint = purple.copy(alpha = if (colors.isDark) 0.24f else 0.14f)
                        val bandTint = purple.copy(alpha = if (colors.isDark) 0.34f else 0.22f)
                        val holeColor = colors.layerContent
                        val boxTopLeft = Offset(w * 0.11f, h * 0.12f)
                        val boxSize = Size(w * 0.78f, h * 0.76f)
                        val boxCorner = CornerRadius(w * 0.15f, w * 0.15f)
                        val borderStroke = Stroke(width = w * 0.075f, join = StrokeJoin.Round)
                        val flapLineStart = Offset(w * 0.13f, h * 0.30f)
                        val flapLineEnd = Offset(w * 0.87f, h * 0.30f)
                        val flapStrokeW = w * 0.055f
                        val toothSize = Size(w * 0.115f, h * 0.068f)
                        val toothCorner = CornerRadius(w * 0.025f, w * 0.025f)
                        val toothOffsets = listOf(
                            Offset(w * 0.375f, h * 0.185f),
                            Offset(w * 0.510f, h * 0.270f),
                            Offset(w * 0.375f, h * 0.355f),
                            Offset(w * 0.510f, h * 0.440f),
                        )
                        val sliderTopLeft = Offset(w * 0.39f, h * 0.54f)
                        val sliderSize = Size(w * 0.22f, h * 0.24f)
                        val sliderCorner = CornerRadius(w * 0.07f, w * 0.07f)
                        val eyeletCenter = Offset(w * 0.50f, h * 0.69f)
                        val eyeletRadius = w * 0.042f
                        val spineStart = Offset(w * 0.50f, h * 0.15f)
                        val spineEnd = Offset(w * 0.50f, h * 0.55f)
                        val spineW = w * 0.05f
                        onDrawBehind {
                            drawRoundRect(fillTint, boxTopLeft, boxSize, boxCorner)
                            drawRoundRect(
                                bandTint,
                                topLeft = Offset(w * 0.12f, h * 0.13f),
                                size = Size(w * 0.76f, h * 0.17f),
                                cornerRadius = CornerRadius(w * 0.13f, w * 0.13f),
                            )
                            drawLine(purple.copy(alpha = 0.55f), flapLineStart, flapLineEnd, flapStrokeW)
                            drawRoundRect(purple, boxTopLeft, boxSize, boxCorner, style = borderStroke)
                            drawLine(purple.copy(alpha = 0.75f), spineStart, spineEnd, spineW, StrokeCap.Round)
                            for (tooth in toothOffsets) {
                                drawRoundRect(purple, tooth, toothSize, toothCorner)
                            }
                            drawRoundRect(purple, sliderTopLeft, sliderSize, sliderCorner)
                            drawCircle(holeColor, radius = eyeletRadius, center = eyeletCenter)
                        }
                    }
                    FileIconCategory.APK -> {
                        // Distinctive teal Fluent 2 Android installer package badge with Android dome, antennae & tray base
                        val teal = colors.apkTeal
                        val fillTint = teal.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
                        val eyeColor = colors.layerContent
                        val cardTopLeft = Offset(w * 0.10f, h * 0.10f)
                        val cardSize = Size(w * 0.80f, h * 0.80f)
                        val cardCorner = CornerRadius(w * 0.20f, w * 0.20f)
                        val borderStroke = Stroke(width = w * 0.075f, join = StrokeJoin.Round)
                        val antennaW = w * 0.068f
                        val leftAntennaStart = Offset(w * 0.37f, h * 0.43f)
                        val leftAntennaEnd = Offset(w * 0.27f, h * 0.26f)
                        val rightAntennaStart = Offset(w * 0.63f, h * 0.43f)
                        val rightAntennaEnd = Offset(w * 0.73f, h * 0.26f)
                        val domeTopLeft = Offset(w * 0.24f, h * 0.36f)
                        val domeSize = Size(w * 0.52f, h * 0.52f)
                        val leftEye = Offset(w * 0.405f, h * 0.515f)
                        val rightEye = Offset(w * 0.595f, h * 0.515f)
                        val eyeRadius = w * 0.044f
                        val trayTopLeft = Offset(w * 0.24f, h * 0.675f)
                        val traySize = Size(w * 0.52f, h * 0.115f)
                        val trayCorner = CornerRadius(w * 0.055f, w * 0.055f)
                        val trayColor = teal.copy(alpha = 0.86f)
                        onDrawBehind {
                            drawRoundRect(fillTint, cardTopLeft, cardSize, cardCorner)
                            drawRoundRect(teal, cardTopLeft, cardSize, cardCorner, style = borderStroke)
                            drawLine(teal, leftAntennaStart, leftAntennaEnd, antennaW, StrokeCap.Round)
                            drawLine(teal, rightAntennaStart, rightAntennaEnd, antennaW, StrokeCap.Round)
                            drawArc(
                                color = teal,
                                startAngle = 180f,
                                sweepAngle = 180f,
                                useCenter = true,
                                topLeft = domeTopLeft,
                                size = domeSize,
                            )
                            drawCircle(eyeColor, radius = eyeRadius, center = leftEye)
                            drawCircle(eyeColor, radius = eyeRadius, center = rightEye)
                            drawRoundRect(trayColor, trayTopLeft, traySize, trayCorner)
                        }
                    }
                    FileIconCategory.PDF -> {
                        // Distinctive crimson-red Fluent 2 folded PDF sheet with bold red ribbon banner
                        val red = colors.pdfRed
                        val pageFill = colors.layerContent
                        val foldFill = red.copy(alpha = if (colors.isDark) 0.28f else 0.16f)
                        val stroke = Stroke(width = w * 0.075f, join = StrokeJoin.Round)
                        val sheet = Path().apply {
                            moveTo(w * 0.20f, h * 0.10f)
                            lineTo(w * 0.60f, h * 0.10f)
                            lineTo(w * 0.82f, h * 0.32f)
                            lineTo(w * 0.82f, h * 0.90f)
                            lineTo(w * 0.20f, h * 0.90f)
                            close()
                        }
                        val fold = Path().apply {
                            moveTo(w * 0.60f, h * 0.10f)
                            lineTo(w * 0.60f, h * 0.32f)
                            lineTo(w * 0.82f, h * 0.32f)
                            close()
                        }
                        val ribbonTopLeft = Offset(w * 0.12f, h * 0.44f)
                        val ribbonSize = Size(w * 0.76f, h * 0.26f)
                        val ribbonCorner = CornerRadius(w * 0.08f, w * 0.08f)
                        val barStrokeW = w * 0.068f
                        val l1Start = Offset(w * 0.27f, h * 0.57f)
                        val l1End = Offset(w * 0.50f, h * 0.57f)
                        val dotCenter = Offset(w * 0.66f, h * 0.57f)
                        val dotRadius = w * 0.048f
                        val footerStart = Offset(w * 0.31f, h * 0.79f)
                        val footerEnd = Offset(w * 0.67f, h * 0.79f)
                        val footerW = w * 0.065f
                        onDrawBehind {
                            drawPath(sheet, pageFill)
                            drawPath(fold, foldFill)
                            drawPath(sheet, red, style = stroke)
                            drawPath(fold, red.copy(alpha = 0.75f), style = stroke)
                            drawRoundRect(red, ribbonTopLeft, ribbonSize, ribbonCorner)
                            drawLine(Color.White, l1Start, l1End, barStrokeW, StrokeCap.Round)
                            drawCircle(Color.White, radius = dotRadius, center = dotCenter)
                            drawLine(red.copy(alpha = 0.55f), footerStart, footerEnd, footerW, StrokeCap.Round)
                        }
                    }
                    FileIconCategory.FONT -> {
                        // Distinctive indigo Fluent 2 typography sheet with bold stylized "A" glyph
                        val indigo = colors.fontIndigo
                        val fillTint = indigo.copy(alpha = if (colors.isDark) 0.22f else 0.12f)
                        val pageFill = colors.layerContent
                        val borderStroke = Stroke(width = w * 0.075f, join = StrokeJoin.Round)
                        val glyphStroke = Stroke(width = w * 0.088f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        val sheet = Path().apply {
                            moveTo(w * 0.18f, h * 0.10f)
                            lineTo(w * 0.60f, h * 0.10f)
                            lineTo(w * 0.82f, h * 0.32f)
                            lineTo(w * 0.82f, h * 0.90f)
                            lineTo(w * 0.18f, h * 0.90f)
                            close()
                        }
                        val fold = Path().apply {
                            moveTo(w * 0.60f, h * 0.10f)
                            lineTo(w * 0.60f, h * 0.32f)
                            lineTo(w * 0.82f, h * 0.32f)
                            close()
                        }
                        val letterA = Path().apply {
                            moveTo(w * 0.31f, h * 0.76f)
                            lineTo(w * 0.50f, h * 0.34f)
                            lineTo(w * 0.69f, h * 0.76f)
                        }
                        val barStart = Offset(w * 0.38f, h * 0.62f)
                        val barEnd = Offset(w * 0.62f, h * 0.62f)
                        onDrawBehind {
                            drawPath(sheet, pageFill)
                            drawPath(sheet, fillTint)
                            drawPath(fold, indigo.copy(alpha = if (colors.isDark) 0.34f else 0.20f))
                            drawPath(sheet, indigo, style = borderStroke)
                            drawPath(fold, indigo.copy(alpha = 0.72f), style = borderStroke)
                            drawPath(letterA, indigo, style = glyphStroke)
                            drawLine(indigo, barStart, barEnd, w * 0.075f, StrokeCap.Round)
                        }
                    }
                    else -> {
                        val accent = when (category) {
                            FileIconCategory.CODE -> colors.codeBlue
                            FileIconCategory.DOCUMENT -> colors.accent
                            FileIconCategory.IMAGE -> colors.imageGreen
                            else -> colors.textSecondary
                        }
                        val pageFill = colors.layerContent
                        val accentFold = accent.copy(alpha = 0.7f)
                        val stroke = Stroke(width = w * 0.08f, join = StrokeJoin.Round)
                        val sheet = Path().apply {
                            moveTo(w * 0.2f, h * 0.12f)
                            lineTo(w * 0.6f, h * 0.12f)
                            lineTo(w * 0.82f, h * 0.34f)
                            lineTo(w * 0.82f, h * 0.88f)
                            lineTo(w * 0.2f, h * 0.88f)
                            close()
                        }
                        val fold = Path().apply {
                            moveTo(w * 0.58f, h * 0.12f)
                            lineTo(w * 0.58f, h * 0.36f)
                            lineTo(w * 0.82f, h * 0.36f)
                        }
                        val l1Start = Offset(w * 0.32f, h * 0.54f)
                        val l1End = Offset(w * 0.68f, h * 0.54f)
                        val l2Start = Offset(w * 0.32f, h * 0.7f)
                        val l2End = Offset(w * 0.56f, h * 0.7f)
                        val lineW = w * 0.09f
                        onDrawBehind {
                            drawPath(sheet, pageFill)
                            drawPath(sheet, accent, style = stroke)
                            drawPath(fold, accentFold, style = stroke)
                            drawLine(accent, l1Start, l1End, lineW, StrokeCap.Round)
                            drawLine(accentFold, l2Start, l2End, lineW, StrokeCap.Round)
                        }
                    }
                }
            },
    )
}

private fun buildWin11FolderBackPath(w: Float, h: Float): Path = Path().apply {
    moveTo(w * 0.1f, h * 0.24f)
    lineTo(w * 0.42f, h * 0.24f)
    lineTo(w * 0.52f, h * 0.34f)
    lineTo(w * 0.9f, h * 0.34f)
    lineTo(w * 0.9f, h * 0.82f)
    lineTo(w * 0.1f, h * 0.82f)
    close()
}
