package com.ghunja.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Night, her blue, the heart, and two small guests: noodles and coffee. */
object C0 {
    val ink = Color(0xFF0B1650)
    val dim = Color(0xFF1C2A75)
    val grey = Color(0xFF55608C)
    val pale = Color(0xFFBBC8F5)
    val line = Color(0xFFC2CDF0)
    val hair = Color(0xFFE1E8FB)
    val soft = Color(0xFFF1F5FF)
    val blue = Color(0xFF2A62FF)
    val blueTint = Color(0xFFDCE7FF)
    val pink = Color(0xFFE02E5C)     // the heart, deep enough to carry white words
    val heart = Color(0xFFFF5478)
    val pinkTint = Color(0xFFFFE6EC)
    val blueOnDark = Color(0xFF6E97FF)
    val pinkOnDark = Color(0xFFFF6F8E)
    val noodle = Color(0xFFFFC94D)
    val coffee = Color(0xFF6A4431)
    val white = Color.White
}

@OptIn(ExperimentalTextApi::class)
private fun face(w: Int) = Font(
    R.font.alexandria, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w))
)

private val alexandria = FontFamily(face(300), face(400), face(500), face(600), face(700))

private fun type(size: Int, line: Int, weight: Int) = TextStyle(
    fontFamily = alexandria, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, color = C0.ink,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

/** The type system from the design board: one style per role, used everywhere. */
object T {
    val huge = type(44, 60, 700)
    val headline = type(32, 48, 700)
    val title = type(20, 32, 700)
    val subtitle = type(16, 24, 600)
    val button = type(16, 24, 600)
    val label = type(14, 24, 500)
    val large = type(16, 24, 400)
    val body = type(14, 24, 400)
    val chat = type(15, 24, 400)
    val caption = type(12, 20, 400)
    val number = type(56, 72, 300)
    val count = type(160, 192, 300)
}

@Composable
fun Txt(
    text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    align: TextAlign = TextAlign.Start, lines: Int = Int.MAX_VALUE, spacing: TextUnit = TextUnit.Unspecified,
) = BasicText(
    text, modifier,
    style.merge(TextStyle(color = color, textAlign = align, letterSpacing = spacing)),
    maxLines = lines, overflow = TextOverflow.Ellipsis,
)

// ---- icons (drawn on a 24 grid) ---------------------------------------------

private fun stroke(vararg d: String) = icon(d, false)
private fun solid(vararg d: String) = icon(d, true)
private fun icon(d: Array<out String>, fill: Boolean): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
        d.forEach {
            addPath(
                pathData = addPathNodes(it),
                fill = if (fill) SolidColor(Color.Black) else null,
                stroke = if (fill) null else SolidColor(Color.Black),
                strokeLineWidth = if (fill) 0f else 1.5f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

object Ic {
    val back = stroke("M9 5l7 7-7 7")
    val next = stroke("M15 5l-7 7 7 7")
    val send = stroke("M20 12H5M11 5l-7 7 7 7")
    val plus = stroke("M12 5v14M5 12h14")
    val link = stroke("M10 14a5 5 0 0 0 7 0l3-3a5 5 0 0 0-7-7l-1 1", "M14 10a5 5 0 0 0-7 0l-3 3a5 5 0 0 0 7 7l1-1")
    val youtube = stroke("M6 5h12a4 4 0 0 1 4 4v6a4 4 0 0 1-4 4H6a4 4 0 0 1-4-4V9a4 4 0 0 1 4-4z", "M10 9l5 3-5 3z")
    val film = stroke("M6 4h12a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V7a3 3 0 0 1 3-3z", "M8 4v16M16 4v16M3 9h5M3 15h5M16 9h5M16 15h5")
    val reel = stroke("M9 2h6a3 3 0 0 1 3 3v14a3 3 0 0 1-3 3H9a3 3 0 0 1-3-3V5a3 3 0 0 1 3-3z", "M11 9.5l4 2.5-4 2.5z")
    val door = stroke("M14 4h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4M4 12h11M8 8l-4 4 4 4")
    val chat = stroke("M6 5h12a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3h-6l-5 4v-4H6a3 3 0 0 1-3-3V8a3 3 0 0 1 3-3z")
    val expand = stroke("M9 4H4v5M15 4h5v5M9 20H4v-5M15 20h5v-5")
    val shrink = stroke("M4 9h5V4M20 9h-5V4M4 15h5v5M20 15h-5v5")
    val screen = stroke("M8 2h8a3 3 0 0 1 3 3v14a3 3 0 0 1-3 3H8a3 3 0 0 1-3-3V5a3 3 0 0 1 3-3z", "M9.500 13.500l2.500-2.500 2.500 2.500M12 11v6")
    val trash = stroke("M4 7h16M10 11v6M14 11v6M6 7l1 11a3 3 0 0 0 3 3h4a3 3 0 0 0 3-3l1-11M9 7V5a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2")
    val replay = stroke("M4.500 12a7.500 7.500 0 1 0 2.400 -5.500L4 9M4 4v5h5")
    val forward = stroke("M19.500 12a7.500 7.500 0 1 1 -2.400 -5.500L20 9M20 4v5h-5")
    val reply = stroke("M20 8l-5-5M20 8l-5 5M20 8H10a6 6 0 0 0-6 6v5")
    val copy = stroke("M9 8h9a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2z", "M4 16V5a2 2 0 0 1 2-2h10")
    val close = stroke("M6 6l12 12M18 6L6 18")
    val down = stroke("M12 5v14M6 13l6 6 6-6")
    val list = stroke("M9 6h11M9 12h11M9 18h7M4.500 6h0.100M4.500 12h0.100M4.500 18h0.100")
    val heart = solid("M12 20.500C5.500 16 3 12.600 3 9.200C3 6.300 5.200 4.200 7.800 4.200C9.500 4.200 11.100 5.100 12 6.600C12.900 5.100 14.500 4.200 16.200 4.200C18.800 4.200 21 6.300 21 9.200C21 12.600 18.500 16 12 20.500z")
    val tick = stroke("M5 12.5l4.500 4.500L19 7.500")
    val play = solid("M7 4l13 8-13 8z")
    val pause = solid("M7 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z", "M15 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-2a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z")
}

@Composable
fun Icon(v: ImageVector, color: Color, across: Dp = 24.dp, modifier: Modifier = Modifier) =
    Image(v, null, modifier.size(across), colorFilter = ColorFilter.tint(color))

// ---- controls ---------------------------------------------------------------

/** Every button gives a little under the finger, so a tap is felt before anything happens. */
@Composable
fun Modifier.tap(says: String? = null, enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    val down by touch.collectIsPressedAsState()
    val k by animateFloatAsState(if (down) .93f else 1f, spring(dampingRatio = .6f, stiffness = 900f), label = "tap")
    return this.graphicsLayer { scaleX = k; scaleY = k }
        .then(if (says != null) Modifier.semantics { contentDescription = says } else Modifier)
        .clickable(interactionSource = touch, indication = null, enabled = enabled, role = role, onClick = onClick)
}

/** Appears and leaves with a small pop. A plain function, so it can be used inside any layout. */
@Composable
fun Show(visible: Boolean, modifier: Modifier = Modifier, enter: EnterTransition = fadeIn() + scaleIn(initialScale = .8f), exit: ExitTransition = fadeOut() + scaleOut(targetScale = .8f), content: @Composable () -> Unit) =
    AnimatedVisibility(visible, modifier, enter, exit) { content() }

@Composable
fun BigButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    main: Boolean = true, enabled: Boolean = true, icon: ImageVector? = null, bg: Color? = null, fg: Color? = null,
) {
    val back = bg ?: if (!enabled) C0.hair else if (main) C0.blue else C0.soft
    val front = fg ?: if (!enabled) C0.grey else if (main) C0.white else C0.ink
    Row(
        modifier.fillMaxWidth().tap(enabled = enabled, onClick = onClick).heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(back).padding(24.dp, 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, front, 20.dp)
        Txt(text, T.button, color = front, lines = 1)
    }
}

@Composable
fun SmallButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, bg: Color = C0.soft, fg: Color = C0.ink) = Box(
    modifier.tap(onClick = onClick).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(bg).padding(18.dp, 8.dp),
    contentAlignment = Alignment.Center,
) { Txt(text, T.label, color = fg, lines = 1) }

@Composable
fun RoundButton(
    icon: ImageVector, says: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Dp = 48.dp, bg: Color = Color.Transparent, fg: Color = C0.ink, iconSize: Dp = 24.dp,
) = Box(
    modifier.size(size).tap(says, onClick = onClick).clip(CircleShape).background(bg),
    contentAlignment = Alignment.Center,
) { Icon(icon, fg, iconSize) }

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier,
    dark: Boolean = false, style: TextStyle = T.large, height: Dp = 56.dp, center: Boolean = false, spacing: TextUnit = TextUnit.Unspecified, tall: Int = 1,
    keyboard: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), onDone: (() -> Unit)? = null,
    lead: (@Composable () -> Unit)? = null, trail: (@Composable RowScope.() -> Unit)? = null,
) {
    val fg = if (dark) C0.white else C0.ink
    val align = if (center) TextAlign.Center else TextAlign.Start
    BasicTextField(
        value, onChange, modifier.heightIn(min = height), singleLine = tall == 1, maxLines = tall,
        textStyle = style.merge(TextStyle(color = fg, textAlign = align, letterSpacing = spacing)),
        cursorBrush = SolidColor(C0.blue), keyboardOptions = keyboard,
        keyboardActions = KeyboardActions(onAny = { onDone?.invoke() }),
        decorationBox = { inner ->
            Row(
                Modifier.heightIn(min = height).clip(RoundedCornerShape(height / 2)).background(if (dark) C0.dim else C0.white)
                    .border(1.dp, if (dark) C0.grey else C0.line, RoundedCornerShape(height / 2))
                    .padding(start = if (lead == null) 20.dp else 18.dp, end = if (trail == null) 20.dp else 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                lead?.invoke()
                Box(Modifier.weight(1f), contentAlignment = if (center) Alignment.Center else Alignment.CenterStart) {
                    if (value.isEmpty()) Txt(hint, style, color = if (dark) C0.pale else C0.grey, align = align, lines = 1)
                    inner()
                }
                trail?.invoke(this)
            }
        },
    )
}

// ---- the two circles ----------------------------------------------------------

/** One person. An empty seat is a dashed ring. */
@Composable
fun Seat(name: String?, blue: Boolean, across: Dp, ring: Color = C0.white, lift: Dp = 0.dp) {
    val color = if (blue) C0.blue else C0.heart
    Box(Modifier.size(across), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            drawCircle(ring, r)
            if (name != null) drawCircle(color, r - (if (across > 60.dp) 4 else 2).dp.toPx())
            else drawCircle(color, r - 1.dp.toPx(), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))))
        }
        val letter = name?.trim()?.take(1).orEmpty()
        if (letter.isNotEmpty()) {
            val px = across.value * 5 / 12
            Txt(letter, modifier = Modifier.padding(bottom = lift), style = T.title.merge(TextStyle(fontSize = px.sp, lineHeight = (px * 1.4f).sp, fontWeight = FontWeight(500))), color = C0.white)
        }
    }
}

/** The two of them, the blue one always first in the picture. A null name is an empty seat. */
@Composable
fun Seats(blue: String?, pink: String?, across: Dp, modifier: Modifier = Modifier, ring: Color = C0.white) =
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(-(across / 6))) {
        Seat(blue, true, across, ring)
        Seat(pink, false, across, ring)
    }

/** A picture of what was on: YouTube's own for its videos, the night scene for the rest. */
@Composable
fun Thumb(m: Media?, modifier: Modifier) {
    var pic by remember(m?.ref) { mutableStateOf<ImageBitmap?>(null) }
    if (m?.kind == "youtube") LaunchedEffect(m.ref) { pic = Net.picture("https://i.ytimg.com/vi/${m.ref}/mqdefault.jpg")?.asImageBitmap() }
    val p = pic
    if (p != null) Image(p, null, modifier, contentScale = ContentScale.Crop) else Scene(modifier)
}

@Composable
fun Check(on: Boolean, text: String, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().height(48.dp).clickable(role = Role.Checkbox) { onChange(!on) },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Box(
        Modifier.size(20.dp).clip(RoundedCornerShape(4.dp)).background(if (on) C0.blue else C0.white)
            .border(1.dp, if (on) C0.blue else C0.grey, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) { if (on) Icon(Ic.tick, C0.white, 16.dp) }
    Txt(text, T.body)
}

/** A thin progress line with a dot, filling from the right as Arabic reads. */
@Composable
fun ProgressLine(value: Float, modifier: Modifier = Modifier) = Canvas(modifier.fillMaxWidth().height(16.dp)) {
    val y = size.height / 2
    val r = 8.dp.toPx()
    val x = size.width - r - (size.width - 2 * r) * value.coerceIn(0f, 1f)
    drawRect(C0.grey, Offset(0f, y - 1.dp.toPx()), Size(size.width, 2.dp.toPx()))
    drawRect(C0.pinkOnDark, Offset(x, y - 1.dp.toPx()), Size(size.width - x, 2.dp.toPx()))
    drawCircle(C0.pinkOnDark, r, Offset(x, y))
}

@Composable
fun Head(
    title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, sub: String? = null, dark: Boolean = false,
    end: (@Composable () -> Unit)? = null,
) = Row(
    modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    val fg = if (dark) C0.white else C0.ink
    if (onBack != null) RoundButton(Ic.back, "رجوع", onBack, fg = fg) else Box(Modifier.size(12.dp, 48.dp))
    Column(Modifier.weight(1f)) {
        Txt(title, T.subtitle, color = fg, lines = 1)
        if (sub != null) Txt(sub, T.caption, color = if (dark) C0.pale else C0.grey, lines = 1)
    }
    end?.invoke()
}
