package com.ghunja.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets as SystemInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

tailrec fun Context.activity(): ComponentActivity? = when (this) {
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
    var raw by mutableStateOf(false)
    var ad by mutableStateOf(false)
    var login by mutableStateOf(false)
    var touched by mutableIntStateOf(0) // counts touches on the controls, so they stay while in use
}

/** Names and colours for the talk, from whatever is known so far. */
fun Ui.voices(): Voices {
    val mine = sess?.slot ?: 0
    val known = snap?.members.orEmpty().associate { it.slot to it.name }
    return Voices(mine, blueSlot()) { known[it] ?: if (it == mine) name else otherName }
}

private enum class Tab { Talk, Pick }

/** What the room needs from the session around it. */
class Doors(
    val leave: () -> Unit, val youtube: () -> Unit, val insta: () -> Unit, val film: () -> Unit,
    val wholeFilm: () -> Unit, val share: (String) -> Unit, val wishes: () -> Unit,
)

/**
 * The session is a room: a screen on the far wall, a sofa, and the backs of two heads above it.
 * Whatever is being watched changes the screen; the two people and their talk stay where they are.
 */
@Composable
fun Room(ui: Ui, doors: Doors, covered: Boolean) {
    val c = LocalContext.current
    val act = remember(c) { c.activity() }
    val src = ui.snap?.src
    val live = src?.live
    val mine = src != null && src.by == ui.sess?.slot
    val alone = ui.other?.gone != false
    val wide = src != null && LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Instagram and the shared screen have no time bar: the one who shares them holds the wheel.
    val free = live != null && !live.isFilm
    val now = remember(src?.id) { Now() }
    val job by Films.job.collectAsState()
    val here = src?.kind != "film" || remember(src.ref, job?.stage) { Films.playable(src.ref) != null }
    val engine = remember(src?.id, here) { src?.let { engineFor(c, it, ui.snap?.let { s -> Core.position(s) } ?: 0.0) } }
    val voices = remember(ui.snap?.members, ui.name) { ui.voices() }
    var reply by remember { mutableStateOf<Msg?>(null) }
    val steer = src != null && !free && !now.raw // taps on the picture are ours, unless YouTube has something to press on it
    var tab by rememberSaveable(src?.id, alone) { mutableStateOf(if (src == null && !alone) Tab.Pick else Tab.Talk) }

    DisposableEffect(engine) { onDispose { engine?.release() } }
    LaunchedEffect(engine) {
        if (engine != null && src != null) drive(engine, src.id) { at, count ->
            now.at = at
            now.length = engine.duration()
            now.count = count
            now.phase = engine.phase
            now.shape = engine.shape
            now.raw = engine.raw
            now.ad = engine.ad
            now.login = engine.login
        }
    }

    // The button holds landscape until it is pressed again; back upright, turning the phone works as usual.
    fun turn(landscape: Boolean) {
        act?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
    LaunchedEffect(wide) { if (!wide) { delay(3000); act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
    DisposableEffect(src != null) {
        act?.awake(src != null)
        onDispose { act?.awake(false); act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    DisposableEffect(wide, covered) { // a white page may be open on top of the room
        act?.bars(hidden = wide && !covered, darkTop = !covered, darkBottom = wide && !covered)
        onDispose { act?.bars(hidden = false, darkTop = false, darkBottom = false) }
    }
    if (wide) BackHandler { turn(false) }

    // One view for the player that moves between layouts without being rebuilt.
    val video = remember(engine) {
        movableContentOf<Modifier> { m -> if (engine != null) Held(engine.view, m) }
    }

    if (wide && src != null) Row(Modifier.fillMaxSize().background(C0.ink).displayCutoutPadding()) {
        var chat by rememberSaveable { mutableStateOf(true) }
        var shown by remember { mutableStateOf(true) }
        val playing = ui.snap?.playing == true
        LaunchedEffect(shown, playing, now.touched) { if (shown && steer && playing) { delay(3500); shown = false } }
        val side = (LocalConfiguration.current.screenWidthDp * .34f).dp.coerceIn(240.dp, 360.dp)
        Show(chat, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
            Column(Modifier.width(side).fillMaxHeight().background(C0.white).imePadding().padding(16.dp, 8.dp, 16.dp, 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Heads(ui, 40.dp, C0.white)
                    Spacer(Modifier.weight(1f))
                    RoundButton(Ic.close, "اخفي الشات", { chat = false }, fg = C0.grey, iconSize = 20.dp)
                }
                Talk(ui.msgs, voices, Modifier.weight(1f), ui.typing, ui.offline, { reply = it }, { Core.heart(it) })
                Composer(voices, reply, { reply = null }, Modifier.padding(top = 8.dp))
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                video(if (engine is LiveWeb) Modifier.fillMaxSize() else Modifier.aspectRatio(now.shape, matchHeightConstraintsFirst = true))
                if (steer) Taps(now) { shown = !shown }
                Overlay(ui, src, engine, now, mine, doors)
                if (steer) Show(shown, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                    Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, C0.ink.copy(alpha = .9f)))).padding(24.dp, 24.dp, 24.dp, 12.dp)) {
                        Bar(ui, now, Modifier.fillMaxWidth())
                        Buttons(ui, now, 52.dp)
                    }
                }
                Burst(ui.pulses, C0.heart, Modifier.align(Alignment.BottomCenter).size(320.dp, 220.dp))
                Show(shown || !steer, Modifier.align(Alignment.TopEnd)) { RoundButton(Ic.shrink, "صغّر الشاشة", { turn(false) }, Modifier.padding(12.dp), bg = C0.ink, fg = C0.white) }
                Show(!chat && (shown || !steer), Modifier.align(Alignment.TopStart)) { RoundButton(Ic.chat, "ظهّر الشات", { chat = true }, Modifier.padding(12.dp), bg = C0.ink, fg = C0.white) }
            }
            if (!free && !steer) Row(
                Modifier.fillMaxWidth().padding(20.dp, 0.dp, 20.dp, 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlayPause(ui, 44.dp)
                Bar(ui, now, Modifier.weight(1f))
            }
        }
    } else Column(Modifier.fillMaxSize().background(C0.ink).statusBarsPadding().displayCutoutPadding()) {
        // While typing, the video and the chat share what the keyboard leaves; everything else steps aside.
        val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        // Upright pictures need the height, so there the sofa shrinks to the last few words.
        val tall = src != null && (live?.mode == LiveRef.INSTA || (free && !mine && now.shape < 1f))
        Show(!typing, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) { TopBar(ui, src, mine, free, doors.leave) { turn(true) } }
        Box(
            Modifier.padding(horizontal = if (engine is LiveWeb) 0.dp else 12.dp).fillMaxWidth()
                .then(if (tall) Modifier.weight(1f) else Modifier.aspectRatio(16f / 9f)).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (src == null) EmptyStage(ui, alone)
            else {
                video(
                    if (engine is LiveWeb) Modifier.fillMaxSize()
                    else Modifier.aspectRatio(now.shape, matchHeightConstraintsFirst = tall || now.shape < 16f / 9f)
                )
                if (steer) Taps(now) { Core.act(if (ui.snap?.playing == true) "pause" else "play") }
                Overlay(ui, src, engine, now, mine, doors)
                if (live != null && live.mode != LiveRef.PIECES && now.phase != Phase.Loading && !(mine && free)) LiveMark(Modifier.align(Alignment.TopStart).padding(12.dp))
            }
            if (engine !is LiveWeb) Corners(20.dp)
        }
        Show(src != null && !free && !typing, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            // A short phone keeps its height for the talk: one row there, two elsewhere.
            if (LocalConfiguration.current.screenHeightDp < 700) Row(
                Modifier.fillMaxWidth().padding(16.dp, 4.dp, 20.dp, 0.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlayPause(ui, 44.dp)
                Bar(ui, now, Modifier.weight(1f))
            } else Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Bar(ui, now, Modifier.fillMaxWidth())
                Buttons(ui, now, 52.dp)
            }
        }
        Sofa(ui, src != null, alone, tab, { tab = it }, Modifier.padding(top = if (typing) 4.dp else 8.dp).then(if (tall) Modifier else Modifier.weight(1f))) {
            val space = if (tall) Modifier.height(if (tab == Tab.Pick) 340.dp else 128.dp) else Modifier.weight(1f)
            Crossfade(tab, space, tween(180), label = "tab") { t ->
                when {
                    t == Tab.Pick -> Picker(ui, doors, Modifier.fillMaxSize())
                    alone && src == null -> Invite(ui, Modifier.fillMaxSize())
                    else -> Column(Modifier.fillMaxSize()) {
                        if (alone) InviteLine(ui)
                        Talk(ui.msgs, voices, Modifier.weight(1f).padding(horizontal = 16.dp), ui.typing, ui.offline, { reply = it }, { Core.heart(it) }) { FirstWords(ui) }
                    }
                }
            }
            if (tab == Tab.Talk && !(alone && src == null)) Composer(voices, reply, { reply = null }, Modifier.padding(16.dp, 6.dp, 16.dp, 12.dp))
        }
    }
}

/** Shows an ordinary Android view that somebody else made and keeps. */
@Composable
fun Held(view: View, modifier: Modifier) = AndroidView(
    factory = { ctx ->
        FrameLayout(ctx).apply {
            (view.parent as? ViewGroup)?.removeView(view)
            addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
    },
    modifier = modifier,
)

fun whatIsOn(ui: Ui, src: Src): String = when {
    src.title.isNotEmpty() -> src.title
    src.kind == "youtube" -> "فيديو يوتيوب"
    else -> "فيديو"
}

// ---- the room ----------------------------------------------------------------------

@Composable
private fun TopBar(ui: Ui, src: Src?, mine: Boolean, free: Boolean, onLeave: () -> Unit, onWide: () -> Unit) {
    val secret by Insta.secret.collectAsState()
    Row(
        Modifier.fillMaxWidth().padding(8.dp, 6.dp, 12.dp, 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RoundButton(Ic.back, me("اطلع من الجلسة", "اطلعي من الجلسة"), onLeave, fg = C0.white)
        Column(Modifier.weight(1f)) {
            Txt(if (src == null) "جلستنا" else whatIsOn(ui, src), T.subtitle, color = C0.white, lines = 1)
            val sub = when {
                src == null -> "الكود: ${ui.snap?.code.orEmpty()}"
                src.live == null -> "شغّال عندكم الاتنين مع بعض"
                mine && src.live?.mode == LiveRef.INSTA && secret -> "صفحة الدخول ما بتظهر لـ${ui.otherName}"
                mine -> "من موبايلك لـ${ui.otherName}"
                else -> "من موبايل ${ui.otherName}"
            }
            Txt(sub, T.caption, color = C0.pale, lines = 1)
        }
        if (src != null) {
            if (mine && free) SmallButton(me("وقّف", "وقّفي"), { Screen.end(); Core.clearSrc() }, bg = C0.pink, fg = C0.white)
            else RoundButton(Ic.expand, me("كبّر الشاشة", "كبّري الشاشة"), onWide, fg = C0.white)
        }
    }
}

/** The screen before anything is on it. */
@Composable
private fun EmptyStage(ui: Ui, alone: Boolean) = Box(Modifier.fillMaxSize()) {
    Scene(Modifier.fillMaxSize(), live = true)
    Column(Modifier.align(Alignment.TopStart).padding(20.dp, 18.dp).widthIn(max = 220.dp)) {
        Txt(if (alone) (when (ui.name) { Us.HIM -> "في انتظار ${Us.HER}"; Us.HER -> "في انتظار ${Us.HIM}"; else -> "في انتظار الزول المعاك" }) else "نحضر شنو؟", T.title, color = C0.white)
        Txt(if (alone) me(them("أول ما يدخل بيقعد جنبك", "أول ما تدخل بتقعد جنبك"), "أول ما يدخل بيقعد جنبك") else Lines.hello(ui.name, ui.snap?.code.hashCode().toLong()), T.caption, color = C0.blueTint)
    }
}

/** Before the first message. */
@Composable
private fun FirstWords(ui: Ui) = Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Box(Modifier.size(150.dp, 84.dp).clip(RoundedCornerShape(24.dp)).background(C0.dim), contentAlignment = Alignment.BottomCenter) { Snacks(Modifier.size(130.dp, 78.dp)) }
    Txt("أول كلمة عليك", T.label, color = C0.grey)
}

/** A video draws beneath the window and cannot be rounded itself, so the wall is painted over its corners. */
@Composable
private fun Corners(r: Dp) = Canvas(Modifier.fillMaxSize()) {
    val p = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(-1f, -1f, size.width + 1f, size.height + 1f))
        addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r.toPx())))
    }
    drawPath(p, C0.ink)
}

@Composable
private fun LiveMark(modifier: Modifier) = Row(
    modifier.clip(RoundedCornerShape(12.dp)).background(C0.ink.copy(alpha = .72f)).padding(10.dp, 2.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    Box(Modifier.size(6.dp).clip(CircleShape).background(C0.pinkOnDark))
    Txt("مباشر", T.caption, color = C0.white)
}

/** The two heads above the back of the sofa, and the white sheet below it with their talk or the choices. */
@Composable
private fun Sofa(ui: Ui, on: Boolean, alone: Boolean, tab: Tab, onTab: (Tab) -> Unit, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) = Box(modifier.fillMaxWidth()) {
    Burst(ui.pulses, C0.heart, Modifier.align(Alignment.TopCenter).offset(y = (-150).dp).size(280.dp, 170.dp))
    Burst(ui.loved, C0.heart, Modifier.align(Alignment.TopCenter).offset(y = (-110).dp).size(200.dp, 130.dp))
    Heads(ui, 56.dp, C0.ink, Modifier.align(Alignment.TopCenter), lift = 14.dp)
    Column(
        Modifier.padding(top = 40.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(C0.white)
            .navigationBarsPadding().imePadding(),
    ) {
        val hinted = remember(ui.sess?.token, ui.pulses) { Core.prefs.getBoolean("pulsed", false) }
        Row(Modifier.fillMaxWidth().padding(8.dp, 2.dp), verticalAlignment = Alignment.CenterVertically) {
            TabName(if (alone && !on) "الدعوة" else "الشات", tab == Tab.Talk) { onTab(Tab.Talk) }
            Txt(
                when {
                    ui.offline -> "النت قطع عندك"
                    alone -> me("لسه براك", "لسه براكي")
                    ui.other?.wait == "offline" -> "النت قطع عند ${ui.otherName}"
                    !hinted -> me("اضغط على راس ${ui.otherName}", "اضغطي على راس ${ui.otherName}")
                    else -> me("إنت و${ui.otherName}", "إنتي و${ui.otherName}")
                }, T.caption, Modifier.weight(1f), color = C0.grey, align = TextAlign.Center, lines = 1,
            )
            TabName(if (on) me("غيّر الفيديو", "غيّري الفيديو") else "نحضر شنو؟", tab == Tab.Pick) { onTab(Tab.Pick) }
        }
        content()
    }
}

@Composable
private fun TabName(text: String, on: Boolean, onClick: () -> Unit) = Column(
    Modifier.tap(role = Role.Tab, onClick = onClick).height(48.dp).padding(horizontal = 14.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
) {
    Txt(text, T.label, color = if (on) C0.ink else C0.grey, lines = 1)
    val w by animateFloatAsState(if (on) 1f else 0f, tween(180), label = "tab")
    Box(Modifier.padding(top = 2.dp).size((22 * w).dp, 3.dp).clip(RoundedCornerShape(2.dp)).background(C0.blue))
}

/** Both heads, mine on the right where my messages are. */
@Composable
fun Heads(ui: Ui, across: Dp, ring: Color, modifier: Modifier = Modifier, lift: Dp = 0.dp) {
    val c = LocalContext.current
    val mine = ui.sess?.slot ?: 0
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(across / 7)) {
        for (slot in listOf(mine, 1 - mine)) Sitter(ui, slot, slot == mine, across, ring, lift) { invite(c, ui) }
    }
}

/**
 * One head. It bobs when that person says something, fades when their network is gone, and is a dashed ring while the seat is free.
 * Tapping the other one's head sends a heartbeat, and both phones show it.
 */
@Composable
private fun Sitter(ui: Ui, slot: Int, mine: Boolean, across: Dp, ring: Color, lift: Dp, onInvite: () -> Unit) {
    val m = ui.snap?.member(slot)?.takeIf { !it.gone }
    val name = m?.name ?: ui.name.takeIf { mine }
    val blue = slot == ui.blueSlot()
    val said = ui.msgs.lastOrNull { it.slot == slot }?.cid
    var heard by remember { mutableStateOf(said) }
    var sent by remember { mutableIntStateOf(0) }
    val up = remember { Animatable(0f) }
    val beat = remember { Animatable(1f) }
    val beats = if (mine) 0 else ui.pulses + sent
    var felt by remember { mutableIntStateOf(beats) }
    LaunchedEffect(said) {
        if (said != heard) {
            heard = said
            up.animateTo(-10f, tween(120))
            up.animateTo(0f, spring(dampingRatio = .35f, stiffness = 400f))
        }
    }
    LaunchedEffect(beats) {
        if (beats != felt) {
            felt = beats
            repeat(2) { beat.animateTo(1.16f, tween(90)); beat.animateTo(1f, tween(120)); beat.animateTo(1.22f, tween(100)); beat.animateTo(1f, tween(300)) }
        }
    }
    val gone = m?.wait == "offline" || (ui.offline && mine)
    val color = if (blue) C0.blueOnDark else C0.pinkOnDark
    Box(Modifier.offset(y = up.value.dp).size(across), contentAlignment = Alignment.Center) {
        if (!mine) Ripple(beats, color, Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize().graphicsLayer { scaleX = beat.value; scaleY = beat.value }.alpha(if (gone) .4f else 1f).then(
                when {
                    name == null -> Modifier.tap(me("ادعو زول", "ادعي زول"), onClick = onInvite)
                    mine -> Modifier
                    else -> Modifier.tap(me("أرسل نبضة لـ$name", "أرسلي نبضة لـ$name")) {
                        if (Core.pulse()) sent++ else Core.toast(them("$name ما قاعد هنا هسي.", "$name ما قاعدة هنا هسي."))
                    }
                }
            ),
            contentAlignment = Alignment.Center,
        ) {
            Seat(name, blue, across, ring = ring, lift = lift)
            if (name == null) Icon(Ic.plus, color, 20.dp, Modifier.padding(bottom = lift))
        }
    }
}

fun Activity.bars(hidden: Boolean, darkTop: Boolean, darkBottom: Boolean) {
    if (Build.VERSION.SDK_INT < 30) return
    val i = window.insetsController ?: return
    i.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (hidden) i.hide(SystemInsets.Type.systemBars()) else i.show(SystemInsets.Type.systemBars())
    val top = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
    val bottom = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    i.setSystemBarsAppearance((if (darkTop) 0 else top) or (if (darkBottom) 0 else bottom), top or bottom)
}

/** Play or pause, with a ring that turns while either phone is still loading. */
@Composable
private fun PlayPause(ui: Ui, across: Dp) {
    val on = ui.snap?.playing == true
    val wait = on && ui.snap?.running == false
    Box(contentAlignment = Alignment.Center) {
        if (wait) {
            val turn by rememberInfiniteTransition(label = "wait").animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "wait")
            Canvas(Modifier.size(across + 12.dp)) { drawArc(C0.noodle, turn, 100f, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round)) }
        }
        Box(
            Modifier.size(across).tap(if (on) me("وقّف", "وقّفي") else me("شغّل", "شغّلي")) { Core.act(if (on) "pause" else "play") }.clip(CircleShape).background(C0.blue),
            contentAlignment = Alignment.Center,
        ) { Crossfade(on, Modifier, tween(140), label = "play") { Icon(if (it) Ic.pause else Ic.play, C0.white, across * .38f) } }
    }
}

/** Back ten, play, forward ten. */
@Composable
private fun Buttons(ui: Ui, now: Now, across: Dp) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        Jump(Ic.replay, me("رجّع 10 ثواني", "رجّعي 10 ثواني")) { skip(now, -10) }
        PlayPause(ui, across)
        Jump(Ic.forward, me("قدّم 10 ثواني", "قدّمي 10 ثواني")) { skip(now, 10) }
    }
}

private fun skip(now: Now, by: Int) {
    now.touched++
    val to = (now.at + by).coerceAtLeast(0.0)
    Core.act("seek", if (now.length > 0) to.coerceAtMost(now.length) else to)
}

/** The arrow swings the way the film goes. */
@Composable
private fun Jump(icon: ImageVector, says: String, onClick: () -> Unit) {
    val turn = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(52.dp).tap(says) {
            onClick()
            scope.launch { turn.snapTo(if (icon === Ic.forward) -40f else 40f); turn.animateTo(0f, spring(dampingRatio = .5f, stiffness = 300f)) }
        }, contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.graphicsLayer { rotationZ = -turn.value }) { Icon(icon, C0.white, 36.dp) }
        Txt("10", T.caption.merge(TextStyle(fontSize = 10.sp, lineHeight = 12.sp, fontWeight = T.title.fontWeight)), Modifier.padding(top = 1.dp), color = C0.white)
    }
}

/** Taps on our own picture: once for [onTap], twice on a side to jump ten seconds that way. */
@Composable
private fun Taps(now: Now, onTap: () -> Unit) {
    val tap by rememberUpdatedState(onTap)
    var side by remember { mutableIntStateOf(0) }
    LaunchedEffect(side, now.touched) { if (side != 0) { delay(600); side = 0 } }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { val s = if (it.x < size.width / 2) -1 else 1; side = s; skip(now, 10 * s) }, onTap = { now.touched++; tap() })
        }) {
            for (s in listOf(-1, 1)) Show(side == s, Modifier.align(if (s < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(28.dp)) {
                Txt(if (s < 0) "-10" else "+10", T.title, Modifier.clip(CircleShape).background(C0.ink.copy(alpha = .7f)).padding(16.dp, 12.dp), color = C0.white)
            }
        }
    }
}

// ---- on top of the video ---------------------------------------------------------

@Composable
private fun Overlay(ui: Ui, src: Src, engine: Engine?, now: Now, mine: Boolean, doors: Doors) {
    val other = ui.other
    val live = src.live
    val line by Line.state.collectAsState()
    val sharing by Screen.mode.collectAsState()
    val name = ui.otherName
    val with = other != null && !other.gone
    val holding = with && ui.snap?.playing == true && other?.skip != true && (other?.wait == "load" || other?.wait == "buffer" || other?.wait == "stuck")
    var long by remember(src.id) { mutableStateOf(false) } // waited long enough to be offered a way out
    LaunchedEffect(src.id, holding) { long = false; if (holding) { delay(12_000); long = true } }
    val goOn = me(them("ابدا وهو يلحق", "ابدا وهي تلحق"), "ابدي وهو يلحق")
    when {
        engine == null && live != null -> Note(ui, "الفلم ما لقيناه", "ممكن يكون اتنقل أو اتمسح من موبايلك.", mine = true, action = me("اختاره تاني", "اختاريه تاني"), onAction = doors.film)
        engine == null -> Note(ui, "الفلم ما موجود عندك", them("خلّي $name يشغّله مباشر أو يرسله.", "خلّي $name تشغّله مباشر أو ترسله."))
        now.phase == Phase.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { // leaves YouTube's own words readable
            Note(ui, "الفيديو دا ما اشتغل", engine.trouble.ifEmpty { "الموبايل ما قدر يشغّل نوع الملف دا." }, mine = true)
        }
        live != null && !live.isFilm && mine -> when {
            sharing != live.mode -> Note(ui, "المشاركة وقفت", them("$name ما شايف حاجة هسي.", "$name ما شايفة حاجة هسي."), action = me("شارك تاني", "شاركي تاني")) { doors.share(live.mode) }
            live.mode == LiveRef.SCREEN -> Shared(name, with, line == Line.State.On)
            with && line != Line.State.On -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { Whisper("بنوصّل الصورة لـ$name...") }
        }
        now.count > 0 && live == null -> Column(
            Modifier.fillMaxSize().background(C0.ink.copy(alpha = .72f)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Txt("${now.count}", T.count, color = C0.white)
            Txt("بيبدأ عندكم مع بعض", T.title, color = C0.white, align = TextAlign.Center)
        }
        ui.offline -> Note(ui, "النت قطع عندك", "بيكمّل براه أول ما يرجع", mine = true)
        other?.wait == "offline" && !other.gone -> Note(ui, "النت قطع عند ${other.name}", "وقّفنا الفيديو لحدي ما يرجع", action = "كمّل براي") { Core.goAlone() }
        live != null && !mine && now.phase != Phase.Ready -> when {
            live.mode == LiveRef.PIECES -> Note(ui, "لحظة...", if (now.phase == Phase.Loading) "الفلم جاي عن طريق السيرفر، أول مرة بياخد شوية" else "بنجيب الباقي من الفلم", mine = true)
            line == Line.State.Blocked && live.isFilm -> Note(ui, "لحظة...", "الطريق المباشر مقفول، بنجيب الفلم عن طريق السيرفر", mine = true)
            line == Line.State.Blocked -> Note(ui, "الصورة ما قادرة تصل", "شبكة واحد فيكم مانعاها. لسه بنحاول، ولو في واي فاي جرّبوه.", mine = true)
            else -> Note(ui, "لحظة...", "بنوصّل الصورة من $name", mine = true)
        }
        now.login -> Note(ui, "يوتيوب طالب تسجيل دخول", "مرة واحدة بس، وبعدها بيشتغل عادي.", mine = true, action = me("سجّل الدخول", "سجّلي الدخول"), onAction = doors.youtube)
        // YouTube's picture stays in sight and in reach: it may show an advert, or its own play button.
        now.ad -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Whisper(me("إعلان من يوتيوب، تخطّاه أول ما يظهر الزر", "إعلان من يوتيوب، تخطّيه أول ما يظهر الزر")) }
        src.kind == "youtube" && ui.snap?.playing == true && now.phase == Phase.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { Whisper(Lines.loading(src.id.hashCode().toLong())) }
        ui.snap?.playing == true && now.phase == Phase.Loading -> Note(ui, "لحظة...", Lines.loading(src.id.hashCode().toLong()), mine = true)
        holding && other?.wait == "stuck" -> Note(ui, if (live != null) "الصورة ما وصلت $name" else "الفيديو ما فتح عند $name", "لسه بنحاول هناك. تقدروا تنتظروا أو تبدوا.", action = goOn) { Core.startNow() }
        holding && long -> Note(ui, "منتظرين $name", if (live != null) "الصورة لسه في الطريق" else "الفيديو لسه بيحمّل هناك", action = goOn) { Core.startNow() }
        holding -> Note(ui, "لحظة...", if (live != null) "بنوصّل الصورة لـ$name" else "الفيديو بيحمّل عند $name")
    }
}

/** What the sharing person sees here while their whole screen is the show. */
@Composable
private fun Shared(name: String, with: Boolean, on: Boolean) = Column(
    Modifier.fillMaxSize().background(C0.dim).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
) {
    Icon(Ic.screen, C0.white, 32.dp)
    Txt(if (!with) "شاشتك جاهزة" else if (on) them("$name شايف شاشتك", "$name شايفة شاشتك") else "بنوصّل شاشتك لـ$name", T.title, color = C0.white, align = TextAlign.Center)
    Txt(
        if (Screen.hasSound) me("افتح أي تطبيق وهو بيحضر معاك. الرسايل بتجيك إشعار.", "افتحي أي تطبيق وهو بيحضر معاكي. الرسايل بتجيكي إشعار.") else "الصورة بس بدون صوت، عشان إذن المايكروفون مقفول.",
        T.caption, color = C0.pale, align = TextAlign.Center,
    )
}

@Composable
private fun Whisper(text: String) =
    Txt(text, T.caption, Modifier.padding(16.dp).clip(RoundedCornerShape(16.dp)).background(C0.ink).padding(16.dp, 6.dp), color = C0.white)

/** A white card with the two circles; the one with the problem is an empty ring. */
@Composable
private fun Note(ui: Ui, title: String, text: String, mine: Boolean = false, action: String? = null, onAction: () -> Unit = {}) {
    val badSlot = ui.sess?.slot?.let { if (mine) it else 1 - it } ?: 1
    Row(
        Modifier.padding(16.dp).widthIn(max = 336.dp).clip(RoundedCornerShape(24.dp)).background(C0.white).padding(20.dp, 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val b = ui.blueSlot()
        fun name(slot: Int) = ui.snap?.member(slot)?.name?.takeIf { badSlot != slot }
        Seats(name(b), name(1 - b), 40.dp)
        Column(Modifier.weight(1f, fill = false)) {
            Txt(title, T.subtitle)
            Txt(text, T.caption, color = C0.grey)
            if (action != null) SmallButton(action, onAction, Modifier.padding(top = 8.dp))
        }
    }
}

/**
 * The time bar with both people on it. Together while in step; apart when one is held up.
 * It thickens under the finger and says where you are about to land. Time runs left to right here, as on every video player.
 */
@Composable
private fun Bar(ui: Ui, now: Now, modifier: Modifier) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var held by remember { mutableDoubleStateOf(-1.0) } // where we just let go, until the new position arrives
    val length = now.length
    val shown = drag?.let { it * length } ?: held.takeIf { it >= 0 } ?: now.at
    LaunchedEffect(held) { if (held >= 0) { delay(700); held = -1.0 } }
    val apart by animateFloatAsState(if (ui.offline || (ui.other?.gone == false && ui.other?.wait != null)) 20f else 9f, tween(300), label = "apart")
    val grip by animateFloatAsState(if (drag != null) 1f else 0f, tween(140), label = "grip")
    val mineBlue = ui.sess?.slot == ui.blueSlot()
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Txt(timeText(shown), T.caption, color = C0.white)
        BoxWithConstraints(Modifier.weight(1f).height(40.dp)) {
            val part = if (length > 0) (shown / length).toFloat().coerceIn(0f, 1f) else 0f
            Canvas(
                Modifier.fillMaxSize().semantics { contentDescription = "الدقيقة ${timeText(shown)} من ${timeText(length)}" }
                    .pointerInput(length) {
                        if (length <= 0) return@pointerInput
                        awaitEachGesture {
                            val pad = 9.dp.toPx()
                            fun part(x: Float) = ((x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f)
                            val down = awaitFirstDown()
                            down.consume()
                            drag = part(down.position.x)
                            while (true) {
                                val e = awaitPointerEvent()
                                val p = e.changes.firstOrNull { it.id == down.id } ?: break
                                p.consume()
                                now.touched++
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
                val r = 9.dp.toPx()
                val x = r + (size.width - 2 * r) * part
                val thick = (4f + 4f * grip).dp.toPx()
                drawLine(C0.dim, Offset(thick / 2, y), Offset(size.width - thick / 2, y), thick, StrokeCap.Round)
                drawLine(C0.white, Offset(thick / 2, y), Offset(x.coerceAtLeast(thick / 2 + 1f), y), thick, StrokeCap.Round)
                fun head(cx: Float, color: Color, full: Boolean, big: Float) {
                    drawCircle(C0.ink, r * big + 1.5.dp.toPx(), Offset(cx, y))
                    if (full) drawCircle(color, r * big, Offset(cx, y)) else drawCircle(color, r * big - 1.dp.toPx(), Offset(cx, y), style = Stroke(2.dp.toPx()))
                }
                if (ui.other?.gone == false) head((x - apart.dp.toPx()).coerceAtLeast(r), if (mineBlue) C0.pinkOnDark else C0.blueOnDark, apart < 14f, 1f)
                head(x, if (mineBlue) C0.blueOnDark else C0.pinkOnDark, true, 1f + .25f * grip)
            }
            if (drag != null) Box(Modifier.offset(x = (maxWidth - 64.dp) * part, y = (-26).dp).size(64.dp, 28.dp).clip(RoundedCornerShape(14.dp)).background(C0.white), contentAlignment = Alignment.Center) {
                Txt(timeText(shown), T.label)
            }
        }
        Txt(if (length > 0) timeText(length) else "--:--", T.caption, color = C0.pale)
    }
}
