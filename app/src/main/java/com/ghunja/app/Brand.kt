package com.ghunja.app

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** False when the person asked Android for less movement. */
@Composable
fun moves(): Boolean {
    val c = LocalContext.current
    return remember { Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
}

// ---- the mark: two people leaning together until they make a heart -------------------

/** [lean] 0 = standing apart, 1 = the heart. [w] is the width of the whole heart in pixels, [at] its centre. */
fun DrawScope.heartOfTwo(at: Offset, w: Float, blue: Color = C0.blue, pink: Color = C0.heart, lean: Float = 1f, play: Float = 1f) {
    val k = w / 98f // the mark is drawn on a 98 x 72 board
    fun p(x: Float, y: Float) = Offset(at.x + (x - 60f) * k, at.y + (y - 51f) * k)
    fun mix(a: Float, b: Float) = a + (b - a) * lean
    val thick = 46f * k
    drawLine(pink, p(mix(18f, 34f), mix(30f, 38f)), p(mix(18f, 60f), mix(72f, 64f)), thick, StrokeCap.Round)
    drawLine(blue, p(mix(102f, 86f), mix(30f, 38f)), p(mix(102f, 60f), mix(72f, 64f)), thick, StrokeCap.Round)
    if (play > 0f) {
        val c = p(60.5f, 54f)
        val t = Path().apply {
            moveTo(c.x - 8.5f * k * play, c.y - 12.5f * k * play); lineTo(c.x + 12.5f * k * play, c.y); lineTo(c.x - 8.5f * k * play, c.y + 12.5f * k * play); close()
        }
        drawPath(t, C0.white)
        drawPath(t, C0.white, style = Stroke(5f * k * play, join = StrokeJoin.Round))
    }
}

@Composable
fun Mark(modifier: Modifier = Modifier) = Canvas(modifier.size(40.dp, 30.dp)) { heartOfTwo(Offset(size.width / 2, size.height / 2), size.width) }

/** The name. The first "re" is hers and the second is his. */
@Composable
fun Word(style: TextStyle, modifier: Modifier = Modifier, onDark: Boolean = false) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier.semantics(mergeDescendants = true) { contentDescription = "rerewatch" }) {
            Txt("re", style, color = if (onDark) C0.blueOnDark else C0.blue, spacing = (-.045).em)
            Txt("re", style, color = if (onDark) C0.pinkOnDark else C0.heart, spacing = (-.045).em)
            Txt("watch", style, color = if (onDark) C0.white else C0.ink, spacing = (-.045).em)
        }
    }

// ---- hearts in the air ---------------------------------------------------------------

private class Floater(r: Random) {
    val x = r.nextFloat()
    val size = 10f + r.nextFloat() * 22f
    val speed = .06f + r.nextFloat() * .08f
    val start = r.nextFloat()
    val sway = .01f + r.nextFloat() * .03f
    val turn = r.nextFloat() * 6f
    val color = listOf(C0.heart, C0.blueOnDark, C0.pinkOnDark, C0.pale).random(r)
}

/** A few small hearts rising slowly. Drawn as shapes, never as pictures, so it costs next to nothing. */
@Composable
fun Hearts(modifier: Modifier = Modifier, count: Int = 18, strength: Float = 1f) {
    val all = remember { Random(7).let { r -> List(count) { Floater(r) } } }
    var t by remember { mutableFloatStateOf(0f) }
    if (moves()) LaunchedEffect(Unit) {
        val from = withFrameNanos { it }
        while (true) withFrameNanos { t = (it - from) / 1e9f }
    }
    Canvas(modifier) {
        for (h in all) {
            val way = (h.start + t * h.speed) % 1f
            val y = size.height * (1.1f - way * 1.2f)
            val x = size.width * (h.x + sin(t * .8f + h.turn) * h.sway)
            val fade = (minOf(way, 1f - way) * 5f).coerceIn(0f, 1f) * strength
            small(Offset(x, y), h.size.dp.toPx(), h.color.copy(alpha = .75f * fade))
        }
    }
}

/** One plain heart in the shape of the mark. */
fun DrawScope.small(at: Offset, w: Float, color: Color) {
    val k = w / 98f
    val p = Path().apply {
        moveTo(at.x, at.y + 36f * k)
        cubicTo(at.x - 62f * k, at.y - 6f * k, at.x - 50f * k, at.y - 38f * k, at.x - 26f * k, at.y - 38f * k)
        cubicTo(at.x - 12f * k, at.y - 38f * k, at.x - 3f * k, at.y - 30f * k, at.x, at.y - 20f * k)
        cubicTo(at.x + 3f * k, at.y - 30f * k, at.x + 12f * k, at.y - 38f * k, at.x + 26f * k, at.y - 38f * k)
        cubicTo(at.x + 50f * k, at.y - 38f * k, at.x + 62f * k, at.y - 6f * k, at.x, at.y + 36f * k)
        close()
    }
    drawPath(p, color)
}

/** A handful of hearts thrown up from the bottom middle each time [key] changes. */
@Composable
fun Burst(key: Int, color: Color, modifier: Modifier = Modifier) {
    val go = remember { Animatable(1f) }
    var seen by remember { mutableIntStateOf(key) }
    LaunchedEffect(key) { if (key != seen) { seen = key; go.snapTo(0f); go.animateTo(1f, tween(1500, easing = LinearEasing)) } }
    if (go.value < 1f) Canvas(modifier) {
        val r = Random(key)
        val t = go.value
        repeat(14) {
            val angle = (-90f + (r.nextFloat() - .5f) * 110f) * PI.toFloat() / 180f
            val far = size.height * (.35f + r.nextFloat() * .6f) * (1f - (1f - t) * (1f - t))
            val at = Offset(size.width / 2 + cos(angle) * far, size.height + sin(angle) * far + size.height * .25f * t * t)
            small(at, (12f + r.nextFloat() * 18f).dp.toPx(), color.copy(alpha = ((1f - t) * 2f).coerceIn(0f, 1f)))
        }
    }
}

// ---- coffee and noodles ----------------------------------------------------------------

/** Her two favourites, ready beside the screen. [steam] runs 0..1 and round again. */
fun DrawScope.snacks(left: Float, base: Float, k: Float, steam: Float) {
    fun wisp(x: Float, y: Float, shift: Float) {
        val s = (steam + shift) % 1f
        val p = Path().apply {
            moveTo(x, y - 10f * k * s)
            cubicTo(x - 5f * k, y - (8f + 10f * s) * k, x + 5f * k, y - (16f + 10f * s) * k, x, y - (24f + 10f * s) * k)
        }
        drawPath(p, C0.white.copy(alpha = .7f * (1f - s)), style = Stroke(2.4f * k, cap = StrokeCap.Round))
    }
    // the mug
    drawArc(C0.white, -80f, 160f, false, Offset(left + 26f * k, base - 25f * k), Size(18f * k, 17f * k), style = Stroke(4f * k))
    drawPath(Path().apply {
        moveTo(left, base - 32f * k); lineTo(left + 34f * k, base - 32f * k); lineTo(left + 34f * k, base - 8f * k)
        cubicTo(left + 34f * k, base, left + 30f * k, base, left + 26f * k, base); lineTo(left + 8f * k, base)
        cubicTo(left + 4f * k, base, left, base, left, base - 8f * k); close()
    }, C0.white)
    drawOval(C0.coffee, Offset(left + 2f * k, base - 36f * k), Size(30f * k, 8f * k))
    small(Offset(left + 17f * k, base - 15f * k), 13f * k, C0.heart)
    wisp(left + 11f * k, base - 36f * k, 0f); wisp(left + 23f * k, base - 36f * k, .45f)
    // the bowl
    val b = left + 58f * k
    drawLine(C0.pinkOnDark, Offset(b + 40f * k, base - 30f * k), Offset(b + 76f * k, base - 62f * k), 3f * k, StrokeCap.Round)
    drawLine(C0.pinkOnDark, Offset(b + 48f * k, base - 30f * k), Offset(b + 84f * k, base - 56f * k), 3f * k, StrokeCap.Round)
    for (i in 0..5) drawArc(C0.noodle, 180f, 180f, false, Offset(b + (6f + i * 9f) * k, base - (40f - i % 2 * 4f) * k), Size(16f * k, 18f * k), style = Stroke(4f * k, cap = StrokeCap.Round))
    drawPath(Path().apply {
        moveTo(b, base - 32f * k); lineTo(b + 68f * k, base - 32f * k)
        cubicTo(b + 66f * k, base - 12f * k, b + 54f * k, base, b + 42f * k, base); lineTo(b + 26f * k, base)
        cubicTo(b + 14f * k, base, b + 2f * k, base - 12f * k, b, base - 32f * k); close()
    }, C0.blueOnDark)
    drawLine(C0.white, Offset(b + 7f * k, base - 21f * k), Offset(b + 61f * k, base - 21f * k), 3f * k, StrokeCap.Round)
    wisp(b + 20f * k, base - 44f * k, .2f); wisp(b + 36f * k, base - 46f * k, .7f)
}

@Composable
private fun steam(): Float = if (!moves()) .3f else {
    val v by rememberInfiniteTransition(label = "steam").animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "steam")
    v
}

@Composable
fun Snacks(modifier: Modifier = Modifier) {
    val s = steam()
    Canvas(modifier) { val k = minOf(size.width / 150f, size.height / 84f); snacks((size.width - 142f * k) / 2, size.height - 6f * k, k, s) }
}

/** The room at night: a window with a heart for a moon, and the table with what they need. The right side stays quiet for words. */
@Composable
fun Scene(modifier: Modifier = Modifier, live: Boolean = false) {
    val s = if (live) steam() else .3f
    Canvas(modifier.clipToBounds().background(C0.dim)) {
        val k = size.height / 220f // the table side is always whole; a wider wall just has more night in it
        fun o(x: Float, y: Float) = Offset(x * k, y * k)
        drawCircle(C0.blue.copy(alpha = .35f), 118f * k, o(96f, 72f))
        drawCircle(C0.blue.copy(alpha = .55f), 76f * k, o(96f, 72f))
        small(o(96f, 70f), 62f * k, C0.heart)
        listOf(350f to 150f, 294f to 128f, 240f to 30f, 194f to 92f, 26f to 24f, 372f to 26f, 216f to 146f, 470f to 70f, 560f to 130f, 640f to 40f).forEach { (x, y) -> drawCircle(C0.white, 1.6f * k, o(x, y)) }
        drawRect(C0.ink, o(0f, 184f), Size(size.width, 60f * k))
        snacks(26f * k, 188f * k, k, s)
    }
}

// ---- the welcome ------------------------------------------------------------------------

private val said = listOf("عشان تاني ما تقولي لي فتك", "ولا أنا أفوتك", "ولا في زول يحرق للتاني")

/**
 * What she sees first. Two shapes lean together and become the mark; his three lines arrive one by one;
 * then blue opens from the heart, fills the screen, and the real reason stands alone.
 * A tap never skips the ending, it only hurries the wait before it.
 */
@Composable
fun Welcome(onDone: () -> Unit) {
    val act = LocalContext.current.activity()
    DisposableEffect(Unit) { act?.bars(hidden = false, darkTop = true, darkBottom = true); onDispose { act?.bars(hidden = false, darkTop = false, darkBottom = false) } }
    val w = if (LocalConfiguration.current.screenHeightDp < 520) 110.dp else 176.dp // lying down, the lines need the room
    var step by rememberSaveable { mutableIntStateOf(0) } // 0 mark, 1..3 lines, 4 the reason
    val alive = moves()
    val lean = remember { Animatable(if (step > 0 || !alive) 1f else 0f) }
    val beat = remember { Animatable(1f) }
    val open by animateFloatAsState(if (step >= 4) 1f else 0f, tween(if (alive) 750 else 0, easing = FastOutSlowInEasing), label = "open")

    LaunchedEffect(Unit) {
        if (lean.value < 1f) { delay(350); lean.animateTo(1f, spring(dampingRatio = .55f, stiffness = 90f)) }
        while (alive) { // lub-dub
            beat.animateTo(1.09f, tween(110)); beat.animateTo(1f, tween(140)); beat.animateTo(1.12f, tween(120)); beat.animateTo(1f, tween(260))
            delay(900)
        }
    }
    LaunchedEffect(step) { if (step < 4) { delay(if (step == 0) 2300L else if (step == 3) 2600L else 1900L); step++ } }

    Box(
        Modifier.fillMaxSize().background(C0.ink).pointerInput(Unit) { detectTapGestures { if (step < 4) step++ } },
        contentAlignment = Alignment.Center,
    ) {
        Hearts(Modifier.fillMaxSize(), strength = if (step >= 1) 1f else .35f)
        Column(
            Modifier.safeDrawingPadding().padding(24.dp).widthIn(max = 480.dp).fillMaxWidth().graphicsLayer { alpha = 1f - open * 1.6f },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Canvas(Modifier.size(w * 1.15f, w * .85f)) {
                heartOfTwo(center, w.toPx() * beat.value, lean = lean.value, play = ((lean.value - .7f) / .3f).coerceIn(0f, 1f))
            }
            Word(T.headline, Modifier.padding(bottom = w * .15f).graphicsLayer { alpha = ((lean.value - .5f) * 2f).coerceIn(0f, 1f) }, onDark = true)
            said.forEachIndexed { i, line ->
                val a by animateFloatAsState(if (step > i) 1f else 0f, tween(700), label = "line")
                Txt(line, T.title, Modifier.graphicsLayer { alpha = a; translationY = (1f - a) * 18.dp.toPx() }, color = C0.white, align = TextAlign.Center)
            }
        }
        if (open > 0f) {
            Canvas(Modifier.fillMaxSize()) { drawCircle(C0.blue, hypot(size.width, size.height) * open, Offset(size.width / 2, size.height * .36f)) }
            val a by animateFloatAsState(if (open > .7f) 1f else 0f, tween(600), label = "reason")
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp).graphicsLayer { alpha = a },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Canvas(Modifier.size(w * .85f)) { small(center, w.toPx() * .67f * beat.value, C0.heart) }
                    Txt("عشان بحبك أولاً", T.huge, Modifier.padding(top = 8.dp), color = C0.white, align = TextAlign.Center)
                    Txt(Us.HIM, T.subtitle, Modifier.padding(top = 16.dp), color = C0.blueTint)
                }
                BigButton("يلا نحضر", onDone, Modifier.widthIn(max = 420.dp).padding(bottom = 16.dp), bg = C0.white, fg = C0.blue)
            }
            Hearts(Modifier.fillMaxSize().graphicsLayer { alpha = a }, count = 10, strength = .6f)
        }
    }
}

/** Sends one heartbeat ring outwards each time [key] changes. */
@Composable
fun Ripple(key: Int, color: Color, modifier: Modifier = Modifier) {
    val go = remember { Animatable(1f) }
    var seen by remember { mutableIntStateOf(key) }
    LaunchedEffect(key) { if (key != seen) { seen = key; launch { go.snapTo(0f); go.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) } } }
    if (go.value < 1f) Canvas(modifier) {
        val r = size.minDimension / 2
        for (d in listOf(0f, .25f)) {
            val t = ((go.value - d) / (1f - d)).coerceIn(0f, 1f)
            drawCircle(color.copy(alpha = (1f - t) * .8f), r * (1f + t * .9f), style = Stroke(3.dp.toPx()))
        }
    }
}
