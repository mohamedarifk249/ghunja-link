package com.ghunja.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodecList
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.OpenableColumns
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.SecureRandom
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class Stage { Shrink, Send, Receive, Done, Failed }

/** The film being moved right now, for the screen. [hold] says why it is standing still, if it is. */
data class FilmJob(
    val id: String, val name: String, val sending: Boolean, val stage: Stage,
    val progress: Float = 0f, val bytes: Long = 0, val hold: String? = null,
)

data class Picked(val uri: Uri, val name: String, val size: Long, val durationMs: Long)

/** Films on this phone, and the one transfer that may be running. */
object Films {
    val job = MutableStateFlow<FilmJob?>(null)
    @Volatile var paused = false
    private val dir get() = File(Core.app.filesDir, "films").apply { mkdirs() }

    fun whole(id: String) = File(dir, "$id.mp4")
    fun partial(id: String) = File(dir, "$id.part")

    /** Where this phone can play the film from, or null when it is not here. */
    fun playable(id: String): Uri? {
        val f = whole(id)
        if (f.exists()) return Uri.fromFile(f)
        val uri = Core.prefs.getString("film:$id", null)?.let { Uri.parse(it) } ?: return null
        val ok = runCatching { Core.app.contentResolver.openFileDescriptor(uri, "r")?.close(); true }.getOrDefault(false)
        return if (ok) uri else null
    }

    /** Deletes Ghunja's copy. The original in the gallery is never touched. */
    fun forget(id: String) {
        whole(id).delete()
        partial(id).delete()
        Core.prefs.edit().remove("film:$id").apply()
        if (job.value?.id == id) job.value = null
    }

    var wifiOnly: Boolean
        get() = Core.prefs.getBoolean("wifi", true)
        set(v) = Core.prefs.edit().putBoolean("wifi", v).apply()

    fun metered(): Boolean =
        (Core.app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    fun inspect(uri: Uri): Picked? = runCatching {
        val cr = Core.app.contentResolver
        var name = "فلم"
        var size = 0L
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0)?.substringBeforeLast('.') ?: name
                size = it.getLong(1)
            }
        }
        if (size <= 0) size = cr.openFileDescriptor(uri, "r")!!.use { it.statSize }
        val r = MediaMetadataRetriever()
        val ms = try {
            r.setDataSource(Core.app, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            r.release()
        }
        if (size <= 0 || ms <= 0) null else Picked(uri, name, size, ms)
    }.getOrNull()

    /** Describes a film for a live showing, and remembers where it lies on this phone. */
    fun live(p: Picked): Media {
        runCatching { Core.app.contentResolver.takePersistableUriPermission(p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val key = UUID.randomUUID().toString()
        Core.prefs.edit().putString("film:$key", p.uri.toString()).apply()
        return Media("live", LiveRef(LiveRef.FILM, key, p.durationMs / 1000.0).text(), p.name)
    }

    fun send(p: Picked, q: Quality) {
        val token = Core.ui.value.sess?.token ?: return
        runCatching { Core.app.contentResolver.takePersistableUriPermission(p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        // Shrinking a film that is already small would only cost time and picture quality.
        val shrink = q != Quality.Original && q.bytes(p.durationMs, p.size) < p.size * 85 / 100
        val spec = JSONObject()
            .put("id", UUID.randomUUID().toString()).put("name", p.name).put("uri", p.uri.toString())
            .put("quality", if (shrink) q.name else Quality.Original.name).put("token", token)
            .put("key", Parts.hex(ByteArray(32).also { SecureRandom().nextBytes(it) }))
        Core.prefs.edit().putString("sending", spec.toString()).apply()
        paused = false
        FilmService.start("send")
    }

    fun receive() {
        paused = false
        FilmService.start("receive")
    }

    /** Called whenever the shared state changes: pick up transfers that should be running. */
    fun onState(u: Ui) {
        val s = u.sess ?: return
        if (FilmService.running) return
        val film = u.snap?.film
        val sending = Core.prefs.getString("sending", null)?.let { JSONObject(it) }
        if (sending != null) {
            if (sending.getString("token") != s.token) Core.prefs.edit().remove("sending").apply() // belongs to an old session
            else { FilmService.start("send"); return }
        }
        if (film != null && film.slot != s.slot && film.key != null && playable(film.id) == null &&
            job.value?.let { it.id == film.id && it.stage == Stage.Failed } != true
        ) {
            if (!wifiOnly || !metered()) FilmService.start("receive")
        }
    }

    fun cancel() {
        val j = job.value
        FilmService.stop()
        Core.prefs.edit().remove("sending").apply()
        job.value = null
        val token = Core.ui.value.sess?.token ?: return
        if (j != null) Core.scope.launch {
            runCatching { Net.film(JSONObject().put("op", "drop").put("token", token).put("film", j.id)) }
            forget(j.id)
        }
    }
}

/** Keeps a film moving while the phone is locked or another app is open. */
class FilmService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        show(null)
        if (work?.isActive == true) return START_NOT_STICKY
        running = true
        lock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ghunja:film").apply { acquire(6 * 3600_000L) }
        work = scope.launch {
            try {
                if (intent?.action == "send") send() else receive()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Stop) {
                Films.job.value = Films.job.value?.copy(stage = Stage.Failed, hold = e.message)
                Core.prefs.edit().remove("sending").apply()
            } catch (e: Exception) {
                Films.job.value = Films.job.value?.copy(stage = Stage.Failed, hold = "حصلت مشكلة: ${e.message ?: e.javaClass.simpleName}")
                Core.prefs.edit().remove("sending").apply()
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15 limits this kind of work to 6 hours a day in the background. It carries on when the app is opened. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Films.job.value = Films.job.value?.copy(hold = me("افتح التطبيق عشان يكمّل", "افتحي التطبيق عشان يكمّل"))
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        lock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private class Stop(message: String) : Exception(message)

    private fun update(j: FilmJob) {
        val before = Films.job.value
        Films.job.value = j
        if (before == null || before.stage != j.stage || before.hold != j.hold || (before.progress * 100).toInt() != (j.progress * 100).toInt()) show(j)
    }

    /** Waits while the person paused, or while only mobile data is available and they asked for Wi-Fi only. */
    private suspend fun waitForGo() {
        while (true) {
            val why = when {
                Films.paused -> "واقف مؤقتاً"
                Films.wifiOnly && Films.metered() -> "منتظر الواي فاي"
                else -> null
            }
            val j = Films.job.value
            if (j != null && j.hold != why) update(j.copy(hold = why))
            if (why == null) return
            delay(1500)
        }
    }

    /** Repeats [what] until it works, slowing down while the network is away. */
    private suspend fun <T> insist(what: suspend () -> T): T {
        var wait = 1000L
        while (true) {
            waitForGo()
            try {
                val r = what()
                Films.job.value?.let { if (it.hold != null) update(it.copy(hold = null)) }
                return r
            } catch (e: Refused) {
                throw Stop(if (e.code == "no_film" || e.code == "no_session") "الإرسال اتلغى." else "السيرفر رفض: ${e.code}")
            } catch (e: IOException) {
                Films.job.value?.let { update(it.copy(hold = "النت قطع، بيكمّل لما يرجع")) }
                delay(wait)
                wait = (wait * 2).coerceAtMost(20_000)
            }
        }
    }

    // ---- sending ---------------------------------------------------------

    private suspend fun send() {
        val spec = JSONObject(Core.prefs.getString("sending", null) ?: return)
        val id = spec.getString("id")
        val name = spec.getString("name")
        val token = spec.getString("token")
        val key = Parts.unhex(spec.getString("key"))
        val source = Uri.parse(spec.getString("uri"))
        val quality = Quality.valueOf(spec.getString("quality"))
        val small = Films.whole(id)

        if (quality != Quality.Original && !small.exists()) {
            update(FilmJob(id, name, true, Stage.Shrink))
            val tmp = File(small.path + ".tmp").apply { delete() }
            try {
                shrink(source, tmp, quality)
            } catch (e: ExportException) {
                tmp.delete()
                throw Stop("ما قدرنا نصغّر الفلم دا. جرّب \"الأصلي\".")
            }
            if (!tmp.renameTo(small)) throw Stop("ما قدرنا نحفظ الفلم.")
        }
        if (quality == Quality.Original) Core.prefs.edit().putString("film:$id", source.toString()).apply()

        val fd = if (small.exists()) null else contentResolver.openFileDescriptor(source, "r") ?: throw Stop("ما لقينا الفلم في مكانه.")
        val input = if (fd == null) FileInputStream(small) else FileInputStream(fd.fileDescriptor)
        input.use {
            val channel = input.channel
            val size = if (fd == null) small.length() else fd.statSize
            val parts = Parts.count(size)
            update(FilmJob(id, name, true, Stage.Send, bytes = size))
            insist {
                Net.rpc(
                    "film_new",
                    JSONObject().put("p_token", token).put("p_id", id).put("p_name", name).put("p_size", size)
                        .put("p_part_size", Parts.SIZE).put("p_parts", parts).put("p_key", spec.getString("key"))
                )
            }
            var done = 0
            while (done < parts) {
                val r = insist { Net.film(ask("put", token, id, done)) }
                done = maxOf(done, r.getInt("sent"))
                update(Films.job.value!!.copy(progress = done.toFloat() / parts))
                val urls = r.getJSONArray("urls")
                if (urls.length() == 0 && done < parts) { // the store is full until the other phone catches up
                    Films.job.value?.let { j -> update(j.copy(hold = "منتظرين التاني ينزّل")) }
                    delay(5000)
                    continue
                }
                for (i in 0 until urls.length()) {
                    val u = urls.getJSONObject(i)
                    val part = u.getInt("part")
                    val sealed = withContext(Dispatchers.IO) {
                        val buf = java.nio.ByteBuffer.allocate(Parts.length(size, Parts.SIZE, part))
                        var at = part.toLong() * Parts.SIZE
                        while (buf.hasRemaining()) {
                            val n = channel.read(buf, at)
                            if (n < 0) throw Stop("الفلم اتغيّر وإنت بترسل.")
                            at += n
                        }
                        Parts.seal(key, part, buf.array())
                    }
                    insist { Net.putPart(u.getString("url"), sealed) }
                    done = part + 1
                    update(Films.job.value!!.copy(progress = done.toFloat() / parts, hold = null))
                }
            }
            insist { Net.film(ask("put", token, id, parts)) }
        }
        fd?.close()
        Core.prefs.edit().remove("sending").apply()
        update(FilmJob(id, name, true, Stage.Done, 1f))
    }

    private fun ask(op: String, token: String, film: String, done: Int) =
        JSONObject().put("op", op).put("token", token).put("film", film).put("done", done)

    /** Transformer is driven from the main thread and does its own work in the background. */
    private suspend fun shrink(from: Uri, to: File, q: Quality) {
        val hevc = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
            c.isEncoder && c.supportedTypes.any { it.equals(MimeTypes.VIDEO_H265, ignoreCase = true) }
        }
        val settings = VideoEncoderSettings.Builder().setBitrate(q.video).build()
        val item = EditedMediaItem.Builder(MediaItem.fromUri(from))
            .setEffects(Effects(emptyList<AudioProcessor>(), listOf<Effect>(Presentation.createForHeight(q.height))))
            .build()
        var transformer: Transformer? = null
        val ticker = scope.launch {
            val holder = ProgressHolder()
            while (isActive) {
                delay(1000)
                transformer?.let { t ->
                    if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE)
                        Films.job.value?.let { update(it.copy(progress = holder.progress / 100f)) }
                }
            }
        }
        try {
            suspendCancellableCoroutine<Unit> { c ->
                val t = Transformer.Builder(this)
                    .setVideoMimeType(if (hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(DefaultEncoderFactory.Builder(this).setRequestedVideoEncoderSettings(settings).build())
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (c.isActive) c.resume(Unit) }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (c.isActive) c.resumeWithException(exportException)
                        }
                    })
                    .build()
                transformer = t
                c.invokeOnCancellation { t.cancel() }
                t.start(item, to.path)
            }
        } finally {
            ticker.cancel()
        }
    }

    // ---- receiving -------------------------------------------------------

    private suspend fun receive() {
        val u = Core.ui.value
        val token = u.sess?.token ?: return
        val f = u.snap?.film ?: return
        val key = Parts.unhex(f.key ?: return)
        if (f.slot == u.sess.slot || Films.whole(f.id).exists()) return
        val file = Films.partial(f.id)
        update(FilmJob(f.id, f.name, false, Stage.Receive, bytes = f.size))
        if (filesDir.usableSpace < f.size - file.length() + 100_000_000) throw Stop("الموبايل ما فيه مساحة. الفلم محتاج ${sizeText(f.size)}.")

        RandomAccessFile(file, "rw").use { out ->
            // Whole parts already on disk are kept; anything after them is fetched again.
            var got = (out.length() / f.partSize).toInt().coerceAtMost(f.parts - 1)
            update(Films.job.value!!.copy(progress = got.toFloat() / f.parts))
            while (got < f.parts) {
                val r = insist { Net.film(ask("get", token, f.id, got)) }
                if (r.getInt("got") > got) throw Stop("نسخة الفلم ما كاملة. خلّي ${u.otherName} ${them("يرسله", "ترسله")} تاني.")
                val urls = r.getJSONArray("urls")
                if (urls.length() == 0) { // caught up with the sender
                    delay(4000)
                    waitForGo()
                    continue
                }
                for (i in 0 until urls.length()) {
                    val p = urls.getJSONObject(i)
                    val part = p.getInt("part")
                    if (part != got) break
                    val sealed = insist { Net.getPart(p.getString("url")) }
                    withContext(Dispatchers.IO) {
                        val plain = try { Parts.open(key, part, sealed) } catch (e: java.security.GeneralSecurityException) { throw Stop("قطعة من الفلم وصلت خربانة.") }
                        out.seek(part.toLong() * f.partSize)
                        out.write(plain)
                    }
                    got = part + 1
                    update(Films.job.value!!.copy(progress = got.toFloat() / f.parts, hold = null))
                }
            }
            if (out.length() != f.size) throw Stop("نسخة الفلم ما كاملة.")
        }
        if (!file.renameTo(Films.whole(f.id))) throw Stop("ما قدرنا نحفظ الفلم.")
        update(FilmJob(f.id, f.name, false, Stage.Done, 1f))
        insist { Net.film(ask("get", token, f.id, f.parts)) } // lets the server delete its copy
    }

    // ---- notification ----------------------------------------------------

    private fun show(j: FilmJob?) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("film", "إرسال الأفلام", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val title = when (j?.stage) {
            Stage.Shrink -> "بنصغّر الفلم"
            Stage.Send -> "الفلم بيترسل"
            Stage.Receive -> "الفلم بينزل"
            Stage.Done -> "الفلم جاهز"
            else -> "rerewatch"
        }
        val n = Notification.Builder(this, "film")
            .setSmallIcon(R.drawable.ic_note).setContentTitle(title).setContentText(j?.hold ?: j?.name)
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true)
            .apply { if (j != null && j.stage != Stage.Done) setProgress(100, (j.progress * 100).toInt(), false) }
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(1, n)
    }

    companion object {
        @Volatile var running = false; private set

        fun start(what: String) {
            val c = Core.app
            // Refused when the app is not on screen; onState tries again once it is.
            runCatching { c.startForegroundService(Intent(c, FilmService::class.java).setAction(what)) }
        }

        fun stop() { Core.app.stopService(Intent(Core.app, FilmService::class.java)) }
    }
}
