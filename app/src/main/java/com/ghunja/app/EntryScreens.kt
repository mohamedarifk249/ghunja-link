package com.ghunja.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** A full-height page, no wider than is comfortable to read, that scrolls when there is less room than it needs. */
@Composable
fun Sheet(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Box(modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState()), content = content)
    }

// ---- who is holding the phone ----------------------------------------------------------

@Composable
fun WhoScreen(ui: Ui, onBack: (() -> Unit)?, onDone: () -> Unit) {
    var picked by remember { mutableStateOf(ui.name.takeIf { onBack != null }) }
    var other by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(ui.name.takeIf { it != Us.HER && it != Us.HIM }.orEmpty()) }
    val scope = rememberCoroutineScope()
    val done: (String) -> Unit = { n ->
        if (n.isNotBlank()) {
            picked = n
            Core.setName(n)
            scope.launch { delay(420); onDone() } // long enough to see the choice land
        }
    }
    if (onBack != null) BackHandler(onBack = onBack)
    Sheet {
        if (onBack != null) Head("اسمك", onBack)
        else Row(Modifier.padding(24.dp, 24.dp, 24.dp, 0.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Mark(); Word(T.title) }
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth().padding(24.dp, 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt("منو الماسك الموبايل؟", T.headline, align = TextAlign.Center)
            Txt("عشان التطبيق يعرف يكلّم منو.", T.body, color = C0.grey, align = TextAlign.Center)
            Row(Modifier.padding(top = 32.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Person(Us.HER, true, picked, Modifier.weight(1f)) { done(Us.HER) }
                Person(Us.HIM, false, picked, Modifier.weight(1f)) { done(Us.HIM) }
            }
        }
        Spacer(Modifier.weight(1f))
        Column(Modifier.imePadding().padding(24.dp, 0.dp, 24.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (other) {
                Field(name, { name = it.take(16) }, "اكتب اسمك", Modifier.fillMaxWidth(), onDone = { done(name) })
                BigButton("كمّل", { done(name) }, enabled = name.isNotBlank())
            } else BigButton("اسم تاني", { other = true }, main = false)
        }
    }
}

@Composable
private fun Person(name: String, blue: Boolean, picked: String?, modifier: Modifier, onClick: () -> Unit) {
    val on = picked == name
    val k by animateFloatAsState(if (on) 1.08f else 1f, spring(dampingRatio = .4f, stiffness = 300f), label = "who")
    val dim by animateFloatAsState(if (picked != null && !on) .45f else 1f, tween(200), label = "dim")
    Column(
        modifier.tap(onClick = onClick).clip(RoundedCornerShape(32.dp)).background(if (blue) C0.blueTint else C0.pinkTint).padding(12.dp, 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.graphicsLayer { scaleX = k; scaleY = k; alpha = dim }) { Seat(name, blue, 104.dp) }
        Txt(name, T.title, color = if (blue) C0.blue else C0.pink, lines = 1)
    }
}

// ---- home --------------------------------------------------------------------------------

@Composable
fun HomeScreen(ui: Ui, go: (Page) -> Unit) = Sheet {
    val wishes by Wishes.items.collectAsState()
    LaunchedEffect(Unit) { Wishes.refresh() }
    Row(Modifier.fillMaxWidth().padding(20.dp, 16.dp, 20.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.tap("شوف المقدمة تاني") { go(Page.Welcome) }.height(48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) { Mark(); Word(T.title) }
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(48.dp).tap("غيّر الاسم") { go(Page.Who) }) { Seat(ui.name, isBlue(ui.name), 48.dp) }
    }

    // The room at night, waiting for them.
    Box(Modifier.padding(20.dp, 16.dp, 20.dp, 0.dp).fillMaxWidth().height(188.dp).clip(RoundedCornerShape(32.dp))) {
        Scene(Modifier.fillMaxSize(), live = true)
        Column(Modifier.align(Alignment.TopStart).padding(24.dp, 20.dp).widthIn(max = 210.dp)) {
            Txt("أهلاً ${ui.name}", T.headline, color = C0.white, lines = 1)
            Txt(
                if (ui.shared != null) me("الرابط جاهز، افتح جلسة وبيشتغل.", "الرابط جاهز، افتحي جلسة وبيشتغل.")
                else remember(ui.name) { Lines.hello(ui.name, System.currentTimeMillis() / 3_600_000) },
                T.chat, color = C0.blueTint,
            )
        }
    }
    Row(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Door(Ic.plus, if (ui.busy) "لحظة..." else me("افتح جلسة", "افتحي جلسة"), "وأرسل الكود".let { me(it, "وأرسلي الكود") }, C0.blue, C0.white, C0.blueTint, Modifier.weight(1f)) { Core.create() }
        Door(Ic.door, me("ادخل جلسة", "ادخلي جلسة"), "بالكود أو الرابط", C0.blueTint, C0.ink, C0.grey, Modifier.weight(1f)) { go(Page.Join) }
    }

    // What they have promised each other to watch.
    val next = wishes.filter { !it.done }
    Column(Modifier.padding(20.dp, 28.dp, 20.dp, 0.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Title("نحضر شنو لقدام", if (wishes.isEmpty()) null else "الكل") { go(Page.Wishes) }
        next.take(2).forEach { key(it.id) { WishRow(it, full = false) } }
        if (next.size < 2) WishField()
    }

    if (ui.lasts.isNotEmpty()) Column(Modifier.padding(20.dp, 28.dp, 20.dp, 0.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Title(if (ui.lasts.size > 1) "آخر جلستين" else "آخر جلسة", null) {}
        ui.lasts.forEach { last -> key(last.key) { Past(last) } }
    }
    val chats = remember(ui.lasts) { Core.chats().isNotEmpty() }
    if (chats) Row(
        Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp).fillMaxWidth().tap { go(Page.Chats) }.height(52.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Ic.chat, C0.grey, 20.dp)
        Txt("الشات المحفوظ", T.label, Modifier.weight(1f))
        Icon(Ic.next, C0.grey, 20.dp)
    }
    Spacer(Modifier.height(28.dp))
}

@Composable
private fun Title(text: String, more: String?, onMore: () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
    Txt(text, T.subtitle, Modifier.weight(1f))
    if (more != null) SmallButton(more, onMore, bg = Color.Transparent, fg = C0.blue)
}

/** One of the last sessions. Tapping it opens a new session at the same minute; removing it asks once, in place. */
@Composable
private fun Past(last: Last) {
    var sure by remember { mutableStateOf(false) }
    val m = last.media
    val title = when {
        m == null -> "شات بس"
        m.title.isNotEmpty() -> m.title
        m.kind == "youtube" -> "فيديو يوتيوب"
        else -> "فيديو"
    }
    val canGoOn = m != null && (m.live == null || (m.live?.mode == LiveRef.FILM && last.mine))
    AnimatedContent(sure, Modifier.fillMaxWidth(), transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) }, label = "past") { asking ->
        Row(
            Modifier.fillMaxWidth().then(if (asking) Modifier else Modifier.tap { Core.resume(last) }).heightIn(min = 84.dp)
                .clip(RoundedCornerShape(24.dp)).background(if (asking) C0.pinkTint else C0.soft).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (asking) {
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Txt("نمسح الجلسة دي؟", T.subtitle)
                    Txt("الشات بتاعها بيتمسح معاها", T.caption, color = C0.grey)
                }
                SmallButton("لا", { sure = false }, bg = C0.white)
                SmallButton(me("امسح", "امسحي"), { Core.forget(last) }, bg = C0.pink, fg = C0.white)
            } else {
                Thumb(m, Modifier.size(96.dp, 64.dp).clip(RoundedCornerShape(16.dp)))
                Column(Modifier.weight(1f)) {
                    Txt(title, T.label, lines = 1)
                    Txt("مع ${last.with}", T.caption, color = C0.grey, lines = 1)
                    if (canGoOn) Txt("كمّلوا من ${timeText(m!!.start)}", T.caption, color = C0.blue, lines = 1)
                }
                RoundButton(Ic.trash, "امسح جلسة ${last.with}", { sure = true }, fg = C0.grey, iconSize = 20.dp)
            }
        }
    }
}

@Composable
private fun Door(icon: ImageVector, title: String, note: String, bg: Color, fg: Color, sub: Color, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.tap(onClick = onClick).heightIn(min = 124.dp).clip(RoundedCornerShape(28.dp)).background(bg).padding(18.dp, 16.dp),
) {
    Icon(icon, fg, 28.dp)
    Spacer(Modifier.height(16.dp))
    Txt(title, T.subtitle, color = fg, lines = 1)
    Txt(note, T.caption, color = sub, lines = 1)
}

// ---- join ----------------------------------------------------------------------------------

@Composable
fun JoinScreen(ui: Ui, onBack: () -> Unit) {
    var code by rememberSaveable(ui.invite) { mutableStateOf(ui.invite.orEmpty()) }
    val ok = Links.isCode(code) && !ui.busy
    val enter: () -> Unit = { if (ok) Core.join(code) }
    val from = when (ui.name) { Us.HER -> Us.HIM; Us.HIM -> Us.HER; else -> null }
    BackHandler(onBack = onBack)
    Sheet {
        Head(me("ادخل جلسة", "ادخلي جلسة"), onBack)
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth().padding(24.dp, 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.invite != null) Seats(if (isBlue(ui.name)) ui.name else from ?: "", if (isBlue(ui.name)) from else ui.name, 96.dp)
            else Seats(ui.name.takeIf { isBlue(it) }, ui.name.takeIf { !isBlue(it) }, 96.dp)
            Txt(
                when { ui.invite == null -> "الكود شنو؟"; from == null -> "وصلتك دعوة"; else -> "$from ${if (from == Us.HER) "منتظراك" else "منتظرك"}" },
                T.headline, Modifier.padding(top = 16.dp), align = TextAlign.Center,
            )
            Txt("لو الرابط هو الفتح التطبيق، الكود بيتكتب براه.", T.body, color = C0.grey, align = TextAlign.Center)
            Field(
                code, { code = Links.cleanCode(it) }, "7K4M", Modifier.padding(top = 20.dp).widthIn(max = 280.dp).fillMaxWidth(), style = T.headline, height = 76.dp, center = true, spacing = 8.sp,
                keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go), onDone = enter,
            )
        }
        Spacer(Modifier.weight(1f))
        Column(Modifier.imePadding().padding(24.dp, 0.dp, 24.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton(if (ui.busy) "لحظة..." else me("ادخل", "ادخلي"), enter, enabled = ok)
            Txt("الجلسة لاتنين بس، وبتتقفل بعد الدخول", T.caption, Modifier.fillMaxWidth(), color = C0.grey, align = TextAlign.Center)
        }
    }
}

// ---- old talks -------------------------------------------------------------------------------

@Composable
fun ChatsScreen(onBack: () -> Unit) {
    var chats by remember { mutableStateOf(Core.chats()) }
    var open by remember { mutableStateOf<Chat?>(null) }
    val back: () -> Unit = { if (open != null) open = null else onBack() }
    BackHandler(onBack = back)
    val date = remember { DateFormat.getDateInstance(DateFormat.LONG, Locale("ar", "EG")) }
    AnimatedContent(open, Modifier.fillMaxSize(), transitionSpec = {
        val side = if (targetState != null) -1 else 1 // right to left: deeper is to the left
        (slideInHorizontally(tween(240)) { side * it / 6 } + fadeIn(tween(200))) togetherWith (slideOutHorizontally(tween(240)) { -side * it / 6 } + fadeOut(tween(160)))
    }, label = "chats") { c ->
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
                val wipe: @Composable () -> Unit = { SmallButton(me("امسح", "امسحي"), { c?.file?.delete(); chats = Core.chats(); open = null }) }
                Head(
                    if (c == null) "الشات المحفوظ" else "مع ${c.with}", back,
                    sub = c?.let { date.format(Date(it.at)) }, end = if (c == null) null else wipe,
                )
                if (c != null) {
                    val blue = if (isBlue(c.with)) 1 - c.slot else c.slot
                    Talk(c.msgs, remember(c) { Voices(c.slot, if (c.with == Us.HIM || c.with == Us.HER) blue else 0) { if (it == c.slot) "أنا" else c.with } }, Modifier.weight(1f).padding(horizontal = 16.dp))
                } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (chats.isEmpty()) item { Txt("ما في شات محفوظ.", T.body, color = C0.grey) }
                    items(chats) { chat ->
                        Row(
                            Modifier.fillMaxWidth().tap { open = chat }.clip(RoundedCornerShape(24.dp)).background(C0.soft).padding(16.dp, 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Seat(chat.with, isBlue(chat.with), 44.dp, ring = C0.soft)
                            Column(Modifier.weight(1f)) {
                                Txt(chat.with, T.subtitle, lines = 1)
                                Txt("${date.format(Date(chat.at))}، ${chat.msgs.last().body}", T.caption, color = C0.grey, lines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}
