package com.ghunja.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.text.KeyboardOptions

/** Where the person went on their own inside a session. Auto = whatever fits what is happening. */
enum class Route { Auto, Pick, Film }

@Composable
fun SessionScreen(ui: Ui) {
    var route by rememberSaveable { mutableStateOf(Route.Auto) }
    var leaving by remember { mutableStateOf(false) }
    val src = ui.snap?.src
    val alone = (ui.snap?.members?.size ?: 1) < 2

    // A new video takes everyone to it, whoever chose it and wherever the other one was.
    LaunchedEffect(src?.id) { if (src != null) route = Route.Auto }
    BackHandler {
        when {
            route == Route.Film && src == null -> route = Route.Pick
            route != Route.Auto -> route = Route.Auto
            else -> leaving = true
        }
    }

    when {
        route == Route.Film -> FilmScreen(ui) { route = Route.Pick }
        route == Route.Pick || (src == null && !alone) ->
            PickScreen(ui, onBack = if (route == Route.Pick) ({ route = Route.Auto }) else null, onLeave = { leaving = true }) { route = Route.Film }
        src == null -> LobbyScreen(ui, onLeave = { leaving = true }) { route = Route.Pick }
        else -> WatchScreen(ui, src, onPick = { route = Route.Pick }, onLeave = { leaving = true })
    }
    if (leaving) LeaveDialog(ui) { leaving = false }
}

@Composable
private fun LeaveDialog(ui: Ui, onClose: () -> Unit) {
    val film = ui.snap?.film?.id?.takeIf { Films.whole(it).exists() } ?: ui.snap?.src?.takeIf { it.kind == "film" }?.ref?.takeIf { Films.whole(it).exists() }
    var wipe by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C0.white).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
}

// ---- waiting for the other one -------------------------------------------------

fun inviteText(code: String) =
    "تعال نحضر سوا في غنجة.\nالكود: $code" + if (BuildConfig.INVITE.isEmpty()) "" else "\n${BuildConfig.INVITE}$code"

@Composable
private fun LobbyScreen(ui: Ui, onLeave: () -> Unit, onPick: () -> Unit) {
    val c = LocalContext.current
    val code = ui.snap?.code ?: ui.sess?.code.orEmpty()
    var copied by remember { mutableStateOf(false) }
    Sheet {
        Head("جلسة جديدة", onLeave)
        Column(
            Modifier.fillMaxWidth().weight(1f).padding(24.dp, 32.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
        ) {
            Seats(ui.name, null, 112.dp)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Txt("في انتظار الزول المعاك", T.title, align = TextAlign.Center)
                Txt("أرسل ليه الكود أو الرابط، وأول ما يدخل بيظهر هنا.", T.body, color = C0.grey, align = TextAlign.Center)
            }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C0.soft).padding(24.dp, 16.dp, 24.dp, 24.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "كود الجلسة " + code.toList().joinToString(" ") },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Txt("كود الجلسة", T.body, color = C0.grey)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Txt(code, T.number, spacing = 8.sp) }
            }
        }
        Column(Modifier.padding(24.dp, 0.dp, 24.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton("أرسل الدعوة", {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, inviteText(code))
                c.startActivity(Intent.createChooser(send, null))
            })
            BigButton(if (copied) "اتنسخ" else "انسخ الكود", {
                (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("غنجة", code))
                copied = true
            }, main = false)
            Txt(
                "اختار الفيديو وإنت منتظر", T.label,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onPick).padding(12.dp),
                color = C0.blue, align = TextAlign.Center,
            )
        }
    }
}

// ---- choosing what to watch ------------------------------------------------------

@Composable
private fun PickScreen(ui: Ui, onBack: (() -> Unit)?, onLeave: () -> Unit, onFilm: () -> Unit) {
    var link by rememberSaveable { mutableStateOf("") }
    val c = LocalContext.current
    val go: () -> Unit = {
        val m = Links.media(if ("://" in link) link else "https://$link")
        if (m != null) { Core.open(m); link = "" } else Core.toast("الرابط دا ما بيشتغل في غنجة. جرّب يوتيوب أو ريل أو رابط فلم مباشر.")
    }
    val both = (ui.snap?.members?.count { !it.gone } ?: 1) > 1
    Sheet {
        Head("الجلسة", onBack, end = { SmallButton("اطلع", onLeave) })
        Column(Modifier.fillMaxWidth().padding(24.dp, 32.dp, 24.dp, 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val host = ui.snap?.member(0)?.name ?: ui.name
            val guest = ui.snap?.member(1)?.takeIf { !it.gone }?.name
            Seats(host, guest, 112.dp)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(if (guest != null) "$host و$guest" else host, T.title, align = TextAlign.Center, lines = 1)
                Txt(
                    when {
                        ui.offline -> "النت قطع عندك"
                        ui.other?.wait == "offline" -> "النت قطع عند ${ui.otherName}"
                        both -> "إنتو الاتنين هنا"
                        else -> "الكود: ${ui.snap?.code.orEmpty()}"
                    }, T.body, color = C0.grey,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(24.dp, 0.dp, 24.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FilmCard(ui)
            Txt("نحضر شنو؟", T.headline)
            Field(
                link, { link = it }, "الصق الرابط هنا", Modifier.fillMaxWidth(), style = T.body, height = 64.dp,
                keyboard = KeyboardOptions(imeAction = ImeAction.Go), onDone = go,
                lead = { Icon(Ic.link, C0.grey, 20.dp) },
                trail = { SmallButton("شغّل", go, bg = C0.blue, fg = C0.white) },
            )
            Choice(Ic.youtube, C0.pink, "يوتيوب", "اختار الفيديو وشاركه مع غنجة") { launch(c, "https://www.youtube.com") }
            Choice(Ic.film, C0.blue, "فلم من جهازك", "بيترسل قبل الحضور", onFilm)
            Choice(Ic.reel, C0.ink, "ريلز انستا", "اختار الريل وشاركه مع غنجة") { launch(c, "https://www.instagram.com") }
        }
    }
}

private fun launch(c: Context, url: String) {
    runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Core.toast("ما قدرنا نفتحه. انسخ الرابط والصقه هنا.") }
}

@Composable
private fun Choice(icon: ImageVector, tint: Color, title: String, note: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(24.dp)).background(C0.soft)
        .clickable(role = Role.Button, onClick = onClick).padding(16.dp, 12.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Icon(icon, tint)
    Column(Modifier.weight(1f)) {
        Txt(title, T.subtitle)
        Txt(note, T.caption, color = C0.grey)
    }
    Icon(Ic.next, C0.grey, 20.dp)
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
