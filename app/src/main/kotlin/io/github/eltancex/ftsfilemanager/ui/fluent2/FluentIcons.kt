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
            FluentIcon.PanelRight -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.14f, h * 0.2f),
                    Size(w * 0.72f, h * 0.6f),
                    CornerRadius(w * 0.08f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.62f, h * 0.2f), Offset(w * 0.62f, h * 0.8f), stroke.width)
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
    APK,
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
                    else -> {
                        val accent = when (category) {
                            FileIconCategory.CODE -> colors.codeBlue
                            FileIconCategory.DOCUMENT -> colors.accent
                            FileIconCategory.ARCHIVE -> colors.archivePurple
                            FileIconCategory.IMAGE -> colors.imageGreen
                            FileIconCategory.APK -> colors.apkTeal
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
