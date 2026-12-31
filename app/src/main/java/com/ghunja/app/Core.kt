package com.ghunja.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Core.init(this)
    }
}

/**
 * One past session on the home screen: who with, and what was on, so it can carry on from the same minute.
 * [key] is the name of its chat file. [mine] = the film was on this phone.
 */
data class Last(val key: String, val media: Media?, val with: String, val at: Long, val mine: Boolean)

data class Chat(val file: File, val with: String, val at: Long, val slot: Int, val msgs: List<Msg>)

data class Ui(
    val name: String = "",
    val sess: Sess? = null,
    val snap: Snap? = null,
    val msgs: List<Msg> = emptyList(), // id 0 = still waiting to be sent
    val offline: Boolean = false,
    val busy: Boolean = false,
    val toast: String? = null,
    val shared: Media? = null,   // a link that arrived from another app before a session was open
    val invite: String? = null,  // a code that arrived from an invite link
    val lasts: List<Last> = emptyList(),
    val insta: String? = null,   // an Instagram page to open for sharing
    val search: String? = null,  // something from the list without a link: look it up on YouTube
    val typing: Boolean = false, // the other one is writing
    val pulses: Int = 0,         // how many heartbeats arrived in this session
    val loved: Int = 0,          // how many hearts landed on my messages while I was looking
) {
    val me get() = sess?.let { snap?.member(it.slot) }
    val other get() = sess?.let { snap?.member(1 - it.slot) }
    val otherName get() = other?.name ?: "الزول المعاك"
}

/** Everything about the current session. Lives as long as the app process; all calls are on the main thread. */
object Core {
    val ui = MutableStateFlow(Ui())
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val clock = ServerClock { SystemClock.elapsedRealtime() }
    lateinit var app: Application private set
    lateinit var prefs: SharedPreferences private set

    private val gate = Mutex() // one command at a time, in the order they were tapped
    private var loops: Job? = null
    private var live: Live? = null
    /** Ghunja is what the person sees right now. */
    var visible = false; private set
    /** We keep talking to the server while on screen, and while our screen is being shared from behind another app. */
    private val awake get() = visible || Screen.mode.value != null
    private var lastOk = 0L
    private var flushing = false
    private val chatDir get() = File(app.filesDir, "chats").apply { mkdirs() }
    private var chatFile: File? = null

    fun init(a: Application) {
        app = a
        prefs = a.getSharedPreferences("ghunja", Context.MODE_PRIVATE)
        ui.value = Ui(name = prefs.getString("name", "").orEmpty(), lasts = readLasts())
        Wishes.init()
        Pieces.sweep()
        prefs.getString("sess", null)?.let { s ->
            runCatching { parseSess(JSONObject(s)) }.getOrNull()?.let { sess ->
                chatFile = prefs.getString("chat", null)?.let { File(it) }
                ui.update { it.copy(sess = sess, msgs = chatFile?.let { f -> readChat(f) }?.msgs.orEmpty()) }
                begin(sess)
            }
        }
    }

    fun toast(text: String) {
        ui.update { it.copy(toast = text) }
        scope.launch {
            delay(3500)
            ui.update { if (it.toast == text) it.copy(toast = null) else it }
        }
    }

    fun setName(name: String) {
        val clean = name.trim().take(16)
        prefs.edit().putString("name", clean).apply()
        ui.update { it.copy(name = clean) }
    }

    // ---- entering and leaving --------------------------------------------

    /** Something from the list: in this session, or in a new one. Without a link it is looked up on YouTube. */
    fun watch(w: Wish) {
        val m = w.media
        if (m == null) ui.update { it.copy(search = w.title) }
        when {
            ui.value.sess == null -> create(m)
            m != null -> open(m)
        }
    }

    fun create(resume: Media? = null) = enter("create_session", JSONObject().put("p_name", ui.value.name), resume ?: ui.value.shared)

    /** Opens a new session with the same thing at the same minute, when this phone still can. */
    fun resume(l: Last) {
        val live = l.media?.live
        create(l.media?.takeIf { live == null || (live.isFilm && Films.playable(live.key) != null) })
    }

    fun join(code: String) =
        enter("join_session", JSONObject().put("p_code", code).put("p_name", ui.value.name), ui.value.shared)

    private fun enter(call: String, args: JSONObject, open: Media?) {
        if (ui.value.busy) return
        ui.update { it.copy(busy = true) }
        scope.launch {
            try {
                val r = Net.rpc(call, args)
                val snap = parseSnap(r.getJSONObject("state"))
                val sess = Sess(r.getString("token"), r.getInt("slot"), r.getString("channel"), snap.code)
                val file = File(chatDir, "${System.currentTimeMillis()}-${snap.code}.json")
                chatFile = file
                prefs.edit().putString("sess", sess.toJson().toString()).putString("chat", file.path).apply()
                ui.update { it.copy(sess = sess, snap = snap, msgs = emptyList(), offline = false, shared = null, invite = null, pulses = 0, typing = false) }
                begin(sess)
                Wishes.share(sess)
                if (open != null) open(open)
            } catch (e: Refused) {
                toast(
                    when (e.code) {
                        "no_session" -> me("ما في جلسة بالكود دا. اتأكد منه.", "ما في جلسة بالكود دا. اتأكدي منه.")
                        "full" -> "الجلسة دي فيها اتنين خلاص."
                        else -> me("السيرفر مشغول. جرّب بعد دقيقة.", "السيرفر مشغول. جرّبي بعد دقيقة.")
                    }
                )
            } catch (e: IOException) {
                toast(me("ما قدرنا نتصل. شوف النت وجرّب تاني.", "ما قدرنا نتصل. شوفي النت وجرّبي تاني."))
            } finally {
                ui.update { it.copy(busy = false, search = it.search.takeIf { _ -> it.sess != null }) }
            }
        }
    }

    fun leave() {
        val s = ui.value.sess ?: return
        keepLast()
        end()
        scope.launch { runCatching { Net.rpc("leave_session", JSONObject().put("p_token", s.token)) } }
    }

    private fun end() {
        loops?.cancel(); loops = null
        live?.stop(); live = null
        chatFile?.let { f -> if (ui.value.msgs.isEmpty()) f.delete() }
        chatFile = null
        prefs.edit().remove("sess").remove("chat").apply()
        ui.update { it.copy(sess = null, snap = null, msgs = emptyList(), offline = false, insta = null, search = null, typing = false) }
        Screen.end()
        Insta.close()
    }

    // ---- staying in step -------------------------------------------------

    private fun begin(s: Sess) {
        loops?.cancel(); live?.stop()
        lastOk = SystemClock.elapsedRealtime()
        val l = Live(scope, s.channel, onUp = { scope.launch { beat(s) } }) { event, p ->
            scope.launch {
                if (ui.value.sess != s) return@launch
                when (event) {
                    "state" -> runCatching { parseSnap(p) }.getOrNull()?.let { accept(it) }
                    "chat" -> runCatching { parseMsg(p) }.getOrNull()?.let { addMsgs(listOf(it)) }
                    "rtc" -> Line.onNote(p)
                    "hey" -> hey(p.optString("t"), p.optString("s"))
                }
            }
        }
        live = l
        if (awake) l.start()
        loops = scope.launch {
            launch {
                while (isActive) {
                    if (awake) beat(s)
                    delay(if (l.up) 4000 else 2000)
                }
            }
            launch {
                var n = 0
                while (isActive) {
                    delay(1000)
                    val off = awake && SystemClock.elapsedRealtime() - lastOk > 9000
                    if (off != ui.value.offline) ui.update { it.copy(offline = off) }
                    if (++n % 10 == 0) keepLast()
                }
            }
        }
    }

    /** The screen is on Ghunja, or not. Away from the screen we go quiet, and the other phone holds. */
    fun setVisible(on: Boolean) {
        visible = on
        val s = ui.value.sess ?: return
        if (on) {
            lastOk = SystemClock.elapsedRealtime()
            live?.start()
            CastService.clearChat()
            scope.launch { beat(s) }
        } else {
            keepLast()
            if (!awake) live?.stop()
        }
    }

    // ---- little things between the two phones ---------------------------------

    private var typedAt = 0L
    private var typingEnds: Job? = null

    private fun hey(what: String, src: String) {
        when (what) {
            "typing" -> {
                ui.update { it.copy(typing = true) }
                typingEnds?.cancel()
                typingEnds = scope.launch { delay(4500); ui.update { it.copy(typing = false) } }
            }
            "pulse" -> {
                ui.update { it.copy(pulses = it.pulses + 1) }
                if (visible) buzz()
            }
            "list" -> Wishes.refresh()
            "blocked" -> throughServer(src)
        }
    }

    fun hint(what: String, src: String = "") { live?.cast("hey", JSONObject().put("t", what).put("s", src)) }

    fun typing() {
        val t = SystemClock.elapsedRealtime()
        if (t - typedAt > 2500) { typedAt = t; hint("typing") }
    }

    /** Sends a heartbeat. False when the other phone is not here to feel it. */
    fun pulse(): Boolean {
        val o = ui.value.other
        if (o == null || o.gone || o.wait == "offline" || ui.value.offline) return false
        hint("pulse")
        if (!prefs.getBoolean("pulsed", false)) prefs.edit().putBoolean("pulsed", true).apply()
        return true
    }

    /** Lub-dub, twice. */
    private fun buzz() {
        val v = app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        runCatching { v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 45, 90, 70, 420, 45, 90, 70), intArrayOf(0, 160, 0, 255, 0, 160, 0, 255), -1)) }
    }

    private suspend fun beat(s: Sess) {
        val since = ui.value.msgs.maxOfOrNull { it.id } ?: 0
        try {
            val r = timed("beat", JSONObject().put("p_token", s.token).put("p_since", since))
            if (ui.value.sess != s) return
            addMsgs(parseMsgs(r.optJSONArray("messages")))
            flush()
        } catch (e: Refused) {
            if (e.code == "no_session" && ui.value.sess == s) { end(); toast("الجلسة دي انتهت.") }
        } catch (_: IOException) {
        }
    }

    private suspend fun timed(call: String, args: JSONObject): JSONObject {
        val t0 = SystemClock.elapsedRealtime()
        val r = Net.rpc(call, args)
        val t1 = SystemClock.elapsedRealtime()
        lastOk = t1
        r.optJSONObject("state")?.let {
            val snap = parseSnap(it)
            clock.sample(t0, t1, snap.now)
            accept(snap)
        }
        return r
    }

    private fun accept(new: Snap) {
        ui.update { u ->
            val old = u.snap
            if (u.sess == null || u.sess.code != new.code || (old != null && old.code == new.code && new.rev < old.rev)) return@update u
            // Broadcasts leave the film key out; keep the one we have.
            val film = new.film?.let { f -> if (f.key == null && old?.film?.id == f.id) f.copy(key = old.film.key) else f }
            u.copy(snap = new.copy(film = film))
        }
        Films.onState(ui.value)
        Screen.onState(ui.value)
    }

    /** Sends a command. [guess] shows its effect at once; the server's answer then replaces it. */
    private fun command(call: String, args: JSONObject, guess: ((Snap) -> Snap)? = null) {
        val s = ui.value.sess ?: return
        if (guess != null) ui.update { u -> u.copy(snap = u.snap?.let(guess)) }
        scope.launch {
            gate.withLock {
                if (ui.value.sess != s) return@launch
                args.put("p_token", s.token)
                repeat(3) { attempt ->
                    try {
                        timed(call, args)
                        return@launch
                    } catch (_: Refused) {
                        return@launch
                    } catch (_: IOException) {
                        if (attempt < 2) delay(700)
                    }
                }
                beat(s) // could not send: show what is really going on
            }
        }
    }

    private var indirect = "" // the session in which the phones turned out not to reach each other

    fun directFailed() { indirect = ui.value.sess?.token.orEmpty() }

    /** The other phone cannot reach this one: carry on with the same film, sent through the server. */
    private fun throughServer(srcId: String) {
        val u = ui.value
        val src = u.snap?.src ?: return
        val live = src.live ?: return
        if (src.id != srcId || src.by != u.sess?.slot || live.mode != LiveRef.FILM) return
        indirect = u.sess.token
        open(Media("live", src.ref, src.title, position(u.snap)))
    }

    /** Notes a fault for whoever repairs the app: technical words only, never titles, names or messages. */
    fun trouble(what: String, detail: String = "") {
        val s = ui.value.sess ?: return
        scope.launch {
            try {
                Net.rpc("trouble", JSONObject().put("p_token", s.token).put("p_what", what).put("p_detail", detail).put("p_app", BuildConfig.VERSION_NAME))
            } catch (_: IOException) {
            } catch (_: Refused) {
            }
        }
    }

    fun open(asked: Media) {
        // A film goes straight from phone to phone when that works, and through the server when this session showed it does not.
        val m = asked.live?.takeIf { it.isFilm }?.let { asked.copy(ref = it.copy(mode = if (indirect == ui.value.sess?.token) LiveRef.PIECES else LiveRef.FILM).text()) } ?: asked
        // A reel opens in Ghunja's Instagram page; the person shares it from there.
        if (m.kind == "reel") { ui.update { it.copy(insta = m.ref) }; return }
        val src = JSONObject().put("kind", m.kind).put("ref", m.ref).put("title", m.title)
        command("set_src", JSONObject().put("p_src", src).put("p_pos", m.start))
    }

    fun act(what: String, pos: Double? = null) {
        val src = ui.value.snap?.src ?: return
        command("act", JSONObject().put("p_src", src.id).put("p_act", what).put("p_pos", pos ?: JSONObject.NULL)) { s ->
            val now = clock.now()
            val playing = when (what) { "play" -> true; "pause" -> false; else -> s.playing }
            val held = s.members.any { !it.gone && it.wait != null && !it.skip }
            s.copy(playing = playing, running = playing && !held, pos = pos ?: Sync.target(s.running, s.pos, s.posAt, now), posAt = now)
        }
    }

    /** null = ready, "buffer" = loading, "stuck" = it will not open on this phone. */
    fun setWait(src: String, wait: String?) = command("wait_say", JSONObject().put("p_src", src).put("p_wait", wait ?: JSONObject.NULL))
    /** Start without waiting any longer; the other phone catches up when it can. */
    fun startNow() = command("start_now", JSONObject())
    fun goAlone() = command("go_alone", JSONObject())
    fun clearSrc() { keepLast(); command("clear_src", JSONObject()) }

    /** A short note straight to the other phone. It may get lost; the caller repeats what matters. */
    fun note(j: JSONObject) { live?.cast("rtc", j) }

    /** Seconds into the video right now, for everyone. */
    fun position(s: Snap): Double = Sync.target(s.running, s.pos, s.posAt, clock.now())

    private fun keepLast() {
        val u = ui.value
        val s = u.snap ?: return
        val key = chatFile?.name ?: return
        val before = u.lasts.firstOrNull { it.key == key }
        val src = s.src
        if (u.other == null && src == null && before == null) return // nobody came and nothing was on
        val media = src?.let { Media(it.kind, it.ref, it.title, position(s)) } ?: before?.media
        val mine = src?.let { it.by == u.sess?.slot } ?: before?.mine ?: false
        val now = Last(key, media, u.otherName, key.substringBefore('-').toLongOrNull() ?: 0L, mine)
        if (now != before) saveLasts((listOf(now) + u.lasts.filter { it.key != key }).take(2))
    }

    /** Forgets a past session, its chat included. */
    fun forget(l: Last) {
        File(chatDir, l.key).delete()
        saveLasts(ui.value.lasts - l)
    }

    private fun saveLasts(list: List<Last>) {
        ui.update { it.copy(lasts = list) }
        val a = JSONArray()
        for (l in list) a.put(
            JSONObject().put("key", l.key).put("with", l.with).put("at", l.at).put("mine", l.mine).apply {
                l.media?.let { put("kind", it.kind).put("ref", it.ref).put("title", it.title).put("pos", it.start) }
            }
        )
        prefs.edit().putString("lasts", a.toString()).apply()
    }

    private fun readLasts(): List<Last> = runCatching {
        val a = JSONArray(prefs.getString("lasts", null) ?: return emptyList())
        (0 until a.length()).map { a.getJSONObject(it) }.map { j ->
            val media = if (j.has("kind")) Media(j.getString("kind"), j.getString("ref"), j.getString("title"), j.getDouble("pos")) else null
            Last(j.getString("key"), media, j.getString("with"), j.getLong("at"), j.getBoolean("mine"))
        }
    }.getOrDefault(emptyList())

    /** The player knows the title before the server does (YouTube tells us once it loads). */
    fun titleSeen(srcId: String, title: String) = ui.update { u ->
        val src = u.snap?.src
        if (src == null || src.id != srcId || src.title.isNotEmpty() || title.isEmpty()) u
        else u.copy(snap = u.snap.copy(src = src.copy(title = title)))
    }

    // ---- chat ------------------------------------------------------------

    /** Puts a heart on a message, or takes it back. */
    fun heart(m: Msg) = say(HEART, m.cid)

    fun say(text: String, re: String? = null) {
        val u = ui.value
        val s = u.sess ?: return
        val body = text.trim().take(1000)
        if (body.isEmpty()) return
        ui.update { it.copy(msgs = it.msgs + Msg(0, s.slot, UUID.randomUUID().toString(), body, System.currentTimeMillis(), re)) }
        writeChat()
        scope.launch { flush() }
    }

    private suspend fun flush() {
        if (flushing) return
        flushing = true
        try {
            while (true) {
                val s = ui.value.sess ?: return
                val m = ui.value.msgs.firstOrNull { it.id == 0L } ?: return
                val r = Net.rpc("tell", JSONObject().put("p_token", s.token).put("p_cid", m.cid).put("p_body", m.body).put("p_re", m.re ?: JSONObject.NULL))
                addMsgs(listOf(m.copy(id = r.getLong("id"))))
            }
        } catch (_: IOException) { // stays queued; the next beat tries again
        } catch (_: Refused) {
        } finally {
            flushing = false
        }
    }

    private fun addMsgs(new: List<Msg>) {
        if (new.isEmpty()) return
        val was = ui.value
        ui.update { u ->
            val by = LinkedHashMap<String, Msg>()
            u.msgs.forEach { by[it.cid] = it }
            new.forEach { by[it.cid] = it }
            u.copy(msgs = by.values.sortedWith(compareBy({ if (it.id == 0L) Long.MAX_VALUE else it.id }, { it.at })))
        }
        writeChat()
        val news = new.filter { m -> m.slot != was.sess?.slot && was.msgs.none { it.cid == m.cid } }
        if (news.isEmpty()) return
        val mine = was.msgs.filter { it.slot == was.sess?.slot }.map { it.cid }.toSet()
        ui.update { u -> u.copy(typing = false, loved = u.loved + news.count { it.isHeart && it.re in mine }) }
        if (!visible && awake) talk(news).lastOrNull()?.let { CastService.chat(was.otherName, it.body) }
    }

    private fun writeChat() {
        val f = chatFile ?: return
        val u = ui.value
        val s = u.sess ?: return
        val j = JSONObject().put("with", u.otherName).put("slot", s.slot)
            .put("msgs", JSONArray().apply { u.msgs.forEach { put(it.toJson()) } })
        val text = j.toString()
        runCatching { f.writeText(text) }
    }

    private fun readChat(f: File): Chat? = runCatching {
        val j = JSONObject(f.readText())
        Chat(f, j.getString("with"), f.name.substringBefore('-').toLong(), j.getInt("slot"), parseMsgs(j.getJSONArray("msgs")))
    }.getOrNull()

    fun chats(): List<Chat> =
        chatDir.listFiles().orEmpty().filter { it != chatFile }.mapNotNull { readChat(it) }.filter { talk(it.msgs).isNotEmpty() }.sortedByDescending { it.at }
}
