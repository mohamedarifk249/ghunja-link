package com.ghunja.app

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.view.SurfaceView
import android.view.View
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.security.GeneralSecurityException
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * A film sent through our server in short pieces while it plays, for when the two phones cannot reach each other directly.
 * The phone that has the film makes small copies of the next minutes, a few seconds each; the other one plays them in a row.
 * Everything travels as ordinary web traffic, and each piece is sealed, so the server only ever holds locked files.
 */
object Pieces {
    /** Seconds in one piece. */
    const val LONG = 12

    fun count(length: Double) = kotlin.math.ceil(length / LONG).toInt().coerceAtLeast(1)
    fun at(pos: Double, length: Double) = (pos / LONG).toInt().coerceIn(0, count(length) - 1)

    /** Both phones work the key out from the session's own secret, so it never has to be sent. */
    fun key(srcId: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest("${Core.ui.value.sess?.channel}/$srcId".toByteArray())

    fun dir(srcId: String) = File(Core.app.cacheDir, "pieces/$srcId").apply { mkdirs() }

    /** Nothing here outlives its session. */
    fun sweep() { File(Core.app.cacheDir, "pieces").deleteRecursively() }

    suspend fun ask(op: String, srcId: String, more: JSONObject.() -> Unit = {}): JSONObject =
        Net.film(JSONObject().put("op", op).put("token", Core.ui.value.sess?.token.orEmpty()).put("src", srcId).apply(more))
}

// ---- the phone that has the film ---------------------------------------------------------

/** Keeps the next two minutes of the film ready on the server, wherever the two of them jump to. */
class PieceMaker(private val c: Context, private val srcId: String, private val film: Uri, private val length: Double) {
    private class Ready(val i: Int, val file: File)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val key = Pieces.key(srcId)
    private val dir = Pieces.dir(srcId)
    private val total = Pieces.count(length)
    private val sent = sortedSetOf<Int>()
    private val busy = sortedSetOf<Int>()
    private val out = Channel<Ready>(1)
    private var height = 360
    private var slow = 0
    private var failed = 0

    init {
        scope.launch { make() }
        scope.launch { send() }
    }

    private fun here() = Core.ui.value.snap?.let { Pieces.at(Core.position(it), length) } ?: 0
    private fun wanted(i: Int) = here().let { i in it..it + AHEAD }

    private suspend fun make() {
        while (true) {
            val from = here()
            val next = (from..minOf(from + AHEAD, total - 1)).firstOrNull { it !in sent && it !in busy }
            if (next == null || !Core.visible) { tidy(from); delay(700); continue }
            busy.add(next)
            val f = File(dir, "$next.mp4")
            val began = SystemClock.elapsedRealtime()
            try {
                cut(next, f)
                failed = 0
                val took = SystemClock.elapsedRealtime() - began
                // A phone that needs longer than the piece lasts can never keep up: ask less of it.
                if (took > Pieces.LONG * 800) { if (++slow >= 2 && height > 240) { height = 240; slow = 0 } } else slow = 0
                if (next == from || next % 10 == 0) Core.trouble("piece-made", "i=$next ms=$took kb=${f.length() / 1000} h=$height")
                out.send(Ready(next, f))
            } catch (e: ExportException) {
                busy.remove(next)
                f.delete()
                Core.trouble("piece-fail", "i=$next ${e.errorCodeName} ${e.cause?.javaClass?.simpleName}")
                if (++failed >= 3) height = 240
                delay(1000L * failed.coerceAtMost(10))
            }
        }
    }

    private suspend fun send() {
        for (r in out) {
            if (wanted(r.i)) try {
                val sealed = withContext(Dispatchers.IO) { Parts.seal(key, r.i, r.file.readBytes()) }
                val began = SystemClock.elapsedRealtime()
                val url = Pieces.ask("pput", srcId) { put("i", r.i) }.getString("url")
                Net.putPart(url, sealed)
                Pieces.ask("pput", srcId) { put("done", r.i) }
                sent.add(r.i)
                Core.hint("piece")
                if (r.i % 10 == 0) Core.trouble("piece-sent", "i=${r.i} ms=${SystemClock.elapsedRealtime() - began}")
            } catch (_: Refused) {
            } catch (_: IOException) { // the network is away: the piece is made again when it is needed
                delay(1000)
            }
            busy.remove(r.i)
            r.file.delete()
        }
    }

    /** Pieces far behind, or left over from before a jump, are taken off the server. */
    private suspend fun tidy(from: Int) {
        val old = sent.filter { it < from - BEHIND || it > from + AHEAD * 2 }
        if (old.isEmpty()) return
        sent.removeAll(old.toSet())
        try { Pieces.ask("pdrop", srcId) { put("list", JSONArray(old)) } } catch (_: IOException) {} catch (_: Refused) {}
    }

    private suspend fun cut(i: Int, to: File) = suspendCancellableCoroutine<Unit> { c ->
        val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(i * Pieces.LONG * 1000L)
            .setEndPositionMs(minOf((i + 1) * Pieces.LONG * 1000L, (length * 1000).toLong().coerceAtLeast(1000))).build()
        val item = EditedMediaItem.Builder(MediaItem.Builder().setUri(film).setClippingConfiguration(clip).build())
            .setEffects(Effects(emptyList<AudioProcessor>(), listOf<Effect>(Presentation.createForHeight(height)))).build()
        val settings = VideoEncoderSettings.Builder().setBitrate(if (height > 240) 420_000 else 230_000).build()
        val t = Transformer.Builder(this.c).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(DefaultEncoderFactory.Builder(this.c).setRequestedVideoEncoderSettings(settings).build())
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (c.isActive) c.resume(Unit) }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    if (c.isActive) c.resumeWithException(exportException)
                }
            }).build()
        c.invokeOnCancellation { t.cancel() }
        to.delete()
        t.start(item, to.path)
    }

    fun release() {
        scope.cancel()
        dir.deleteRecursively()
        Core.scope.launch { try { Pieces.ask("pdrop", srcId) } catch (_: IOException) {} catch (_: Refused) {} }
    }

    private companion object {
        const val AHEAD = 10
        const val BEHIND = 5
    }
}

// ---- the watching phone --------------------------------------------------------------------

/** Fetches the pieces around the current minute. The player waits here for the one it needs. */
private class PieceStore(private val srcId: String, private val length: Double, private val now: () -> Int) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val key = Pieces.key(srcId)
    private val dir = Pieces.dir(srcId)
    private val lock = Object()
    private var over = false

    private fun file(i: Int) = File(dir, "$i.mp4")

    init {
        scope.launch {
            var first = 0L
            while (true) {
                val from = now()
                val need = (from..minOf(from + AHEAD, Pieces.count(length) - 1)).filter { !file(it).exists() }
                if (need.isEmpty()) { delay(400); continue }
                try {
                    val urls = Pieces.ask("pget", srcId) { put("from", need.first()); put("n", need.last() - need.first() + 1) }.getJSONArray("urls")
                    var some = false
                    for (k in 0 until urls.length()) {
                        val u = urls.getJSONObject(k)
                        val i = u.getInt("part")
                        if (file(i).exists() || i !in now()..now() + AHEAD) continue // they may have jumped meanwhile
                        fetch(i, u.getString("url"))
                        some = true
                        if (first == 0L) { first = SystemClock.elapsedRealtime(); Core.trouble("piece-first", "i=$i") }
                    }
                    if (!some) delay(1200)
                } catch (_: Refused) {
                    delay(2000)
                } catch (_: IOException) {
                    delay(1500)
                }
                dir.listFiles().orEmpty().forEach { f -> f.nameWithoutExtension.toIntOrNull()?.let { if (it < now() - AHEAD) f.delete() } }
            }
        }
    }

    private suspend fun fetch(i: Int, url: String) {
        val sealed = Net.getPart(url)
        withContext(Dispatchers.IO) {
            val plain = try { Parts.open(key, i, sealed) } catch (e: GeneralSecurityException) { throw IOException("damaged piece") }
            val tmp = File(dir, "$i.tmp")
            tmp.writeBytes(plain)
            tmp.renameTo(file(i))
        }
        synchronized(lock) { lock.notifyAll() }
    }

    /** Blocks the player's loading thread until piece [i] is here. */
    fun await(i: Int): File {
        val f = file(i)
        try {
            synchronized(lock) { while (!f.exists() && !over) lock.wait(500) }
        } catch (e: InterruptedException) {
            throw InterruptedIOException()
        }
        if (over) throw InterruptedIOException()
        return f
    }

    fun close() {
        synchronized(lock) { over = true; lock.notifyAll() }
        scope.cancel()
        dir.deleteRecursively()
    }

    private companion object { const val AHEAD = 8 }
}

private class PieceSource(private val store: PieceStore) : BaseDataSource(true) {
    private var file: RandomAccessFile? = null
    private var uri: Uri? = null
    private var left = 0L

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val f = RandomAccessFile(store.await(dataSpec.uri.lastPathSegment!!.toInt()), "r")
        file = f
        f.seek(dataSpec.position)
        left = if (dataSpec.length == C.LENGTH_UNSET.toLong()) f.length() - dataSpec.position else dataSpec.length
        transferStarted(dataSpec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val n = file!!.read(buffer, offset, minOf(left, length.toLong()).toInt())
        if (n < 0) return C.RESULT_END_OF_INPUT
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        val f = file ?: return
        file = null
        f.close()
        transferEnded()
    }
}

/** Plays the pieces one after another as if they were the film. */
class PieceView(c: Context, src: Src) : Engine {
    private val length = src.live?.length ?: 0.0
    private val surface = SurfaceView(c)
    private var ours = false
    private var ready = false
    private val store = PieceStore(src.id, length) { at() }
    private val exo = ExoPlayer.Builder(c)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 90_000, 1500, 3000).build())
        .build()

    override var shape = 16f / 9f; private set
    override var onOutside: ((Boolean) -> Unit)? = null
    override val view: View get() = surface
    override val canSpeed = true
    override val patience = 60_000L // the first piece has to be made, sent and fetched

    init {
        exo.setVideoSurfaceView(surface)
        exo.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) shape = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val outside = reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                if (outside && !playWhenReady && ours) { ours = false; onOutside?.invoke(false) }
            }

            override fun onPlayerError(error: PlaybackException) {
                Core.trouble("piece-play", error.errorCodeName)
                exo.prepare() // one bad moment does not end the film
            }
        })
        val from = DataSource.Factory { PieceSource(store) }
        val start = Core.ui.value.snap?.let { Core.position(it) } ?: 0.0
        val first = Pieces.at(start, length)
        exo.setMediaSources(
            List(Pieces.count(length)) { ProgressiveMediaSource.Factory(from).createMediaSource(MediaItem.fromUri("piece://film/$it")) },
            first, ((start - first * Pieces.LONG) * 1000).toLong().coerceAtLeast(0),
        )
        ready = true
        exo.prepare()
    }

    /** The piece on screen, or the one the session stands on while the player is still being built. */
    private fun at(): Int = if (ready) exo.currentMediaItemIndex else Core.ui.value.snap?.let { Pieces.at(Core.position(it), length) } ?: 0

    override val phase: Phase
        get() = when (exo.playbackState) {
            Player.STATE_READY -> Phase.Ready
            Player.STATE_ENDED -> Phase.Ended
            else -> if (exo.totalBufferedDuration > 0 || position() > 0.1) Phase.Buffering else Phase.Loading
        }

    override fun position() = exo.currentMediaItemIndex * Pieces.LONG + exo.currentPosition / 1000.0
    override fun duration() = length
    override fun play() { if (!exo.playWhenReady) { ours = true; exo.playWhenReady = true } }
    override fun pause() { if (exo.playWhenReady) { ours = false; exo.playWhenReady = false } }
    override fun seek(to: Double) {
        val i = Pieces.at(to, length)
        exo.seekTo(i, ((to - i * Pieces.LONG) * 1000).toLong().coerceAtLeast(0))
    }
    override fun speed(rate: Float) { if (exo.playbackParameters.speed != rate) exo.setPlaybackSpeed(rate) }
    override fun release() { exo.release(); store.close() }
}

/** The same film on the phone that has it: played from its own file, while the pieces are made beside it. */
class PieceFilm(c: Context, src: Src, film: Uri, private val player: FilePlayer = FilePlayer(c, film)) : Engine by player {
    private val maker = PieceMaker(c.applicationContext, src.id, film, src.live?.length ?: 0.0)
    override fun release() { player.release(); maker.release() }
}
