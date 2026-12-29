package com.ghunja.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Rect
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * This phone's screen as the thing being watched: either all of it, or only the box that shows Instagram.
 * Runs inside [CastService], because Android only allows it while a notification says so.
 */
object Screen {
    /** [LiveRef.INSTA], [LiveRef.SCREEN], or null when nothing is shared. */
    val mode = MutableStateFlow<String?>(null)
    /** False when Android gave us the picture but not the sound. */
    var hasSound = false; private set

    private val main = Handler(Looper.getMainLooper())
    private var capturer: ScreenCapturerAndroid? = null
    private var helper: SurfaceTextureHelper? = null
    private var picture: VideoSource? = null
    private var sound: ScreenSound? = null
    private var served = ""      // the session's source that shows us
    private var startedAt = 0L
    private var size = Point()
    @Volatile private var last = 0L
    @Volatile private var box: Rect? = null // the part that may leave the phone, in screen pixels; null = nothing may

    fun consent(c: Context): Intent {
        val m = c.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        // Without this, Android 14 first asks which app to share, and a wrong pick shows the other phone nothing.
        return if (Build.VERSION.SDK_INT >= 34) m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else m.createScreenCaptureIntent()
    }

    fun micAllowed(c: Context) = c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The service is in the foreground and the person has agreed. */
    fun begin(what: String, data: Intent): Boolean {
        drop()
        size = screenSize()
        val h = SurfaceTextureHelper.create("screen", Rtc.egl.eglBaseContext)
        val p = Rtc.factory.createVideoSource(false)
        val s = ScreenCapturerAndroid(data, object : MediaProjection.Callback() {
            override fun onStop() { main.post { if (helper === h) { end(); Core.toast("المشاركة وقفت.") } } }
        })
        helper = h; picture = p; capturer = s
        s.initialize(h, Core.app, Gate(p.capturerObserver, ::pass))
        try {
            val (w, t) = small(size)
            s.startCapture(w, t, 30)
        } catch (_: RuntimeException) { // the permission was used up or taken back
            end()
            return false
        }
        hasSound = false
        if (Build.VERSION.SDK_INT >= 29 && micAllowed(Core.app)) s.mediaProjection?.let { mp ->
            sound = runCatching { ScreenSound(mp) }.getOrNull()
            hasSound = sound != null
            Rtc.feed = sound
        }
        served = ""
        startedAt = System.nanoTime()
        mode.value = what
        main.removeCallbacks(tick)
        main.post(tick)
        Core.open(Media("live", LiveRef(what).text(), if (what == LiveRef.INSTA) "ريلز انستا" else "شاشة ${Core.ui.value.name}"))
        return true
    }

    fun end() {
        if (helper == null) return
        val mine = served
        drop()
        CastService.stop()
        if (mine.isNotEmpty() && Core.ui.value.snap?.src?.id == mine) Core.clearSrc()
    }

    private fun drop() {
        if (helper == null) return
        main.removeCallbacks(tick)
        val h = helper; val p = picture; val s = capturer
        helper = null; picture = null; capturer = null
        box = null
        if (Rtc.feed === sound) Rtc.feed = null
        sound?.release(); sound = null
        if (served.isNotEmpty()) Line.close(served)
        runCatching { s?.stopCapture() }
        s?.dispose()
        p?.dispose()
        h?.dispose()
        mode.value = null
        served = ""
    }

    /** Called whenever the shared state changes: start answering once the session shows us, stop once it shows something else. */
    fun onState(u: Ui) {
        val what = mode.value ?: return
        val src = u.snap?.src
        if (src != null && src.by == u.sess?.slot && src.live?.mode == what) {
            if (served != src.id) picture?.let { served = src.id; Line.serve(src.id, it) }
        } else if (served.isNotEmpty() || u.sess == null) end()
    }

    private val tick = object : Runnable {
        override fun run() {
            val h = helper ?: return
            val now = System.nanoTime()
            if (served.isEmpty() && now - startedAt > 20_000_000_000) { Core.toast("ما قدرنا نبدا المشاركة. شوف النت وجرّب تاني."); end(); return }
            val s = screenSize()
            if (s != size) { size = s; small(s).let { (w, t) -> capturer?.changeCaptureFormat(w, t, 30) } }
            box = if (mode.value == LiveRef.SCREEN) Rect(0, 0, s.x, s.y) else Insta.box()
            Rtc.feed = if (box != null) sound else null
            if (last != 0L && now - last > 400_000_000) h.forceFrame()
            main.postDelayed(this, 200)
        }
    }

    private fun pass(f: VideoFrame): VideoFrame? {
        val now = System.nanoTime()
        last = now
        val b = box ?: return null
        val w = f.buffer.width
        val h = f.buffer.height
        val c = cut(b.left, b.top, b.right, b.bottom, size.x, size.y, w, h) ?: return null
        return VideoFrame(f.buffer.cropAndScale(c.x, c.y, c.w, c.h, c.w, c.h), f.rotation, now)
    }

    /** A phone's screen has far more dots than the other phone can show or the network can carry. */
    private fun small(s: Point): Pair<Int, Int> {
        val k = (720f / minOf(s.x, s.y)).coerceAtMost(1f)
        return ((s.x * k).toInt() / 2 * 2) to ((s.y * k).toInt() / 2 * 2)
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Point {
        val p = Point()
        (Core.app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealSize(p)
        return p
    }
}

/** Keeps the sharing alive while another app is open, and shows Android's required notification. */
class CastService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { Screen.end(); stopSelf(); return START_NOT_STICKY }
        show()
        val what = intent?.getStringExtra("mode")
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data")
        if (what == null || data == null || !Screen.begin(what, data)) {
            if (data != null) Core.toast("أندرويد رفض المشاركة. جرّب تاني.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { Screen.end(); super.onDestroy() }

    private fun show() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("cast", "مشاركة الشاشة", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, CastService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "cast").setSmallIcon(R.drawable.ic_note)
            .setContentTitle("${Core.ui.value.otherName} ${them("شايف", "شايفة")} معاك").setContentText(me("اضغط هنا عشان ترجع للجلسة", "اضغطي هنا عشان ترجعي للجلسة"))
            .setContentIntent(home(this)).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "وقّف المشاركة", stop).build())
            .build()
        if (Build.VERSION.SDK_INT < 29) { startForeground(2, n); return }
        val screen = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        // The microphone type is what lets the sound through while another app is open. The microphone itself stays off.
        val sound = if (Build.VERSION.SDK_INT >= 30 && Screen.micAllowed(this)) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        try { startForeground(2, n, screen or sound) } catch (_: SecurityException) { startForeground(2, n, screen) }
    }

    companion object {
        private fun home(c: Context) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

        fun start(mode: String, data: Intent) {
            val c = Core.app
            runCatching { c.startForegroundService(Intent(c, CastService::class.java).putExtra("mode", mode).putExtra("data", data)) }
                .onFailure { Core.toast("أندرويد رفض المشاركة. جرّب تاني.") }
        }

        fun stop() { Core.app.stopService(Intent(Core.app, CastService::class.java)) }

        /** A message that came while the person is in another app. */
        fun chat(from: String, text: String) {
            val c = Core.app
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("chat", "رسايل وقت المشاركة", NotificationManager.IMPORTANCE_HIGH))
            val n = Notification.Builder(c, "chat").setSmallIcon(R.drawable.ic_note).setContentTitle(from).setContentText(text)
                .setContentIntent(home(c)).setAutoCancel(true).build()
            runCatching { nm.notify(3, n) }
        }

        fun clearChat() { (Core.app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(3) }
    }
}

// ---- web pages the person browses -----------------------------------------------------

/** A browser page inside Ghunja. It never jumps to another app, whatever the site tries. */
@SuppressLint("SetJavaScriptEnabled")
fun browser(c: Context, onUrl: (String) -> Unit): WebView = webView(c).apply {
    setBackgroundColor(android.graphics.Color.WHITE)
    // Sites treat an app's built-in browser as second class; this is the same engine under its plain name.
    settings.userAgentString = settings.userAgentString.replace("; wv", "").replace(Regex("""Version/\d+\.\d+ """), "")
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    webChromeClient = WebChromeClient()
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme != "https"
        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { url?.let(onUrl) }
        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { url?.let(onUrl) }
    }
}

/** Instagram's own site, kept open for the whole session so its login and place survive moving between screens. */
object Insta {
    const val REELS = "https://www.instagram.com/reels/"
    private var web: WebView? = null
    /** On the login pages. They are never shown to the other phone. */
    val secret = MutableStateFlow(true)
    private val at = IntArray(2)

    fun page(c: Context): WebView = web ?: browser(c) { url -> secret.value = "/accounts/" in url || "/challenge" in url || "instagram.com" !in url }
        .also { web = it; it.loadUrl(REELS) }

    fun open(c: Context, url: String) { page(c).loadUrl(url) }

    /** Where the page is on the screen right now, or null while it must not be shown. */
    fun box(): Rect? {
        val w = web ?: return null
        if (!Core.visible || secret.value || !w.isAttachedToWindow || w.width == 0) return null
        w.getLocationOnScreen(at)
        return Rect(at[0], at[1], at[0] + w.width, at[1] + w.height)
    }

    fun rest() { web?.onPause() }
    fun wake() { web?.onResume() }
    fun close() { web?.let { it.loadUrl("about:blank"); (it.parent as? android.view.ViewGroup)?.removeView(it); it.destroy() }; web = null }
}

/** Instagram on the phone that is sharing it: the person flips through it as usual, and [Screen] sends what shows. */
class LiveWeb(c: Context) : Engine {
    init { Insta.wake() }

    override val view: View = Insta.page(c)
    override val phase = Phase.Ready
    override val canSpeed = false
    override val shape = 9f / 16f
    override var onOutside: ((Boolean) -> Unit)? = null
    override fun position() = Core.ui.value.snap?.let { Core.position(it) } ?: 0.0
    override fun duration() = 0.0
    override fun play() {}
    override fun pause() {}
    override fun seek(to: Double) {}
    override fun release() { Insta.rest() }
}

/** The sharing phone while its whole screen is the show: there is nothing to play here. */
class Shown(c: Context) : Engine {
    override val view = View(c)
    override val phase = Phase.Ready
    override val canSpeed = false
    override var onOutside: ((Boolean) -> Unit)? = null
    override fun position() = Core.ui.value.snap?.let { Core.position(it) } ?: 0.0
    override fun duration() = 0.0
    override fun play() {}
    override fun pause() {}
    override fun seek(to: Double) {}
    override fun release() {}
}
