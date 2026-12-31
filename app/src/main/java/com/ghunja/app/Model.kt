package com.ghunja.app

import org.json.JSONArray
import org.json.JSONObject

/** What the two phones are watching. [ref] is a YouTube id, a page or file link, or a film id. */
data class Src(val id: String, val kind: String, val ref: String, val title: String, val by: Int)

/**
 * What a "live" source is: a film, Instagram or the whole screen, played on one phone and sent as it plays to the other.
 * [key] names the film on the phone that has it; [length] lets the other phone draw the time bar.
 */
data class LiveRef(val mode: String, val key: String = "", val length: Double = 0.0) {
    fun text(): String = JSONObject().put("m", mode).put("k", key).put("d", length).toString()

    /** A film from one phone's own storage, however it travels: it has a time bar, and both of them steer it. */
    val isFilm get() = mode == FILM || mode == PIECES

    companion object {
        const val FILM = "film"
        const val PIECES = "pieces" // a film too, but through the server
        const val INSTA = "insta"
        const val SCREEN = "screen"
        fun of(kind: String, ref: String): LiveRef? = if (kind != "live") null else runCatching {
            val j = JSONObject(ref)
            LiveRef(j.getString("m"), j.optString("k"), j.optDouble("d", 0.0))
        }.getOrNull()
    }
}

val Src.live get() = LiveRef.of(kind, ref)
val Media.live get() = LiveRef.of(kind, ref)

/** [wait]: load, buffer, stuck (will not open there) or offline. [skip] = the video goes on without waiting for this one. */
data class Member(val slot: Int, val name: String, val wait: String?, val gone: Boolean, val skip: Boolean = false)

data class Film(
    val id: String, val slot: Int, val name: String, val size: Long,
    val partSize: Int, val parts: Int, val sent: Int, val got: Int, val key: String?,
)

/** The shared state, exactly as the server last described it. Times are server milliseconds. */
data class Snap(
    val now: Long, val rev: Long, val code: String, val src: Src?,
    val playing: Boolean, val running: Boolean, val pos: Double, val posAt: Long,
    val members: List<Member>, val film: Film?,
) {
    fun member(slot: Int) = members.firstOrNull { it.slot == slot }
}

/** One message. [re] is the [cid] of the message it answers. A bare [HEART] with [re] is a heart on that message. */
data class Msg(val id: Long, val slot: Int, val cid: String, val body: String, val at: Long, val re: String? = null)

data class Sess(val token: String, val slot: Int, val channel: String, val code: String)

private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k)
private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

fun parseSnap(j: JSONObject): Snap = Snap(
    now = j.getLong("now"),
    rev = j.getLong("rev"),
    code = j.getString("code"),
    src = j.optJSONObject("src")?.let {
        Src(it.getString("id"), it.getString("kind"), it.str("ref").orEmpty(), it.str("title").orEmpty(), it.optInt("by"))
    },
    playing = j.getBoolean("playing"),
    running = j.getBoolean("running"),
    pos = j.getDouble("pos"),
    posAt = j.getLong("pos_at"),
    members = j.optJSONArray("members")?.objects().orEmpty().map {
        Member(it.getInt("slot"), it.getString("name"), it.str("wait"), it.getBoolean("gone"), it.optBoolean("skip"))
    },
    film = j.optJSONObject("film")?.let {
        Film(
            it.getString("id"), it.getInt("slot"), it.getString("name"), it.getLong("size"),
            it.getInt("part_size"), it.getInt("parts"), it.getInt("sent"), it.getInt("got"), it.str("key"),
        )
    },
)

fun parseMsg(j: JSONObject) =
    Msg(j.optLong("id"), j.getInt("slot"), j.getString("cid"), j.getString("body"), j.getLong("at"), j.str("re")?.takeIf { it.isNotEmpty() })

fun parseMsgs(a: JSONArray?): List<Msg> = a?.objects().orEmpty().map(::parseMsg)

fun Msg.toJson(): JSONObject =
    JSONObject().put("id", id).put("slot", slot).put("cid", cid).put("body", body).put("at", at).put("re", re ?: JSONObject.NULL)

fun Sess.toJson(): JSONObject =
    JSONObject().put("token", token).put("slot", slot).put("channel", channel).put("code", code)

fun parseSess(j: JSONObject) =
    Sess(j.getString("token"), j.getInt("slot"), j.getString("channel"), j.getString("code"))
