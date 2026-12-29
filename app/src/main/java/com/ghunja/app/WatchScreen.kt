package com.ghunja.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.view.ViewGroup
import android.view.WindowInsets as SystemInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

private tailrec fun Context.activity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** What the player is doing on this phone, refreshed a few times a second. */
private class Now {
    var at by mutableDoubleStateOf(0.0)
    var length by mutableDoubleStateOf(0.0)
    var shape by mutableFloatStateOf(16f / 9f)
    var count by mutableIntStateOf(0)
    var phase by mutableStateOf(Phase.Loading)
    var byHand by mutableStateOf(false)
}

@Composable
fun WatchScreen(ui: Ui, src: Src, onPick: () -> Unit, onLeave: () -> Unit) {
    val c = LocalContext.current
    val act = remember(c) { c.activity() }
    val wide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val reel = src.kind == "reel"
    val now = remember(src.id) { Now() }
    val job by Films.job.collectAsState()
    val here = src.kind != "film" || remember(src.ref, job?.stage) { Films.playable(src.ref) != null }
    val engine = remember(src.id, here) { engineFor(c, src, ui.snap?.let { Core.position(it) } ?: 0.0) }

    DisposableEffect(engine) { onDispose { engine?.release() } }
    LaunchedEffect(engine) {
        if (engine != null) drive(engine, src.id) { at, count ->
            now.at = at
            now.length = engine.duration()
            now.count = count
            now.phase = engine.phase
            now.shape = engine.shape
            now.byHand = engine.byHand
        }
    }

    // The button holds landscape until it is pressed again; back upright, turning the phone works as usual.
    fun turn(landscape: Boolean) {
        act?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
    LaunchedEffect(wide) { if (!wide) { delay(3000); act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
    DisposableEffect(Unit) {
        act?.awake(true)
        onDispose { act?.awake(false); act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    DisposableEffect(wide, reel) {
        act?.bars(hidden = wide, darkScreen = wide || reel)
        onDispose { act?.bars(hidden = false, darkScreen = false) }
    }
    if (wide) BackHandler { turn(false) }

    // One view for the player that moves between layouts without being rebuilt.
    val video = remember(engine) {
        movableContentOf<Modifier> { m ->
            if (engine != null) AndroidView(
                factory = { ctx -> FrameLayout(ctx).apply {
                    (engine.view.parent as? ViewGroup)?.removeView(engine.view)
                    addView(engine.view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                } },
                modifier = m,
            )
        }
    }

    if (wide) Row(Modifier.fillMaxSize().background(C0.ink).displayCutoutPadding()) {
        var chat by rememberSaveable { mutableStateOf(true) }
        if (chat) Column(Modifier.width(272.dp).fillMaxHeight().background(C0.white).imePadding().padding(24.dp, 16.dp, 24.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt("الشات", T.subtitle, Modifier.weight(1f))
                SmallButton("اخفيه", { chat = false })
            }
            Messages(ui, Modifier.weight(1f))
            Composer(tall = false)
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                video(Modifier.aspectRatio(now.shape, matchHeightConstraintsFirst = true))
                Overlay(ui, src, engine, now)
                RoundButton(Ic.shrink, "صغّر الشاشة", { turn(false) }, Modifier.align(Alignment.TopEnd).padding(16.dp), bg = C0.ink, fg = C0.white)
                if (!chat) RoundButton(Ic.chat, "ظهّر الشات", { chat = true }, Modifier.align(Alignment.TopStart).padding(16.dp), bg = C0.ink, fg = C0.white)
            }
            Row(Modifier.fillMaxWidth().padding(24.dp, 4.dp, 24.dp, 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlayPause(ui, 48)
                if (!reel) Bar(ui, now, Modifier.weight(1f))
            }
        }
    } else Column(Modifier.fillMaxSize().background(if (reel) C0.ink else C0.white).safeDrawingPadding()) {
        // While typing, the video and the chat share what the keyboard leaves; everything else steps aside.
        val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        if (!typing) Head(
            listOfNotNull(ui.snap?.member(0)?.name, ui.snap?.member(1)?.takeIf { !it.gone }?.name).joinToString(" و"), onLeave, dark = reel,
            sub = when {
                ui.offline -> "النت قطع عندك"
                ui.other == null || ui.other?.gone == true -> "الكود: ${ui.snap?.code.orEmpty()}"
                ui.other?.wait == "offline" -> "النت قطع عند ${ui.otherName}"
                else -> "إنتو الاتنين متصلين"
            },
            end = { SmallButton("اطلع", onLeave, bg = if (reel) C0.dim else C0.soft, fg = if (reel) C0.white else C0.ink) },
        )
        Box(
            Modifier.padding(top = if (typing) 0.dp else 16.dp).fillMaxWidth().then(if (reel) Modifier.weight(3f) else Modifier.aspectRatio(16f / 9f)).background(C0.ink),
            contentAlignment = Alignment.Center,
        ) {
            video(Modifier.aspectRatio(now.shape, matchHeightConstraintsFirst = now.shape < 16f / 9f))
            Overlay(ui, src, engine, now)
        }
        if (!typing) Column(Modifier.fillMaxWidth().background(C0.ink).padding(24.dp, if (reel) 4.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!reel) Bar(ui, now, Modifier.fillMaxWidth())
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(Ic.plus, "غيّر الفيديو", onPick, fg = C0.white)
                    if (!reel) Skip("-10", "رجّع 10 ثواني") { Core.act("seek", (now.at - 10).coerceAtLeast(0.0)) }
                    PlayPause(ui, 56)
                    if (!reel) Skip("+10", "قدّم 10 ثواني") { Core.act("seek", if (now.length > 0) (now.at + 10).coerceAtMost(now.length) else now.at + 10) }
                    RoundButton(Ic.expand, "كبّر الشاشة", { turn(true) }, fg = C0.white)
                }
            }
        }
        Messages(ui, Modifier.weight(1f).padding(horizontal = 24.dp), dark = reel)
        Composer(Modifier.padding(24.dp, 12.dp, 24.dp, 16.dp), dark = reel)
    }
}

private fun Activity.bars(hidden: Boolean, darkScreen: Boolean) {
    if (Build.VERSION.SDK_INT < 30) return
    val i = window.insetsController ?: return
    i.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (hidden) i.hide(SystemInsets.Type.systemBars()) else i.show(SystemInsets.Type.systemBars())
    val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    i.setSystemBarsAppearance(if (darkScreen) 0 else light, light)
}

@Composable
private fun PlayPause(ui: Ui, across: Int) {
    val on = ui.snap?.playing == true
    RoundButton(if (on) Ic.pause else Ic.play, if (on) "وقّف" else "شغّل", { Core.act(if (on) "pause" else "play") }, size = across.dp, bg = C0.blue, fg = C0.white, iconSize = 20.dp)
}

@Composable
private fun Skip(text: String, says: String, onClick: () -> Unit) =
    SmallButton(text, onClick, Modifier.semantics { contentDescription = says }, bg = C0.ink, fg = C0.white)

// ---- on top of the video ---------------------------------------------------------

@Composable
private fun Overlay(ui: Ui, src: Src, engine: Engine?, now: Now) {
    val other = ui.other
    when {
        engine == null -> Note(ui, "الفلم ما موجود عندك", "خلّي ${ui.otherName} يرسله ليك من \"فلم من جهازك\".")
        now.phase == Phase.Failed -> Note(ui, "الفيديو دا ما اشتغل", if (src.kind == "youtube") "صاحبه ممكن يكون مانع تشغيله برا يوتيوب. جرّبوا غيره." else "الموبايل ما قدر يشغّل نوع الملف دا.")
        now.count > 0 -> Column(
            Modifier.fillMaxSize().background(C0.ink.copy(alpha = .72f)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Txt("${now.count}", T.count, color = C0.white)
            Txt(if (now.byHand) "اضغط تشغيل على الريل لما العد يخلص" else "بيبدأ عندكم مع بعض", T.title, color = C0.white, align = TextAlign.Center)
        }
        ui.offline -> Note(ui, "النت قطع عندك", "بيكمّل براه أول ما يرجع", mine = true)
        other?.wait == "offline" && !other.gone -> Note(ui, "النت قطع عند ${other.name}", "وقّفنا الفيديو لحدي ما يرجع", action = "كمّل براي") { Core.goAlone() }
        ui.snap?.playing == true && now.phase == Phase.Loading && src.kind != "reel" -> Note(ui, "لحظة...", "الفيديو بيحمّل عندك", mine = true)
        ui.snap?.playing == true && (other?.wait == "load" || other?.wait == "buffer") -> Note(ui, "لحظة...", "الفيديو بيحمّل عند ${ui.otherName}")
    }
}

/** A white card with the two circles; the one with the problem is an empty ring. */
@Composable
private fun Note(ui: Ui, title: String, text: String, mine: Boolean = false, action: String? = null, onAction: () -> Unit = {}) {
    val badSlot = ui.sess?.slot?.let { if (mine) it else 1 - it } ?: 1
    Row(
        Modifier.padding(16.dp).widthIn(max = 336.dp).clip(RoundedCornerShape(24.dp)).background(C0.white).padding(20.dp, 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Seats(ui.snap?.member(0)?.name?.takeIf { badSlot != 0 }, ui.snap?.member(1)?.name?.takeIf { badSlot != 1 }, 40.dp)
        Column(Modifier.weight(1f, fill = false)) {
            Txt(title, T.subtitle)
            Txt(text, T.caption, color = C0.grey)
            if (action != null) SmallButton(action, onAction, Modifier.padding(top = 8.dp))
        }
    }
}

/**
 * The time bar with both people on it. Together while in step; apart when one is held up.
 * Time runs left to right here, as on every video player.
 */
@Composable
private fun Bar(ui: Ui, now: Now, modifier: Modifier) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var held by remember { mutableDoubleStateOf(-1.0) } // where we just let go, until the new position arrives
    val length = now.length
    val shown = drag?.let { it * length } ?: held.takeIf { it >= 0 } ?: now.at
    LaunchedEffect(held) { if (held >= 0) { delay(700); held = -1.0 } }
    val apart = ui.offline || (ui.other?.gone == false && ui.other?.wait != null)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Txt(timeText(shown), T.caption, color = C0.white)
        Canvas(
            Modifier.weight(1f).height(40.dp).semantics { contentDescription = "الدقيقة ${timeText(shown)} من ${timeText(length)}" }
                .pointerInput(length) {
                    if (length <= 0) return@pointerInput
                    awaitEachGesture {
                        val pad = 8.dp.toPx()
                        fun part(x: Float) = ((x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f)
                        val down = awaitFirstDown()
                        down.consume()
                        drag = part(down.position.x)
                        while (true) {
                            val e = awaitPointerEvent()
                            val p = e.changes.firstOrNull { it.id == down.id } ?: break
                            p.consume()
                            drag = part(p.position.x)
                            if (!p.pressed) {
                                held = drag!! * length
                                Core.act("seek", held)
                                break
                            }
                        }
                        drag = null
                    }
                }
        ) {
            val y = size.height / 2
            val r = 8.dp.toPx()
            val k = if (length > 0) (shown / length).toFloat().coerceIn(0f, 1f) else 0f
            val x = r + (size.width - 2 * r) * k
            val thin = 2.dp.toPx()
            drawRect(C0.grey, Offset(0f, y - thin / 2), Size(size.width, thin))
            drawRect(C0.white, Offset(0f, y - thin / 2), Size(x, thin))
            val mineBlue = ui.sess?.slot == 0
            val me = if (mineBlue) C0.blueOnDark else C0.pinkOnDark
            val them = if (mineBlue) C0.pinkOnDark else C0.blueOnDark
            fun head(cx: Float, color: Color, full: Boolean) {
                drawCircle(C0.ink, r, Offset(cx, y))
                if (full) drawCircle(color, r - thin, Offset(cx, y)) else drawCircle(color, r - thin / 2, Offset(cx, y), style = Stroke(thin))
            }
            if (ui.other?.gone == false) head((x - if (apart) 20.dp.toPx() else 10.dp.toPx()).coerceAtLeast(r), them, !apart)
            head(x, me, true)
        }
        Txt(if (length > 0) timeText(length) else "--:--", T.caption, color = C0.pale)
    }
}

// ---- chat ------------------------------------------------------------------------

@Composable
private fun Messages(ui: Ui, modifier: Modifier, dark: Boolean = false) {
    val state = rememberLazyListState()
    val list = ui.msgs
    LaunchedEffect(list.size) { if (list.isNotEmpty()) state.animateScrollToItem(0) }
    LazyColumn(
        modifier.fillMaxWidth(), state, reverseLayout = true, contentPadding = PaddingValues(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (list.any { it.id == 0L } && ui.offline) item {
            Txt("بتصل أول ما النت يرجع", T.caption, color = if (dark) C0.pale else C0.grey)
        }
        items(list.indices.reversed().toList(), key = { list[it].cid }) { i ->
            val m = list[i]
            val mine = m.slot == ui.sess?.slot
            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.Start else Alignment.End) {
                if (!mine && (i == 0 || list[i - 1].slot != m.slot))
                    Txt(ui.snap?.member(m.slot)?.name.orEmpty(), T.caption, Modifier.padding(horizontal = 16.dp), color = if (dark) C0.pale else C0.grey, lines = 1)
                Box(Modifier.widthIn(max = 256.dp)) { Bubble(m.body, mine, dark, faded = m.id == 0L) }
            }
        }
    }
}

@Composable
private fun Composer(modifier: Modifier = Modifier, dark: Boolean = false, tall: Boolean = true) {
    var text by rememberSaveable { mutableStateOf("") }
    val send: () -> Unit = { if (text.isNotBlank()) { Core.say(text); text = "" } }
    val h = if (tall) 56 else 48
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Field(
            text, { text = it.take(1000) }, "اكتب رسالة", Modifier.weight(1f), dark = dark, style = T.body, height = h.dp,
            keyboard = KeyboardOptions(imeAction = ImeAction.Send), onDone = send,
        )
        RoundButton(Ic.send, "أرسل", send, size = h.dp, bg = C0.pink, fg = C0.white)
    }
}
