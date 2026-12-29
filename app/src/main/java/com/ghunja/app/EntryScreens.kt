package com.ghunja.app

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** A full-height page that scrolls when the keyboard or a small phone leaves less room than it needs. */
@Composable
fun Sheet(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()), content = content)

@Composable
private fun Brand(modifier: Modifier = Modifier) =
    Row(modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Mark()
        Txt("غنجة", T.title)
    }

@Composable
fun NameScreen(ui: Ui, onBack: (() -> Unit)?, onDone: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(ui.name) }
    val done: () -> Unit = { if (name.isNotBlank()) { Core.setName(name); onDone() } }
    if (onBack != null) BackHandler(onBack = onBack)
    Sheet {
        if (onBack != null) Head("اسمك", onBack) else Brand(Modifier.padding(start = 24.dp, top = 24.dp))
        Column(Modifier.padding(horizontal = 24.dp, vertical = 48.dp), verticalArrangement = Arrangement.spacedBy(32.dp)) {
            Seats(name, null, 96.dp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("اسمك منو؟", T.headline)
                Txt("بيظهر للزول المعاك في الجلسة وفي الشات.", T.body, color = C0.grey)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("الاسم", T.label)
                Field(name, { name = it.take(16) }, "اكتب اسمك", Modifier.fillMaxWidth(), onDone = done)
            }
        }
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            BigButton("كمّل", done, enabled = name.isNotBlank())
            Txt("تقدر تغيّره في أي وقت", T.caption, Modifier.fillMaxWidth(), color = C0.grey, align = TextAlign.Center)
        }
    }
}

@Composable
fun HomeScreen(ui: Ui, go: (Page) -> Unit) = Sheet {
    Row(Modifier.fillMaxWidth().padding(24.dp, 24.dp, 24.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
        Brand(Modifier.weight(1f))
        Box(
            Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = "غيّر اسمك" }
                .clickable(role = Role.Button) { go(Page.Name) }
        ) { Seat(ui.name, true, 48.dp) }
    }
    Column(Modifier.padding(24.dp, 32.dp, 24.dp, 0.dp)) {
        Txt("أهلاً ${ui.name}", T.headline)
        Txt(if (ui.shared != null) "الرابط جاهز، افتح جلسة وبيشتغل." else "حنحضر شنو الليلة؟", T.large, color = C0.grey)
    }
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Door(Ic.plus, if (ui.busy) "لحظة..." else "افتح جلسة", "بتاخد كود ترسله للزول المعاك", C0.blue, C0.white, C0.white) { Core.create() }
        Door(Ic.door, "ادخل جلسة", "بالكود أو رابط الدعوة", C0.soft, C0.ink, C0.grey) { go(Page.Join) }
    }
    Spacer(Modifier.weight(1f))
    Column(Modifier.padding(24.dp, 0.dp, 24.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val chats = remember(ui.lasts) { Core.chats().isNotEmpty() }
        if (chats) Row(
            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { go(Page.Chats) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Ic.chat, C0.grey, 20.dp)
            Txt("الشات المحفوظ", T.label, Modifier.weight(1f))
            Icon(Ic.next, C0.grey, 20.dp)
        }
        if (ui.lasts.isNotEmpty()) {
            Txt(if (ui.lasts.size > 1) "آخر جلستين" else "آخر جلسة", T.subtitle)
            ui.lasts.forEach { last -> key(last.key) { Past(last) } }
        }
    }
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
    Row(
        Modifier.fillMaxWidth().heightIn(min = 88.dp).clip(RoundedCornerShape(24.dp)).background(C0.soft)
            .then(if (sure) Modifier else Modifier.clickable(role = Role.Button) { Core.resume(last) }).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (sure) {
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Txt("تمسح الجلسة دي؟", T.subtitle)
                Txt("الشات بتاعها بيتمسح معاها", T.caption, color = C0.grey)
            }
            SmallButton("لا", { sure = false }, bg = C0.white)
            SmallButton("امسح", { Core.forget(last) }, bg = C0.pink, fg = C0.white)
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

@Composable
private fun Door(icon: ImageVector, title: String, note: String, bg: Color, fg: Color, sub: Color, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 96.dp).clip(RoundedCornerShape(24.dp)).background(bg)
        .clickable(role = Role.Button, onClick = onClick).padding(24.dp, 16.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Icon(icon, fg)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Txt(title, T.title, color = fg)
        Txt(note, T.body, color = sub)
    }
}

@Composable
fun JoinScreen(ui: Ui, onBack: () -> Unit) {
    var code by rememberSaveable(ui.invite) { mutableStateOf(ui.invite.orEmpty()) }
    var name by rememberSaveable { mutableStateOf(ui.name) }
    val ok = Links.isCode(code) && name.isNotBlank() && !ui.busy
    val enter: () -> Unit = { if (ok) { Core.setName(name); Core.join(code) } }
    BackHandler(onBack = onBack)
    Sheet {
        Head("ادخل جلسة", onBack)
        Column(Modifier.padding(horizontal = 24.dp, vertical = 48.dp), verticalArrangement = Arrangement.spacedBy(32.dp)) {
            Seats(null, name, 96.dp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt(if (ui.invite != null) "وصلتك دعوة" else "عندك كود؟", T.headline)
                Txt("لو فتحت رابط الدعوة، الكود بيتكتب براه.", T.body, color = C0.grey)
            }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Txt("كود الجلسة", T.label)
                    Field(
                        code, { code = Links.cleanCode(it) }, "7K4M", Modifier.fillMaxWidth(), style = T.title, center = true, spacing = 8.sp,
                        keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Txt("اسمك", T.label)
                    Field(name, { name = it.take(16) }, "اكتب اسمك", Modifier.fillMaxWidth(), onDone = enter)
                }
            }
        }
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            BigButton(if (ui.busy) "لحظة..." else "ادخل الجلسة", enter, enabled = ok)
            Txt("الجلسة لاتنين بس، وبتتقفل بعد ما تدخل", T.caption, Modifier.fillMaxWidth(), color = C0.grey, align = TextAlign.Center)
        }
    }
}

@Composable
fun ChatsScreen(onBack: () -> Unit) {
    var chats by remember { mutableStateOf(Core.chats()) }
    var open by remember { mutableStateOf<Chat?>(null) }
    val back: () -> Unit = { if (open != null) open = null else onBack() }
    BackHandler(onBack = back)
    val date = remember { DateFormat.getDateInstance(DateFormat.LONG, Locale("ar", "EG")) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        val c = open
        val wipe: @Composable () -> Unit = {
            SmallButton("امسح", { c?.file?.delete(); chats = Core.chats(); open = null })
        }
        Head(
            if (c == null) "الشات المحفوظ" else "مع ${c.with}", back,
            sub = c?.let { date.format(Date(it.at)) }, end = if (c == null) null else wipe,
        )
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 24.dp), contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (c == null) {
                if (chats.isEmpty()) item { Txt("ما في شات محفوظ.", T.body, color = C0.grey) }
                items(chats) { chat ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C0.soft).clickable { open = chat }.padding(24.dp, 12.dp)
                    ) {
                        Txt("مع ${chat.with}", T.subtitle, lines = 1)
                        Txt("${date.format(Date(chat.at))}، ${chat.msgs.last().body}", T.caption, color = C0.grey, lines = 1)
                    }
                }
            } else items(c.msgs) { m ->
                val mine = m.slot == c.slot
                Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterStart else Alignment.CenterEnd) {
                    Box(Modifier.padding(start = if (mine) 0.dp else 64.dp, end = if (mine) 64.dp else 0.dp)) { Bubble(m.body, mine) }
                }
            }
        }
    }
}
