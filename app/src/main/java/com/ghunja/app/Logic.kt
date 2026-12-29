package com.ghunja.app

import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

// Everything here is plain Kotlin with no Android in it, so it runs in ordinary unit tests.

// ---- where should the video be right now? ----------------------------------

object Sync {
    /** Seconds into the video at server time [now]. Before a planned start this is the start position. */
    fun target(running: Boolean, pos: Double, posAt: Long, now: Long): Double =
        if (running) pos + max(0L, now - posAt) / 1000.0 else pos

    /** 3, 2, 1 while a planned start is still ahead, else 0. */
    fun countdown(running: Boolean, posAt: Long, now: Long): Int =
        if (!running || now >= posAt) 0 else ceil((posAt - now) / 1000.0).toInt().coerceIn(1, 3)

    sealed interface Fix {
        data object None : Fix
        data class Speed(val rate: Float) : Fix
        data class Jump(val to: Double) : Fix
    }

    /**
     * How to close the gap between my player and the shared position.
     * Small gaps are closed by playing slightly faster or slower, which nobody notices; big ones by a jump.
     * [seekCost] is how long the last jump took to start playing, so the next one aims ahead by that much.
     */
    fun fix(mine: Double, target: Double, canSpeed: Boolean, sinceJumpMs: Long, seekCost: Double): Fix {
        val gap = target - mine
        val limit = if (canSpeed) 1.5 else 1.0
        if (abs(gap) > limit) {
            // Give a jump time to land before judging it, unless we are far off (someone else moved the bar).
            if (sinceJumpMs < 4000 && abs(gap) < 5) return Fix.None
            return Fix.Jump(max(0.0, target + if (gap > 0) seekCost.coerceIn(0.0, 2.0) else 0.0))
        }
        if (!canSpeed) return Fix.None
        return when {
            gap > 0.12 -> Fix.Speed(if (gap > 0.5) 1.08f else 1.04f)
            gap < -0.12 -> Fix.Speed(if (gap < -0.5) 0.92f else 0.96f)
            else -> Fix.Speed(1f)
        }
    }
}

/** Server clock, estimated from request round trips. The fastest recent trip gives the best estimate. */
class ServerClock(private val local: () -> Long) {
    private val samples = ArrayDeque<Pair<Long, Long>>() // round trip, offset
    @Volatile private var offset = 0L
    val known get() = samples.isNotEmpty()

    @Synchronized fun sample(sentAt: Long, gotAt: Long, serverNow: Long) {
        samples.addLast((gotAt - sentAt) to (serverNow - (sentAt + gotAt) / 2))
        if (samples.size > 12) samples.removeFirst()
        offset = samples.minBy { it.first }.second
    }

    fun now(): Long = local() + offset
}

// ---- links -----------------------------------------------------------------

/** Something that can be opened in a session. */
data class Media(val kind: String, val ref: String, val title: String = "", val start: Double = 0.0)

object Links {
    private val url = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val ytId = Regex("""(?:youtu\.be/|/(?:shorts|live|embed|v)/|[?&]v=)([\w-]{11})(?![\w-])""")
    private val ytTime = Regex("""[?&](?:t|start)=(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s?)?(?=&|#|$)""")
    private val reel = Regex("""/(?:reel|reels|p|tv)/([\w-]+)""")
    private val file = Regex("""\.(mp4|m4v|mkv|webm|mov|m3u8)$""", RegexOption.IGNORE_CASE)
    private val code = Regex("""^[2-9A-HJ-NP-Z]{4}$""")

    private fun host(u: String) =
        u.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').substringBefore(':').lowercase(Locale.ROOT)

    private fun under(host: String, domain: String) = host == domain || host.endsWith(".$domain")

    /** Finds the first link in shared or pasted text that Ghunja can open. */
    fun media(text: String): Media? {
        for (m in url.findAll(text)) {
            val u = m.value.trimEnd('.', ',', ')', '،', '؟')
            val h = host(u)
            when {
                under(h, "youtube.com") || h == "youtu.be" || under(h, "youtube-nocookie.com") -> {
                    val id = ytId.find(u)?.groupValues?.get(1) ?: continue
                    return Media("youtube", id, start = ytTime.find(u)?.let(::seconds) ?: 0.0)
                }
                under(h, "instagram.com") -> {
                    val id = reel.find(u)?.groupValues?.get(1)
                    if (id != null) return Media("reel", "https://www.instagram.com/reel/$id/")
                    if ("/share/" in u) return Media("reel", u)
                }
                file.containsMatchIn(u.substringBefore('?').substringBefore('#')) ->
                    return Media("link", u, u.substringBefore('?').substringAfterLast('/'))
            }
        }
        return null
    }

    private fun seconds(m: MatchResult): Double {
        fun part(i: Int) = m.groupValues[i].toLongOrNull() ?: 0L
        return (part(1) * 3600 + part(2) * 60 + part(3)).toDouble()
    }

    private val watch = Regex("""/(?:watch|shorts/|live/)""")

    /** A YouTube page that is one video, as opened inside Ghunja's own browsing screen. */
    fun video(page: String): Media? = if (watch.containsMatchIn(page)) media(page)?.takeIf { it.kind == "youtube" } else null

    fun cleanCode(s: String) = s.uppercase(Locale.ROOT).filter { it.isLetterOrDigit() && it.code < 128 }.take(4)
    fun isCode(s: String) = code.matches(s)

    /** The code inside an invite link: ghunja://join/7K4M or https://…/?c=7K4M */
    fun inviteCode(link: String?): String? =
        link?.trimEnd('/')?.substringAfterLast('/')?.substringAfterLast('=')?.let(::cleanCode)?.takeIf(::isCode)
}

// ---- chat ------------------------------------------------------------------

const val HEART = "\u2764\uFE0F"

val Msg.isHeart get() = re != null && body == HEART

/** The messages people read: hearts sit on them instead of standing on their own. */
fun talk(all: List<Msg>): List<Msg> = all.filter { !it.isHeart }

/** Who put a heart on which message. A second heart from the same person takes it back. */
fun hearts(all: List<Msg>): Map<String, Set<Int>> {
    val out = HashMap<String, MutableSet<Int>>()
    for (m in all) if (m.isHeart) out.getOrPut(m.re!!) { mutableSetOf() }.let { if (!it.add(m.slot)) it.remove(m.slot) }
    return out.filterValues { it.isNotEmpty() }
}

/** One to three emoji and nothing else: worth showing large. */
fun onlyEmoji(text: String): Boolean {
    var shown = 0
    var joined = false
    var i = 0
    while (i < text.length) {
        val c = text.codePointAt(i)
        i += Character.charCount(c)
        when {
            c == 0x200D -> joined = true
            c == 0xFE0F || c in 0x1F3FB..0x1F3FF -> {}
            c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c == 0x2B50 -> { if (!joined) shown++; joined = false }
            else -> return false
        }
    }
    return shown in 1..3
}

// ---- live sound -------------------------------------------------------------

/** Asks the sender for stereo sound at a music bitrate; phone calls otherwise get mono. [sdp] is the answer we send back. */
fun askStereo(sdp: String): String {
    val type = Regex("""a=rtpmap:(\d+) opus/48000""", RegexOption.IGNORE_CASE).find(sdp)?.groupValues?.get(1) ?: return sdp
    val want = "stereo=1;sprop-stereo=1;maxaveragebitrate=96000"
    val lines = sdp.split("\r\n").toMutableList()
    val at = lines.indexOfFirst { it.startsWith("a=fmtp:$type ") }
    if (at >= 0) lines[at] = lines[at] + ";" + want
    else lines.add(lines.indexOfFirst { it.startsWith("a=rtpmap:$type ") } + 1, "a=fmtp:$type $want")
    return lines.joinToString("\r\n")
}

/** A part of the screen as even numbers inside a picture of [w] x [h], which is what video encoders need. */
data class Cut(val x: Int, val y: Int, val w: Int, val h: Int)

/** Where the box [l],[t],[r],[b] of a screen of [sw] x [sh] lies in a picture of it that is [w] x [h]. Null if nothing is left. */
fun cut(l: Int, t: Int, r: Int, b: Int, sw: Int, sh: Int, w: Int, h: Int): Cut? {
    if (sw <= 0 || sh <= 0) return null
    fun part(v: Int, of: Int, to: Int) = (v.coerceIn(0, of).toLong() * to / of).toInt()
    val x = (part(l, sw, w) + 1) / 2 * 2
    val y = (part(t, sh, h) + 1) / 2 * 2
    val cw = (part(r, sw, w) - x) / 2 * 2
    val ch = (part(b, sh, h) - y) / 2 * 2
    return if (cw < 32 || ch < 32) null else Cut(x, y, cw, ch)
}

// ---- film size -------------------------------------------------------------

/** Target for shrinking a film. [video] is bits per second for the picture; sound adds [AUDIO]. */
enum class Quality(val label: String, val note: String, val height: Int, val video: Int) {
    Light("خفيف", "الأنسب للنت الضعيف", 360, 320_000),
    Medium("وسط", "أوضح على الموبايل", 480, 650_000),
    Original("الأصلي", "بدون تصغير", 0, 0);

    fun bytes(durationMs: Long, original: Long): Long =
        if (this == Original) original else minOf(original, (video + AUDIO).toLong() * durationMs / 8000)

    companion object { const val AUDIO = 128_000 }
}

fun sizeText(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.1f", bytes / 1e9).removeSuffix(".0") + " جيجا"
    else -> "${max(1, (bytes + 500_000) / 1_000_000)} ميجا"
}

fun timeText(seconds: Double): String {
    val s = max(0.0, seconds).toLong()
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

// ---- film parts ------------------------------------------------------------

object Parts {
    const val SIZE = 2_000_000

    fun count(size: Long) = ((size + SIZE - 1) / SIZE).toInt()
    fun length(size: Long, partSize: Int, part: Int) = minOf(partSize.toLong(), size - part.toLong() * partSize).toInt()

    /** Each part is sealed with the film's key and its own number, so a swapped or damaged part is rejected. */
    fun seal(key: ByteArray, part: Int, plain: ByteArray): ByteArray = cipher(Cipher.ENCRYPT_MODE, key, part).doFinal(plain)
    fun open(key: ByteArray, part: Int, sealed: ByteArray): ByteArray = cipher(Cipher.DECRYPT_MODE, key, part).doFinal(sealed)

    private fun cipher(mode: Int, key: ByteArray, part: Int): Cipher {
        // A key is used for one film only, so the part number never repeats under it.
        val iv = ByteArray(12)
        for (i in 0..3) iv[11 - i] = (part ushr (8 * i)).toByte()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }
    }

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
