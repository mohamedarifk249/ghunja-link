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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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
}

private enum class Tab { Talk, Pick }

/** What the room needs from the session around it. */
class Doors(
    val leave: () -> Unit, val youtube: () -> Unit, val insta: () -> Unit, val film: () -> Unit,
    val wholeFilm: () -> Unit, val share: (String) -> Unit,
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
    val free = live != null && live.mode != LiveRef.FILM
    val now = remember(src?.id) { Now() }
    val job by Films.job.collectAsState()
    val here = src?.kind != "film" || remember(src.ref, job?.stage) { Films.playable(src.ref) != null }
    val engine = remember(src?.id, here) { src?.let { engineFor(c, it, ui.snap?.let { s -> Core.position(s) } ?: 0.0) } }
    var tab by rememberSaveable(src?.id, alone) { mutableStateOf(if (src == null && !alone) Tab.Pick else Tab.Talk) }

    DisposableEffect(engine) { onDispose { engine?.release() } }
    LaunchedEffect(engine) {
        if (engine != null && src != null) drive(engine, src.id) { at, count ->
            now.at = at
            now.length = engine.duration()
            now.count = count
            now.phase = engine.phase
            now.shape = engine.shape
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
        if (chat) Column(
            Modifier.width(272.dp).fillMaxHeight().background(C0.white).imePadding().padding(20.dp, 12.dp, 20.dp, 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Seats(ui.snap.member(0)?.name, ui.snap.member(1)?.takeIf { !it.gone }?.name, 32.dp)
                Spacer(Modifier.weight(1f))
                SmallButton("اخفي الشات", { chat = false })
            }
            Messages(ui, Modifier.weight(1f))
            Composer(tall = false)
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                video(if (engine is LiveWeb) Modifier.fillMaxSize() else Modifier.aspectRatio(now.shape, matchHeightConstraintsFirst = true))
                Overlay(ui, src, engine, now, mine, doors)
                RoundButton(Ic.shrink, "صغّر الشاشة", { turn(false) }, Modifier.align(Alignment.TopEnd).padding(16.dp), bg = C0.ink, fg = C0.white)
                if (!chat) RoundButton(Ic.chat, "ظهّر الشات", { chat = true }, Modifier.align(Alignment.TopStart).padding(16.dp), bg = C0.ink, fg = C0.white)
            }
            if (!free) Row(
                Modifier.fillMaxWidth().padding(24.dp, 4.dp, 24.dp, 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlayPause(ui, 48)
                Bar(ui, now, Modifier.weight(1f))
            }
        }
    } else Column(Modifier.fillMaxSize().background(C0.ink).statusBarsPadding().displayCutoutPadding()) {
        // While typing, the video and the chat share what the keyboard leaves; everything else steps aside.
        val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        // Upright pictures need the height, so there the sofa shrinks to the last few words.
        val tall = src != null && (live?.mode == LiveRef.INSTA || (free && !mine && now.shape < 1f))
        if (!typing) TopBar(ui, src, mine, free, doors.leave) { turn(true) }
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
                Overlay(ui, src, engine, now, mine, doors)
                if (live != null && now.phase != Phase.Loading && !(mine && live.mode == LiveRef.SCREEN)) LiveMark(Modifier.align(Alignment.TopStart).padding(12.dp))
            }
            if (engine !is LiveWeb) Corners(20.dp)
        }
        if (src != null && !free && !typing) Column(Modifier.fillMaxWidth().padding(20.dp, 4.dp, 20.dp, 0.dp)) {
            Bar(ui, now, Modifier.fillMaxWidth())
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                    Skip("-10", "رجّع 10 ثواني") { Core.act("seek", (now.at - 10).coerceAtLeast(0.0)) }
                    PlayPause(ui, 56)
                    Skip("+10", "قدّم 10 ثواني") { Core.act("seek", if (now.length > 0) (now.at + 10).coerceAtMost(now.length) else now.at + 10) }
                }
            }
        }
        Sofa(ui, src != null, alone, tab, { tab = it }, Modifier.padding(top = if (typing) 4.dp else 12.dp).then(if (tall) Modifier else Modifier.weight(1f))) {
            val space = if (tall) Modifier.height(if (tab == Tab.Pick) 320.dp else 104.dp) else Modifier.weight(1f)
            when {
                tab == Tab.Pick -> Picker(ui, doors, space)
                alone && src == null -> Invite(ui, space)
                else -> {
                    if (alone) InviteLine(ui)
                    Messages(ui, space.padding(horizontal = 20.dp))
                    Composer(Modifier.padding(16.dp, 8.dp, 16.dp, 12.dp))
                }
            }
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
        Modifier.fillMaxWidth().padding(8.dp, 8.dp, 12.dp, 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RoundButton(Ic.back, "اطلع من الجلسة", onLeave, fg = C0.white)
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
            if (mine && free) SmallButton("وقّف", { Screen.end(); Core.clearSrc() }, bg = C0.pink, fg = C0.white)
            else RoundButton(Ic.expand, "كبّر الشاشة", onWide, fg = C0.white)
        }
    }
}

/** The screen before anything is on it. */
@Composable
private fun EmptyStage(ui: Ui, alone: Boolean) = Box(Modifier.fillMaxSize()) {
    Scene(Modifier.fillMaxSize())
    Column(Modifier.align(Alignment.BottomStart).padding(20.dp, 16.dp)) {
        Txt(if (alone) "في انتظار الزول المعاك" else "نحضر شنو؟", T.title, color = C0.white)
        Txt(if (alone) "أول ما يدخل بيقعد جنبك" else "أي واحد فيكم ممكن يختار", T.caption, color = C0.white)
    }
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
    val c = LocalContext.current
    Row(Modifier.align(Alignment.TopCenter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (slot in 0..1) Sitter(ui, slot) { invite(c, ui) }
    }
    Column(
        Modifier.padding(top = 40.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(C0.white)
            .navigationBarsPadding().imePadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(8.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TabName(if (alone && !on) "الدعوة" else "الشات", tab == Tab.Talk) { onTab(Tab.Talk) }
            Txt(
                when {
                    ui.offline -> "النت قطع عندك"
                    alone -> "لسه براك"
                    ui.other?.wait == "offline" -> "النت قطع عند ${ui.otherName}"
                    else -> "إنت و${ui.otherName}"
                }, T.caption, Modifier.weight(1f), color = C0.grey, align = TextAlign.Center, lines = 1,
            )
            TabName(if (on) "غيّر الفيديو" else "نحضر شنو؟", tab == Tab.Pick) { onTab(Tab.Pick) }
        }
        content()
    }
}

@Composable
private fun TabName(text: String, on: Boolean, onClick: () -> Unit) = Column(
    Modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
) {
    Txt(text, T.label, color = if (on) C0.ink else C0.grey, lines = 1)
    Box(Modifier.padding(top = 2.dp).size(20.dp, 3.dp).clip(RoundedCornerShape(2.dp)).background(if (on) C0.blue else C0.white))
}

/** One head. It bobs when that person says something, fades when their network is gone, and is a dashed ring while the seat is free. */
@Composable
private fun Sitter(ui: Ui, slot: Int, onInvite: () -> Unit) {
    val m = ui.snap?.member(slot)?.takeIf { !it.gone }
    val name = m?.name ?: ui.name.takeIf { ui.sess?.slot == slot }
    val said = ui.msgs.lastOrNull { it.slot == slot }?.cid
    var heard by remember { mutableStateOf(said) }
    val up = remember { Animatable(0f) }
    LaunchedEffect(said) {
        if (said != heard) {
            heard = said
            up.animateTo(-10f, tween(120))
            up.animateTo(0f, spring(dampingRatio = .35f, stiffness = 400f))
        }
    }
    val gone = m?.wait == "offline" || (ui.offline && slot == ui.sess?.slot)
    Box(
        Modifier.offset(y = up.value.dp).alpha(if (gone) .4f else 1f).size(56.dp).clip(CircleShape)
            .then(if (name == null) Modifier.semantics { contentDescription = "ادعو زول" }.clickable(role = Role.Button, onClick = onInvite) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Seat(name, slot == 0, 56.dp, ring = C0.ink, lift = 14.dp) // the letter sits above the sofa's edge
        if (name == null) Icon(Ic.plus, C0.pinkOnDark, 20.dp, Modifier.padding(bottom = 14.dp))
    }
}

private fun Activity.bars(hidden: Boolean, darkTop: Boolean, darkBottom: Boolean) {
    if (Build.VERSION.SDK_INT < 30) return
    val i = window.insetsController ?: return
    i.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (hidden) i.hide(SystemInsets.Type.systemBars()) else i.show(SystemInsets.Type.systemBars())
    val top = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
    val bottom = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    i.setSystemBarsAppearance((if (darkTop) 0 else top) or (if (darkBottom) 0 else bottom), top or bottom)
}

@Composable
private fun PlayPause(ui: Ui, across: Int) {
    val on = ui.snap?.playing == true
    RoundButton(if (on) Ic.pause else Ic.play, if (on) "وقّف" else "شغّل", { Core.act(if (on) "pause" else "play") }, size = across.dp, bg = C0.blue, fg = C0.white, iconSize = 20.dp)
}

@Composable
private fun Skip(text: String, says: String, onClick: () -> Unit) =
    SmallButton(text, onClick, Modifier.semantics { contentDescription = says }, bg = C0.dim, fg = C0.white)

// ---- on top of the video ---------------------------------------------------------

@Composable
private fun Overlay(ui: Ui, src: Src, engine: Engine?, now: Now, mine: Boolean, doors: Doors) {
    val other = ui.other
    val live = src.live
    val line by Line.state.collectAsState()
    val sharing by Screen.mode.collectAsState()
    val name = ui.otherName
    val with = other != null && !other.gone
    when {
        engine == null && live != null -> Note(ui, "الفلم ما لقيناه", "ممكن يكون اتنقل أو اتمسح من موبايلك.", mine = true, action = "اختاره تاني", onAction = doors.film)
        engine == null -> Note(ui, "الفلم ما موجود عندك", "خلّي $name يشغّله مباشر أو يرسله ليك.")
        now.phase == Phase.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { // leaves YouTube's own words readable
            Note(ui, "الفيديو دا ما اشتغل", engine.trouble.ifEmpty { "الموبايل ما قدر يشغّل نوع الملف دا." }, mine = true)
        }
        live != null && live.mode != LiveRef.FILM && mine -> when {
            sharing != live.mode -> Note(ui, "المشاركة وقفت", "$name ما شايف حاجة هسي.", action = "شارك تاني") { doors.share(live.mode) }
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
        live != null && !mine && now.phase != Phase.Ready ->
            if (line == Line.State.Blocked) Note(ui, "الاتصال المباشر ما نجح", if (live.mode == LiveRef.FILM) "شبكة واحد فيكم مانعاه. جرّبوا واي فاي، أو خلّي $name يرسل الفلم كامل." else "شبكة واحد فيكم مانعاه. جرّبوا واي فاي بدل باقة الموبايل.", mine = true)
            else Note(ui, "لحظة...", "بنوصّل الصورة من $name", mine = true)
        ui.snap?.playing == true && now.phase == Phase.Loading -> Note(ui, "لحظة...", "الفيديو بيحمّل عندك", mine = true)
        ui.snap?.playing == true && with && (other?.wait == "load" || other?.wait == "buffer") ->
            Note(ui, "لحظة...", if (live != null) "بنوصّل الصورة لـ$name" else "الفيديو بيحمّل عند $name")
    }
}

/** What the sharing person sees here while their whole screen is the show. */
@Composable
private fun Shared(name: String, with: Boolean, on: Boolean) = Column(
    Modifier.fillMaxSize().background(C0.dim).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
) {
    Icon(Ic.screen, C0.white, 32.dp)
    Txt(if (!with) "شاشتك جاهزة" else if (on) "$name شايف شاشتك" else "بنوصّل شاشتك لـ$name", T.title, color = C0.white, align = TextAlign.Center)
    Txt(
        if (Screen.hasSound) "افتح أي تطبيق وهو بيحضر معاك. الرسايل بتجيك إشعار." else "الصورة بس بدون صوت، عشان إذن المايكروفون مقفول.",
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
private fun Messages(ui: Ui, modifier: Modifier) {
    val state = rememberLazyListState()
    val list = ui.msgs
    LaunchedEffect(list.size) { if (list.isNotEmpty()) state.animateScrollToItem(0) }
    LazyColumn(
        modifier.fillMaxWidth(), state, reverseLayout = true, contentPadding = PaddingValues(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (list.any { it.id == 0L } && ui.offline) item {
            Txt("بتصل أول ما النت يرجع", T.caption, color = C0.grey)
        }
        items(list.indices.reversed().toList(), key = { list[it].cid }) { i ->
            val m = list[i]
            val mine = m.slot == ui.sess?.slot
            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.Start else Alignment.End) {
                if (!mine && (i == 0 || list[i - 1].slot != m.slot))
                    Txt(ui.snap?.member(m.slot)?.name.orEmpty(), T.caption, Modifier.padding(horizontal = 16.dp), color = C0.grey, lines = 1)
                Box(Modifier.widthIn(max = 256.dp)) { Bubble(m.body, mine, faded = m.id == 0L) }
            }
        }
    }
}

@Composable
private fun Composer(modifier: Modifier = Modifier, tall: Boolean = true) {
    var text by rememberSaveable { mutableStateOf("") }
    val send: () -> Unit = { if (text.isNotBlank()) { Core.say(text); text = "" } }
    val h = if (tall) 52 else 48
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Field(
            text, { text = it.take(1000) }, "اكتب رسالة", Modifier.weight(1f), style = T.body, height = h.dp,
            keyboard = KeyboardOptions(imeAction = ImeAction.Send), onDone = send,
        )
        RoundButton(Ic.send, "أرسل", send, size = h.dp, bg = C0.pink, fg = C0.white)
    }
}
