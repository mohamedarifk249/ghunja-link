package com.ghunja.app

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
}
