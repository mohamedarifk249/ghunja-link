package com.ghunja.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.flow.update

/** What the person opened on top of the room. The room keeps running underneath. */
private enum class Over { Nothing, WholeFilm, YouTube, Insta }

@Composable
fun SessionScreen(ui: Ui) {
    val c = LocalContext.current
    var over by rememberSaveable { mutableStateOf(Over.Nothing) }
    var leaving by remember { mutableStateOf(false) }
    val src = ui.snap?.src
    val share = rememberShare()
    val pickFilm = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) Films.inspect(uri)?.let { Core.open(Films.live(it)) } ?: Core.toast("الملف دا ما قدرنا نقراه كفيديو.")
    }

    // A new video takes everyone back to the room, whoever chose it and wherever the other one was.
    LaunchedEffect(src?.id) { if (src != null) over = Over.Nothing }
    LaunchedEffect(ui.insta) {
        ui.insta?.let {
            Insta.open(c, it)
            Core.ui.update { u -> u.copy(insta = null) }
            if (!(src?.live?.mode == LiveRef.INSTA && src.by == ui.sess?.slot)) over = Over.Insta // already on the wall
        }
    }
    BackHandler { leaving = true }

    Room(
        ui, Doors(
            leave = { leaving = true },
            youtube = { over = Over.YouTube },
            insta = { if (Screen.mode.value != LiveRef.INSTA) over = Over.Insta },
            film = { pickFilm.launch(arrayOf("video/*")) },
            wholeFilm = { over = Over.WholeFilm },
            share = share,
        ), covered = over != Over.Nothing,
    )
    if (over != Over.Nothing) {
        val close: () -> Unit = { over = Over.Nothing }
        BackHandler(onBack = close)
        Box(Modifier.fillMaxSize().background(C0.white).pointerInput(Unit) {}) {
            when (over) {
                Over.WholeFilm -> FilmScreen(ui, close)
                Over.YouTube -> YouTubeScreen(close)
                Over.Insta -> InstaScreen(ui, { share(LiveRef.INSTA) }, close)
                Over.Nothing -> {}
            }
        }
    }
    if (leaving) LeaveDialog(ui) { leaving = false }
}

/** Asks Android for what sharing needs, then starts it. The words come first, because the microphone question looks alarming. */
@Composable
private fun rememberShare(): (String) -> Unit {
    val c = LocalContext.current
    var mode by rememberSaveable { mutableStateOf("") }
    var explain by remember { mutableStateOf(false) }
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) CastService.start(mode, data) else Core.toast("المشاركة ما بدت.")
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { screen.launch(Screen.consent(c)) }
    if (explain) Dialog(onDismissRequest = { explain = false }) {
        Card {
            Txt("إذنين وبنبدا", T.title)
            Txt("أندرويد حيسألك عن المايكروفون. دا الطريق الوحيد لصوت الفيديو، وغنجة ما بتسجّل صوتك ولا بترسله.", T.body, color = C0.grey)
            Txt("بعده حيسألك عن مشاركة الشاشة. الإشعارات البتظهر فوق الفيديو ممكن تظهر للزول المعاك.", T.body, color = C0.grey)
            BigButton("تمام", {
                explain = false
                ask.launch(if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS) else arrayOf(Manifest.permission.RECORD_AUDIO))
            })
        }
    }
    return { m -> mode = m; if (Screen.micAllowed(c)) screen.launch(Screen.consent(c)) else explain = true }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C0.white).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
private fun LeaveDialog(ui: Ui, onClose: () -> Unit) {
    val film = ui.snap?.film?.id?.takeIf { Films.whole(it).exists() } ?: ui.snap?.src?.takeIf { it.kind == "film" }?.ref?.takeIf { Films.whole(it).exists() }
    var wipe by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose) {
        Card {
            Txt("تطلع من الجلسة؟", T.title)
            Txt("الشات بيفضل محفوظ في موبايلك. المرة الجاية بتفتحوا جلسة بكود جديد.", T.body, color = C0.grey)
            if (film != null) Check(wipe, "امسح نسخة الفلم من غنجة", { wipe = it })
            BigButton("اطلع", {
                onClose()
                Core.leave()
                if (wipe && film != null) Films.forget(film)
            })
            BigButton("خليني هنا", onClose, main = false)
        }
    }
}

// ---- waiting for the other one -------------------------------------------------

fun inviteText(code: String) =
    "تعال نحضر سوا في غنجة.\nالكود: $code" + if (BuildConfig.INVITE.isEmpty()) "" else "\n${BuildConfig.INVITE}$code"

fun invite(c: Context, ui: Ui) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, inviteText(ui.snap?.code ?: ui.sess?.code.orEmpty()))
    c.startActivity(Intent.createChooser(send, null))
}

/** The sofa's sheet while the other seat is empty and nothing is on. */
@Composable
fun Invite(ui: Ui, modifier: Modifier) {
    val c = LocalContext.current
    val code = ui.snap?.code ?: ui.sess?.code.orEmpty()
    var copied by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp, 12.dp, 20.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Txt("أرسل ليه الكود أو الرابط، ولما يدخل بيقعد جنبك هنا.", T.body, Modifier.fillMaxWidth(), color = C0.grey, align = TextAlign.Center)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C0.soft).padding(20.dp, 12.dp)
                .semantics(mergeDescendants = true) { contentDescription = "كود الجلسة " + code.toList().joinToString(" ") },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Txt("كود الجلسة", T.caption, color = C0.grey)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Txt(code, T.number, spacing = 8.sp) }
        }
        BigButton("أرسل الدعوة", { invite(c, ui) })
        BigButton(if (copied) "اتنسخ" else "انسخ الكود", {
            (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("غنجة", code))
            copied = true
        }, main = false)
    }
}

/** The same invitation in one line, for when something is already on. */
@Composable
fun InviteLine(ui: Ui) {
    val c = LocalContext.current
    Row(
        Modifier.padding(16.dp, 0.dp, 16.dp, 4.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C0.blueTint).padding(20.dp, 4.dp, 8.dp, 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt("الكود ${ui.snap?.code.orEmpty()}", T.label, Modifier.weight(1f))
        SmallButton("أرسل الدعوة", { invite(c, ui) }, bg = C0.blue, fg = C0.white)
    }
}

// ---- choosing what to watch ------------------------------------------------------

@Composable
fun Picker(ui: Ui, doors: Doors, modifier: Modifier) {
    var link by rememberSaveable { mutableStateOf("") }
    val go: () -> Unit = {
        val m = Links.media(if ("://" in link) link else "https://$link")
        if (m != null) { Core.open(m); link = "" } else Core.toast("الرابط دا ما بيشتغل في غنجة. جرّب يوتيوب أو ريل أو رابط فلم مباشر.")
    }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp, 8.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FilmCard(ui)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Ic.youtube, C0.pink, C0.pinkTint, "يوتيوب", "اتصفّح واختار", Modifier.weight(1f), doors.youtube)
            Tile(Ic.film, C0.blue, C0.blueTint, "فلم من جهازك", "بيفتح طوالي للاتنين", Modifier.weight(1f), doors.film)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Ic.reel, C0.ink, C0.soft, "ريلز انستا", "قلّب وهو شايف معاك", Modifier.weight(1f), doors.insta)
            Tile(Ic.screen, C0.ink, C0.soft, "شاشتي", "أي تطبيق تفتحه", Modifier.weight(1f)) { doors.share(LiveRef.SCREEN) }
        }
        Field(
            link, { link = it }, "أو الصق رابط", Modifier.fillMaxWidth(), style = T.body, height = 56.dp,
            keyboard = KeyboardOptions(imeAction = ImeAction.Go), onDone = go,
            lead = { Icon(Ic.link, C0.grey, 20.dp) },
            trail = { if (link.isNotBlank()) RoundButton(Ic.play, "شغّل الرابط", go, size = 40.dp, bg = C0.blue, fg = C0.white, iconSize = 16.dp) },
        )
        Txt(
            "النت ضعيف شديد؟ أرسل الفلم كامل قبل الحضور", T.caption,
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = doors.wholeFilm).padding(12.dp, 14.dp),
            color = C0.blue, align = TextAlign.Center,
        )
    }
}

@Composable
private fun Tile(icon: ImageVector, color: Color, bg: Color, title: String, note: String, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.heightIn(min = 116.dp).clip(RoundedCornerShape(24.dp)).background(bg).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
) {
    Icon(icon, color, 28.dp)
    Spacer(Modifier.height(10.dp))
    Txt(title, T.subtitle, lines = 1)
    Txt(note, T.caption, color = C0.grey)
}

// ---- browsing inside Ghunja --------------------------------------------------------

/** YouTube's own site. The first video opened here becomes the one on the wall. */
@Composable
private fun YouTubeScreen(onClose: () -> Unit) {
    val c = LocalContext.current
    val web = remember {
        var done = false
        browser(c) { url ->
            val v = Links.video(url)
            if (v != null && !done) { done = true; Core.open(v); onClose() }
        }.also { it.loadUrl("https://m.youtube.com/") }
    }
    DisposableEffect(web) { onDispose { web.loadUrl("about:blank"); (web.parent as? ViewGroup)?.removeView(web); web.destroy() } }
    BackHandler { if (web.canGoBack()) web.goBack() else onClose() }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Head("اختار من يوتيوب", onClose, Modifier.padding(bottom = 8.dp), sub = "أول فيديو تفتحه بيشتغل في الجلسة")
        Held(web, Modifier.fillMaxWidth().weight(1f))
    }
}

/** Instagram before it is shared: a place to log in and get ready, seen by nobody else. */
@Composable
private fun InstaScreen(ui: Ui, onShare: () -> Unit, onClose: () -> Unit) {
    val c = LocalContext.current
    val web = remember { Insta.page(c) }
    val secret by Insta.secret.collectAsState()
    DisposableEffect(web) {
        Insta.wake()
        onDispose { if (Screen.mode.value != LiveRef.INSTA) Insta.rest() }
    }
    BackHandler { if (web.canGoBack()) web.goBack() else onClose() }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Head(
            "ريلز انستا", onClose, Modifier.padding(bottom = 8.dp),
            sub = if (secret) "سجّل دخولك. مافي زول شايف الصفحة دي" else "جاهز؟ شاركه مع ${ui.otherName}",
            end = { if (!secret) SmallButton("شاركه", onShare, bg = C0.blue, fg = C0.white) },
        )
        Held(web, Modifier.fillMaxWidth().weight(1f))
    }
}

/** The film that is on its way or ready, whichever side you are on. */
@Composable
private fun FilmCard(ui: Ui) {
    val job by Films.job.collectAsState()
    val film = ui.snap?.film
    val mine = film != null && film.slot == ui.sess?.slot
    val here = film != null && remember(film.id, job?.stage) { Films.playable(film.id) != null }
    val j = job
    when {
        j != null && j.stage != Stage.Done -> TransferCard(ui, j)
        film == null -> {}
        !here && !mine -> DarkCard {
            Txt("${ui.otherName} مرسل ليك فلم", T.subtitle, color = C0.white)
            Txt("${film.name}، ${sizeText(film.size)}", T.caption, color = C0.pale, lines = 2)
            BigButton(if (Films.metered()) "نزّله بباقة الموبايل" else "نزّل الفلم", {
                if (Films.metered()) Films.wifiOnly = false
                Films.receive()
            })
        }
        // Ready for both: everything sent, and everything received.
        here && film.got >= film.parts -> DarkCard {
            Txt("الفلم جاهز عندكم الاتنين", T.subtitle, color = C0.white)
            Txt(film.name, T.caption, color = C0.pale, lines = 2)
            BigButton("شغّلوا الفلم", { Core.open(Media("film", film.id, film.name)) }, icon = Ic.play)
        }
        here && mine -> DarkCard {
            Txt("بينزل عند ${ui.otherName}", T.subtitle, color = C0.white)
            ProgressLine(film.got.toFloat() / film.parts)
            Txt("${film.got * 100 / film.parts}%، بيكمّل حتى لو قفلت غنجة", T.caption, color = C0.pale)
        }
    }
}

@Composable
private fun DarkCard(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C0.ink).padding(24.dp, 16.dp, 24.dp, 20.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
)

@Composable
private fun TransferCard(ui: Ui, j: FilmJob) = DarkCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Txt(
            when (j.stage) {
                Stage.Shrink -> "بنصغّر الفلم"
                Stage.Send -> "بيترسل لـ${ui.otherName}"
                Stage.Receive -> "بينزل عندك"
                Stage.Failed -> "الفلم وقف"
                Stage.Done -> "الفلم جاهز"
            }, T.subtitle, Modifier.weight(1f), color = C0.white, lines = 1,
        )
        if (j.stage != Stage.Failed) Txt("${(j.progress * 100).toInt()}%", T.headline, color = C0.white)
    }
    if (j.stage != Stage.Failed) ProgressLine(j.progress)
    Txt(
        j.hold ?: when (j.stage) {
            Stage.Shrink -> "بعد التصغير الإرسال بيبدأ براه."
            else -> "لو النت قطع، بيكمّل من محل ما وقف."
        }, T.caption, color = C0.pale,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (j.stage == Stage.Failed) {
            if (!j.sending) SmallButton("جرّب تاني", { Films.receive() }, bg = C0.dim, fg = C0.white)
            SmallButton("شيله", { Films.cancel() }, bg = C0.dim, fg = C0.white)
        } else {
            var paused by remember { mutableStateOf(Films.paused) }
            if (j.stage != Stage.Shrink) SmallButton(if (paused) "كمّل" else "وقّف مؤقتاً", { paused = !paused; Films.paused = paused }, bg = C0.dim, fg = C0.white)
            SmallButton("الغيه", { Films.cancel() }, bg = C0.dim, fg = C0.white)
        }
    }
}

// ---- a film from this phone --------------------------------------------------------

@Composable
private fun FilmScreen(ui: Ui, onBack: () -> Unit) {
    var picked by remember { mutableStateOf<Picked?>(null) }
    var quality by rememberSaveable { mutableStateOf(Quality.Light) }
    var wifi by remember { mutableStateOf(Films.wifiOnly) }
    val job by Films.job.collectAsState()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            picked = Films.inspect(uri)
            if (picked == null) Core.toast("الملف دا ما قدرنا نقراه كفيديو.")
        }
    }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val busy = job.let { it != null && it.stage != Stage.Done && it.stage != Stage.Failed }

    Sheet {
        Head("جهّز الفلم", onBack)
        val p = picked
        if (p == null) {
            Column(Modifier.padding(24.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("فلم من جهازك", T.headline)
                Txt("بيوصل كامل عند ${ui.otherName} قبل ما تبدوا، وبعدها ما بتحتاجوا نت قوي.", T.body, color = C0.grey)
            }
        } else {
            Row(Modifier.padding(24.dp, 16.dp, 24.dp, 0.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Scene(Modifier.size(72.dp).clip(RoundedCornerShape(24.dp)))
                Column(Modifier.weight(1f)) {
                    Txt(p.name, T.subtitle, lines = 2)
                    Txt("${timeText(p.durationMs / 1000.0)}، ${sizeText(p.size)}", T.body, color = C0.grey)
                }
            }
            Column(Modifier.padding(24.dp, 24.dp, 24.dp, 0.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("الحجم قبل الإرسال", T.title)
                Quality.entries.forEach { q ->
                    val on = q == quality
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(24.dp)).background(if (on) C0.blueTint else C0.white)
                            .border(1.dp, if (on) C0.blue else C0.hair, RoundedCornerShape(24.dp))
                            .clickable(enabled = !busy, role = Role.RadioButton) { quality = q }.padding(24.dp, 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Txt(q.label, T.subtitle)
                            Txt(q.note, T.caption, color = C0.grey)
                        }
                        val b = q.bytes(p.durationMs, p.size)
                        Txt(if (q == Quality.Original || b == p.size) sizeText(p.size) else "حوالي ${sizeText(b)}", T.body, lines = 1)
                    }
                }
            }
        }
        Column(Modifier.padding(24.dp)) { FilmCard(ui) }
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(24.dp, 0.dp, 24.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Check(wifi, "أرسل بالواي فاي بس", { wifi = it; Films.wifiOnly = it })
            if (p != null) BigButton("أرسل الفلم", {
                if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                Films.send(p, quality)
            }, enabled = !busy)
            BigButton(if (p == null) "اختار الفلم" else "اختار فلم تاني", { pick.launch(arrayOf("video/*")) }, main = p == null, enabled = !busy)
        }
    }
}
