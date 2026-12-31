package com.ghunja.app

import org.junit.Assert.assertFalse
import java.nio.ByteOrder
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test fun position() {
        assertEquals(12.5, Sync.target(true, 10.0, 1000, 3500), 1e-9)
        assertEquals(10.0, Sync.target(false, 10.0, 1000, 3500), 1e-9)
        assertEquals(10.0, Sync.target(true, 10.0, 5000, 3500), 1e-9)
        assertEquals(3, Sync.countdown(true, 5000, 1600))
        assertEquals(1, Sync.countdown(true, 5000, 4900))
        assertEquals(0, Sync.countdown(true, 5000, 5000))
    }

    @Test fun drift() {
        assertEquals(Sync.Fix.Speed(1f), Sync.fix(10.0, 10.05, true, 9000, 0.0))
        assertEquals(Sync.Fix.Speed(1.04f), Sync.fix(10.0, 10.3, true, 9000, 0.0))
        assertEquals(Sync.Fix.Speed(0.92f), Sync.fix(11.0, 10.0, true, 9000, 0.0))
        assertEquals(Sync.Fix.Jump(13.5), Sync.fix(10.0, 13.0, true, 9000, 0.5))
        assertEquals(Sync.Fix.Jump(10.0), Sync.fix(13.0, 10.0, true, 9000, 0.5))
        assertEquals(Sync.Fix.None, Sync.fix(10.0, 13.0, true, 1000, 0.5)) // the last jump is still landing
        assertEquals(Sync.Fix.Jump(100.0), Sync.fix(10.0, 100.0, true, 1000, 0.0)) // someone moved the bar
        assertEquals(Sync.Fix.None, Sync.fix(10.0, 10.8, false, 9000, 0.0))
    }

    @Test fun clockTrustsFastestTrip() {
        val c = ServerClock { 0 }
        c.sample(0, 2000, 6500) // slow trip, estimate off by a lot
        c.sample(3000, 3100, 8050)
        assertEquals(5000, c.now())
    }

    @Test fun links() {
        assertEquals("dQw4w9WgXcQ", Links.media("شوف دا https://youtu.be/dQw4w9WgXcQ?si=abc")!!.ref)
        assertEquals("dQw4w9WgXcQ", Links.media("https://m.youtube.com/watch?app=desktop&v=dQw4w9WgXcQ&t=1m5s")!!.ref)
        assertEquals(65.0, Links.media("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=1m5s")!!.start, 0.0)
        assertEquals(90.0, Links.media("https://youtu.be/dQw4w9WgXcQ?t=90")!!.start, 0.0)
        assertEquals("youtube", Links.media("https://www.youtube.com/shorts/dQw4w9WgXcQ")!!.kind)
        assertEquals("https://www.instagram.com/reel/C1a-B_c/", Links.media("https://www.instagram.com/reel/C1a-B_c/?igsh=x==")!!.ref)
        assertEquals("reel", Links.media("https://www.instagram.com/share/r/BAxyz")!!.kind)
        assertEquals("film.mp4", Links.media("http://cdn.example.com/a/film.mp4?k=1")!!.title)
        assertEquals("link", Links.media("https://x.example.com/live.m3u8")!!.kind)
        assertNull(Links.media("https://example.com/page"))
        assertNull(Links.media("https://notyoutube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(Links.media("هلا"))
    }

    @Test fun codes() {
        assertEquals("7K4M", Links.inviteCode("ghunja://join/7K4M"))
        assertEquals("7K4M", Links.inviteCode("https://someone.github.io/ghunja/?c=7k4m"))
        assertNull(Links.inviteCode("ghunja://join/"))
        assertNull(Links.inviteCode(null))
        assertTrue(!Links.isCode("O0I1"))
    }

    @Test fun sizes() {
        val twoHours = 7_200_000L
        assertEquals("403 ميجا", sizeText(Quality.Light.bytes(twoHours, 1_500_000_000)))
        assertEquals("700 ميجا", sizeText(Quality.Medium.bytes(twoHours, 1_500_000_000)))
        assertEquals("1.5 جيجا", sizeText(Quality.Original.bytes(twoHours, 1_500_000_000)))
        assertEquals("300 ميجا", sizeText(Quality.Light.bytes(twoHours, 300_000_000))) // never grows a small film
        assertEquals("1:45:00", timeText(6300.0))
        assertEquals("0:09", timeText(9.9))
    }

    @Test fun parts() {
        val size = 5_000_001L
        assertEquals(3, Parts.count(size))
        assertEquals(listOf(2_000_000, 2_000_000, 1_000_001), (0..2).map { Parts.length(size, Parts.SIZE, it) })
        assertEquals(2, Parts.count(4_000_000))
        val key = ByteArray(32) { it.toByte() }
        assertArrayEquals(key, Parts.unhex(Parts.hex(key)))
        val plain = ByteArray(1000) { (it * 7).toByte() }
        val sealed = Parts.seal(key, 258, plain)
        assertArrayEquals(plain, Parts.open(key, 258, sealed))
        assertThrows(Exception::class.java) { Parts.open(key, 257, sealed) }
        sealed[5] = (sealed[5] + 1).toByte()
        assertThrows(Exception::class.java) { Parts.open(key, 258, sealed) }
    }

    @Test fun aVideoPageIsRecognisedWhileBrowsing() {
        assertEquals("jNQXAC9IVRw", Links.video("https://m.youtube.com/watch?v=jNQXAC9IVRw&pp=abc")?.ref)
        assertEquals("jNQXAC9IVRw", Links.video("https://m.youtube.com/shorts/jNQXAC9IVRw")?.ref)
        assertNull(Links.video("https://m.youtube.com/"))
        assertNull(Links.video("https://m.youtube.com/results?search_query=film"))
        assertNull(Links.video("https://m.youtube.com/@somebody/videos"))
        assertNull(Links.video("https://www.instagram.com/reel/abc/"))
    }

    @Test fun stereoIsAskedForInTheAnswer() {
        val sdp = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111 63\r\na=rtpmap:111 opus/48000/2\r\na=fmtp:111 minptime=10;useinbandfec=1\r\na=rtpmap:63 red/48000/2\r\n"
        val out = askStereo(sdp)
        assertTrue("a=fmtp:111 minptime=10;useinbandfec=1;stereo=1;sprop-stereo=1;maxaveragebitrate=96000\r\n" in out)
        assertTrue(out.endsWith("red/48000/2\r\n"))
        assertTrue("a=fmtp:111 stereo=1" in askStereo(sdp.replace("a=fmtp:111 minptime=10;useinbandfec=1\r\n", "")))
        assertEquals("v=0\r\n", askStereo("v=0\r\n"))
    }

    @Test fun onlyTheChosenBoxLeavesTheScreen() {
        assertEquals(Cut(0, 0, 720, 1600), cut(0, 0, 1080, 2400, 1080, 2400, 720, 1600))
        val c = cut(0, 301, 1080, 1999, 1080, 2400, 720, 1600)!!
        assertEquals(0, c.y % 2); assertEquals(0, c.h % 2)
        assertTrue(c.y >= 301 * 1600 / 2400) // never a line above the box
        assertTrue(c.y + c.h <= 1999 * 1600 / 2400 + 1) // nor below it
        assertNull(cut(0, 0, 10, 10, 1080, 2400, 720, 1600))
        assertNull(cut(0, 0, 10, 10, 0, 0, 720, 1600))
    }

    /** A ramp makes every moment of the film recognisable by its loudness. */
    private fun ramp(rate: Int, channels: Int, from: Int, frames: Int): ByteBuffer {
        val b = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) repeat(channels) { b.putShort(((from + i).toLong() * 30_000 / (rate * 2)).toShort()) }
        b.flip()
        return b
    }

    @Test fun soundLeavesWhenItIsHeardNotWhenItIsHandedOver() {
        for (rate in listOf(48_000, 44_100, 32_000)) for (channels in listOf(1, 2)) {
            val line = SoundLine()
            line.format(rate, channels, false, true)
            val start = 1_000_000_000_000L // players count film time from an arbitrary large number
            // Two seconds handed over at once, far ahead of what is heard.
            val piece = rate / 50
            for (i in 0 until 100) line.put(ramp(rate, channels, i * piece, piece), start + i * 20_000L)
            val out = ByteBuffer.allocateDirect(SoundLine.FRAMES * 4)
            assertFalse("nothing before play", line.take(out, 0))
            line.run(true)
            assertFalse("nothing before the clock is known", line.take(out, 0))
            for (step in 0 until 100) {
                val nanos = step * 10_000_000L
                if (step % 5 == 0) line.clock(start + 500_000 + step * 10_000L, nanos)
                out.clear()
                assertTrue(line.take(out, nanos))
                out.order(ByteOrder.nativeOrder())
                val got = out.getShort(0) * 2.0 / 30_000 // seconds into the film
                assertEquals("rate $rate step $step", 0.5 + step * 0.01, got, 0.003)
            }
            line.run(false)
            assertFalse("silent while paused", line.take(out, 0))
            line.run(true); line.drop(); line.clock(start, 0)
            assertFalse("silent after a jump", line.take(out, 0))
        }
    }

    @Test fun surroundSoundKeepsTheSpeechAndStaysInRange() {
        val line = SoundLine()
        line.format(48_000, 6, true, true)
        val b = ByteBuffer.allocate(4800 * 6 * 4).order(ByteOrder.nativeOrder())
        repeat(4800) { b.putFloat(1f).putFloat(0f).putFloat(1f).putFloat(1f).putFloat(1f).putFloat(0f) }
        b.flip()
        line.put(b, 0)
        assertEquals("the player's own buffer is untouched", 0, b.position())
        line.clock(50_000, 0); line.run(true)
        val out = ByteBuffer.allocateDirect(SoundLine.FRAMES * 4)
        assertTrue(line.take(out, 0))
        out.order(ByteOrder.nativeOrder())
        assertEquals(32767, out.getShort(0).toInt())
        assertEquals(0.6, out.getShort(2) / 32767.0, 0.01)
    }

    private fun msg(slot: Int, cid: String, body: String, re: String? = null) = Msg(1, slot, cid, body, 0, re)

    @Test fun heartsSitOnMessages() {
        val all = listOf(msg(0, "a", "هلا"), msg(1, "b", HEART, "a"), msg(1, "c", HEART), msg(1, "d", "أهلين", "a"))
        assertEquals(listOf("a", "c", "d"), talk(all).map { it.cid }) // a heart on nothing is a message
        assertEquals(mapOf("a" to setOf(1)), hearts(all))
        assertEquals(emptyMap<String, Set<Int>>(), hearts(all + msg(1, "e", HEART, "a"))) // a second one takes it back
        assertEquals(mapOf("a" to setOf(0, 1)), hearts(all + msg(0, "f", HEART, "a")))
    }

    @Test fun bigEmoji() {
        assertTrue(onlyEmoji(HEART))
        assertTrue(onlyEmoji("\uD83D\uDE02\uD83D\uDE02"))
        assertFalse(onlyEmoji("هلا \uD83D\uDE02"))
        assertFalse(onlyEmoji("123"))
        assertFalse(onlyEmoji(""))
    }

    @Test fun filmModes() {
        assertTrue(LiveRef(LiveRef.PIECES).isFilm && LiveRef(LiveRef.FILM).isFilm)
        assertFalse(LiveRef(LiveRef.SCREEN).isFilm || LiveRef(LiveRef.INSTA).isFilm)
    }
}
