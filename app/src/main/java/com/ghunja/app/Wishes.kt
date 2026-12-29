package com.ghunja.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

/** Something to watch one day. [ref] is a link when there is one. [sent] = the server has it. */
data class Wish(val id: String, val who: String, val title: String, val ref: String?, val done: Boolean, val sent: Boolean = true) {
    val media get() = ref?.let { Links.media(it) }
}

/** The list both of them write in. It lives on the server under a random id both phones know, with a copy here for bad days. */
object Wishes {
    val items = MutableStateFlow<List<Wish>>(emptyList())
    private var list = ""

    fun init() {
        list = Core.prefs.getString("list", null) ?: UUID.randomUUID().toString().also { Core.prefs.edit().putString("list", it).apply() }
        items.value = runCatching { read(JSONArray(Core.prefs.getString("wishes", null) ?: "[]")) }.getOrDefault(emptyList())
    }

    private fun read(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }.map { j ->
        Wish(j.getString("id"), j.getString("who"), j.getString("title"), if (j.isNull("ref")) null else j.optString("ref"), j.getBoolean("done"), j.optBoolean("sent", true))
    }

    private fun keep(all: List<Wish>) {
        items.value = all
        val a = JSONArray()
        for (w in all) a.put(
            JSONObject().put("id", w.id).put("who", w.who).put("title", w.title).put("ref", w.ref ?: JSONObject.NULL).put("done", w.done).put("sent", w.sent)
        )
        Core.prefs.edit().putString("wishes", a.toString()).apply()
    }

    /** The server's word, plus anything written here that has not reached it yet. */
    private fun take(r: JSONObject) {
        val id = r.getString("list")
        if (id != list) { list = id; Core.prefs.edit().putString("list", id).apply() }
        val there = read(r.getJSONArray("items"))
        val waiting = items.value.filter { w -> !w.sent && there.none { it.id == w.id } }
        keep(waiting + there)
    }

    private fun ask(call: String, args: JSONObject, then: () -> Unit = {}) = Core.scope.launch {
        try {
            take(Net.rpc(call, args))
            then()
        } catch (_: IOException) {
        } catch (_: Refused) {
        }
    }

    private fun send(w: Wish, then: () -> Unit = {}) = ask(
        "wish_add",
        JSONObject().put("p_list", list).put("p_id", w.id).put("p_who", w.who).put("p_title", w.title).put("p_ref", w.ref ?: JSONObject.NULL), then
    )

    fun refresh() {
        ask("wish_list", JSONObject().put("p_list", list)) { items.value.filter { !it.sent }.forEach { send(it) } }
    }

    /** Two phones in one session: from now on they write in the same list. */
    fun share(s: Sess) {
        ask("wish_share", JSONObject().put("p_token", s.token).put("p_list", list)) {
            items.value.filter { !it.sent }.forEach { send(it) }
            Core.hint("list")
        }
    }

    fun add(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val link = Links.media(clean)
        val url = if (link != null) Regex("""https?://\S+""").find(clean)?.value else null
        val title = clean.replace(url.orEmpty(), "").trim().ifEmpty { if (link?.kind == "youtube") "فيديو يوتيوب" else link?.title?.ifEmpty { null } ?: "رابط" }
        val w = Wish(UUID.randomUUID().toString(), Core.ui.value.name, title.take(120), url, done = false, sent = false)
        keep(listOf(w) + items.value)
        send(w) { Core.hint("list") }
    }

    fun done(w: Wish, on: Boolean) {
        keep(items.value.map { if (it.id == w.id) it.copy(done = on) else it })
        if (w.sent) ask("wish_done", JSONObject().put("p_list", list).put("p_id", w.id).put("p_on", on)) { Core.hint("list") }
    }

    fun drop(w: Wish) {
        keep(items.value.filter { it.id != w.id })
        if (w.sent) ask("wish_drop", JSONObject().put("p_list", list).put("p_id", w.id)) { Core.hint("list") }
    }
}

// ---- on screen ------------------------------------------------------------------

/** One line for writing the next idea. */
@Composable
fun WishField(modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf("") }
    val add: () -> Unit = { if (text.isNotBlank()) { Wishes.add(text); text = "" } }
    Field(
        text, { text = it.take(300) }, me("اكتب فلم أو الصق رابط", "اكتبي فلم أو الصقي رابط"), modifier.fillMaxWidth(), style = T.body, height = 56.dp,
        keyboard = KeyboardOptions(imeAction = ImeAction.Done), onDone = add,
        trail = { Show(text.isNotBlank()) { RoundButton(Ic.plus, "ضيف للستة", add, size = 40.dp, bg = C0.blue, fg = C0.white, iconSize = 20.dp) } },
    )
}

/** One idea: tick it when it has been watched, or put it on. */
@Composable
fun WishRow(w: Wish, modifier: Modifier = Modifier, bg: androidx.compose.ui.graphics.Color = C0.soft, full: Boolean = true) = Row(
    modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp)).background(bg).padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val tint = if (isBlue(w.who)) C0.blue else C0.heart
    Box(
        Modifier.size(48.dp).tap(if (w.done) "لسه ما حضرناها" else "حضرناها") { Wishes.done(w, !w.done) }, contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(if (w.done) tint else C0.white).border(2.dp, tint, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Show(w.done) { Icon(Ic.tick, C0.white, 16.dp) } }
    }
    Column(Modifier.weight(1f).padding(horizontal = 4.dp).alpha(if (w.done) .55f else 1f)) {
        Txt(w.title, T.label, lines = 2)
        Txt(if (w.who == Us.HER) "رحو اختارته" else "${w.who} اختاره", T.caption, color = C0.grey, lines = 1)
    }
    if (full) RoundButton(Ic.trash, "امسح ${w.title}", { Wishes.drop(w) }, fg = C0.grey, iconSize = 18.dp, size = 44.dp)
    if (!w.done) RoundButton(Ic.play, "شغّل ${w.title}", { Core.watch(w) }, fg = tint, iconSize = 18.dp, size = 44.dp)
}

@Composable
fun WishesScreen(onBack: () -> Unit) {
    val all by Wishes.items.collectAsState()
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { Wishes.refresh() }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
            Head("نحضر شنو لقدام", onBack, sub = if (all.isEmpty()) null else "${all.count { !it.done }} جاية، و${all.count { it.done }} حضرناها")
            WishField(Modifier.padding(20.dp, 16.dp, 20.dp, 8.dp))
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (all.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(24.dp, 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Snacks(Modifier.size(200.dp, 110.dp))
                        Txt("اللستة لسه فاضية", T.title, align = TextAlign.Center)
                        Txt(me("اكتب أول فلم عايز تحضره سوا، وبيظهر عندكم الاتنين.", "اكتبي أول فلم عايزة تحضريه سوا، وبيظهر عندكم الاتنين."), T.body, color = C0.grey, align = TextAlign.Center)
                    }
                }
                items(all.filter { !it.done }, key = { it.id }) { WishRow(it, Modifier.animateItem()) }
                if (all.any { it.done }) item(key = "done") { Txt("حضرناها سوا", T.subtitle, Modifier.padding(top = 16.dp)) }
                items(all.filter { it.done }, key = { it.id }) { WishRow(it, Modifier.animateItem()) }
            }
        }
    }
}
