package com.ghunja.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Who is speaking in this chat, live or saved. */
class Voices(val mine: Int, val blue: Int, private val names: (Int) -> String) {
    fun name(slot: Int) = names(slot)
    fun color(slot: Int) = if (slot == blue) C0.blue else C0.pink
    fun tint(slot: Int) = if (slot == blue) C0.blueTint else C0.pinkTint
}

private val clock = SimpleDateFormat("h:mm", Locale.US)
private val morning = SimpleDateFormat("H", Locale.US)
fun hourText(at: Long): String = Date(at).let { clock.format(it) + if (morning.format(it).toInt() < 12) " ص" else " م" }

/**
 * The talk. Swipe a message to answer it, tap it twice for a heart, hold it for the rest.
 * [onReply] is null in a saved chat, which can only be read.
 */
@Composable
fun Talk(
    all: List<Msg>, v: Voices, modifier: Modifier = Modifier, typing: Boolean = false, offline: Boolean = false,
    onReply: ((Msg) -> Unit)? = null, onHeart: (Msg) -> Unit = {}, empty: (@Composable () -> Unit)? = null,
) {
    val list = remember(all) { talk(all) }
    val loves = remember(all) { hearts(all) }
    val by = remember(list) { list.associateBy { it.cid } }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var held by remember { mutableStateOf<String?>(null) }
    var flash by remember { mutableStateOf<String?>(null) }
    val away = state.firstVisibleItemIndex > 2
    var seen by remember { mutableStateOf(list.lastOrNull()?.cid) }
    val last = list.lastOrNull()

    // Follow the talk while at its end; leave the person alone while they read further up.
    LaunchedEffect(last?.cid) { if (last != null && (!away || last.slot == v.mine)) { state.animateScrollToItem(0); seen = last.cid } }
    LaunchedEffect(away) { if (!away) seen = list.lastOrNull()?.cid }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val widest = (maxWidth * .8f).coerceAtMost(420.dp)
        if (list.isEmpty() && empty != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { empty() }
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = 12.dp, bottom = 4.dp), reverseLayout = true) {
            item(key = "typing") { Show(typing, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) { Typing(v.color(1 - v.mine), v.tint(1 - v.mine)) } }
            items(list.asReversed(), key = { it.cid }) { m ->
                val i = list.indexOf(m)
                val first = i == 0 || list[i - 1].slot != m.slot || m.at - list[i - 1].at > 300_000
                val end = i == list.lastIndex || list[i + 1].slot != m.slot || list[i + 1].at - m.at > 300_000
                Said(
                    m, v, widest, first, end, m.re?.let { by[it] }, m.re != null, loves[m.cid].orEmpty(), held == m.cid, flash == m.cid, offline,
                    Modifier.animateItem(), onReply, onHeart, { held = if (held == m.cid) null else it },
                ) { target ->
                    val at = list.asReversed().indexOfFirst { it.cid == target }
                    if (at >= 0) scope.launch { state.animateScrollToItem(at + 1); flash = target; kotlinx.coroutines.delay(1100); flash = null }
                }
            }
        }
        Show(away, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
            val new = seen != last?.cid
            Row(
                Modifier.tap(if (new) "رسالة جديدة" else "آخر الشات") { scope.launch { state.animateScrollToItem(0) } }.clip(RoundedCornerShape(20.dp))
                    .background(if (new) C0.blue else C0.ink).padding(14.dp, 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Ic.down, C0.white, 16.dp)
                if (new) Txt("رسالة جديدة", T.caption, color = C0.white)
            }
        }
    }
}

@Composable
private fun Said(
    m: Msg, v: Voices, widest: Dp, first: Boolean, end: Boolean, quoted: Msg?, answers: Boolean, loves: Set<Int>, held: Boolean, flash: Boolean, offline: Boolean,
    modifier: Modifier, onReply: ((Msg) -> Unit)?, onHeart: (Msg) -> Unit, onHold: (String?) -> Unit, onJump: (String) -> Unit,
) {
    val mine = m.slot == v.mine
    val c = LocalContext.current
    val touch = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(0f) }
    val limit = with(LocalDensity.current) { 64.dp.toPx() }
    val glow by animateFloatAsState(if (flash) 1f else 0f, tween(300), label = "flash")
    val big = !answers && onlyEmoji(m.body)
    val color = v.color(m.slot)
    val fg = if (mine) C0.white else C0.ink

    Column(
        modifier.fillMaxWidth().padding(top = if (first) 12.dp else 3.dp).background(C0.noodle.copy(alpha = glow * .35f), RoundedCornerShape(16.dp)),
        horizontalAlignment = if (mine) Alignment.Start else Alignment.End,
    ) {
        Show(held && onReply != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Row(Modifier.padding(bottom = 6.dp).clip(RoundedCornerShape(22.dp)).background(C0.ink).padding(4.dp, 0.dp)) {
                RoundButton(Ic.heart, if (v.mine in loves) "شيل القلب" else "قلب", { onHeart(m); onHold(null) }, size = 44.dp, fg = C0.pinkOnDark, iconSize = 20.dp)
                RoundButton(Ic.reply, me("رد عليها", "ردي عليها"), { onReply?.invoke(m); onHold(null) }, size = 44.dp, fg = C0.white, iconSize = 20.dp)
                RoundButton(Ic.copy, me("انسخها", "انسخيها"), {
                    (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("rerewatch", m.body))
                    onHold(null)
                }, size = 44.dp, fg = C0.white, iconSize = 20.dp)
            }
        }
        Box(contentAlignment = if (mine) Alignment.CenterStart else Alignment.CenterEnd) {
            val pulled = (kotlin.math.abs(slide.value) / limit).coerceIn(0f, 1f)
            if (pulled > .05f) Box(Modifier.padding(horizontal = 6.dp).graphicsLayer { alpha = pulled; scaleX = pulled; scaleY = pulled }.size(32.dp).clip(CircleShape).background(v.tint(m.slot)), contentAlignment = Alignment.Center) { Icon(Ic.reply, color, 18.dp) }
            Box(
                Modifier.then( // the finger is measured before the bubble moves, or it would chase itself
                    if (onReply == null) Modifier else Modifier
                        .pointerInput(m.cid) {
                            fun rest() { scope.launch { slide.animateTo(0f) } }
                            detectHorizontalDragGestures(
                                onDragEnd = { if (kotlin.math.abs(slide.value) >= limit * .8f) { touch.performHapticFeedback(HapticFeedbackType.LongPress); onReply(m) }; rest() },
                                onDragCancel = { rest() },
                            ) { e, by ->
                                e.consume()
                                // Towards the middle of the screen only: mine sit on the right, theirs on the left.
                                val to = slide.value + by * .8f
                                scope.launch { slide.snapTo(if (mine) to.coerceIn(-limit, 0f) else to.coerceIn(0f, limit)) }
                            }
                        }
                        .pointerInput(m.cid) {
                            detectTapGestures(
                                onDoubleTap = { touch.performHapticFeedback(HapticFeedbackType.LongPress); onHeart(m) },
                                onLongPress = { touch.performHapticFeedback(HapticFeedbackType.LongPress); onHold(m.cid) },
                                onTap = { onHold(null) },
                            )
                        }
                ).graphicsLayer { translationX = slide.value }
            ) {
                if (big) Txt(m.body, T.chat.merge(TextStyle(fontSize = 40.sp, lineHeight = 52.sp)), Modifier.padding(horizontal = 4.dp))
                else {
                    val near = if (end) 6.dp else 20.dp
                    Column(
                        Modifier.widthIn(max = widest).clip(
                            if (mine) RoundedCornerShape(20.dp, 20.dp, 20.dp, near) else RoundedCornerShape(20.dp, 20.dp, near, 20.dp)
                        ).background(if (mine) color else v.tint(m.slot)).padding(6.dp),
                    ) {
                        if (answers) Column(
                            Modifier.tap("الرسالة الأصلية", enabled = quoted != null) { quoted?.let { onJump(it.cid) } }.clip(RoundedCornerShape(14.dp))
                                .background(if (mine) C0.white.copy(alpha = .2f) else C0.white.copy(alpha = .75f)).padding(12.dp, 6.dp),
                        ) {
                            Txt(quoted?.let { v.name(it.slot) } ?: "رسالة قديمة", T.caption.merge(TextStyle(fontWeight = T.subtitle.fontWeight)), color = if (mine) C0.white else quoted?.let { v.color(it.slot) } ?: C0.grey, lines = 1)
                            if (quoted != null) Txt(quoted.body, T.caption, color = fg, lines = 2)
                        }
                        Txt(m.body, T.chat, Modifier.padding(10.dp, 2.dp), color = fg)
                    }
                }
                if (loves.isNotEmpty()) {
                    val pop = remember { Animatable(.2f) }
                    LaunchedEffect(loves.size) { pop.snapTo(.4f); pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = .4f, stiffness = 500f)) }
                    Row(
                        Modifier.align(if (mine) Alignment.BottomEnd else Alignment.BottomStart).offset(y = 10.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }
                            .clip(RoundedCornerShape(12.dp)).background(C0.white).padding(2.dp).clip(RoundedCornerShape(10.dp)).background(C0.soft).padding(5.dp, 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                    ) { loves.sorted().forEach { Icon(Ic.heart, if (it == v.blue) C0.blue else C0.heart, 13.dp) } }
                }
            }
        }
        if (!end && loves.isNotEmpty()) Box(Modifier.size(10.dp))
        if (end) Txt(
            if (m.id == 0L) (if (offline) "بتصل أول ما النت يرجع" else "بتتبعت...") else hourText(m.at),
            T.caption, Modifier.padding(start = 8.dp, end = 8.dp, top = if (loves.isNotEmpty()) 10.dp else 1.dp), color = C0.grey,
        )
    }
}

/** Three dots that breathe while the other one is writing. */
@Composable
private fun Typing(color: Color, tint: Color) = Column(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalAlignment = Alignment.End) {
    val t by rememberInfiniteTransition(label = "typing").animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "typing")
    Canvas(Modifier.clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)).background(tint).padding(16.dp, 14.dp).size(36.dp, 8.dp)) {
        for (i in 0..2) {
            val up = kotlin.math.sin((t - i * .15f) * 2 * kotlin.math.PI.toFloat()).coerceAtLeast(0f)
            drawCircle(color, 3.5.dp.toPx(), Offset(size.width * (i + .5f) / 3, size.height / 2 - up * 4.dp.toPx()))
        }
    }
}

/** Where the next message is written. Empty, its button sends a heart instead. */
@Composable
fun Composer(v: Voices, reply: Msg?, onClear: () -> Unit, modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf("") }
    val full = text.isNotBlank()
    val send: () -> Unit = { Core.say(if (full) text else HEART, reply?.cid.takeIf { full }); if (full) { text = ""; onClear() } }
    Column(modifier.fillMaxWidth()) {
        Show(reply != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            var kept by remember { mutableStateOf(reply) } // stays readable while it folds away
            if (reply != null) kept = reply
            kept?.let { r ->
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(20.dp)).background(v.tint(r.slot)).padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ic.reply, v.color(r.slot), 18.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Txt(if (r.slot == v.mine) "رد على رسالتك" else "رد على ${v.name(r.slot)}", T.caption.merge(TextStyle(fontWeight = T.subtitle.fontWeight)), color = v.color(r.slot), lines = 1)
                        Txt(r.body, T.caption, lines = 1)
                    }
                    RoundButton(Ic.close, "الغي الرد", onClear, size = 40.dp, fg = C0.grey, iconSize = 18.dp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            Field(
                text, { text = it.take(1000); if (it.isNotBlank()) Core.typing() }, me("اكتب رسالة", "اكتبي رسالة"), Modifier.weight(1f), style = T.chat, height = 48.dp, tall = 4,
                keyboard = KeyboardOptions(imeAction = ImeAction.Default),
            )
            RoundButton(if (full) Ic.send else Ic.heart, if (full) me("أرسل", "أرسلي") else me("أرسل قلب", "أرسلي قلب"), send, size = 48.dp, bg = if (full) v.color(v.mine) else C0.pinkTint, fg = if (full) C0.white else C0.heart, iconSize = 22.dp)
        }
    }
}
