package com.ghunja.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Can this player show the next frame right now? */
enum class Phase { Loading, Ready, Buffering, Ended, Failed }

/** One video on this phone. It knows nothing about the session; [drive] keeps it in step. */
interface Engine {
    val view: View
    val phase: Phase
    val canSpeed: Boolean
    val title: String get() = ""
    /** True when the page gave us nothing to control and the person has to press play. */
    val byHand: Boolean get() = false
    /** Width / height, once known. */
    val shape: Float get() = 16f / 9f

    fun position(): Double
    fun duration(): Double
    fun play()
    fun pause()
    fun seek(to: Double)
    fun speed(rate: Float) {}
    /** Keep loading while the session is held for us. */
    fun warm() {}
    fun release()

    /** Played or paused from outside our buttons: a tap on the YouTube frame, a phone call, unplugged headphones. */
    var onOutside: ((playing: Boolean) -> Unit)?
}

/**
 * Keeps [e] on the shared position until cancelled. This is the whole of "watching together":
 * tell the server when we cannot play, obey it when it says play or pause, and close any gap.
 */
suspend fun drive(e: Engine, srcId: String, onTick: (position: Double, countdown: Int) -> Unit) {
    var placed = false
    var badSince = 0L
    var saidAt = 0L
    var jumpAt = -10_000L
    var jumpFrom = 0L
    var jumpCost = 0.0
    var endSaid = false
    var still = Double.NaN // the paused position we already moved to

    e.onOutside = { playing -> Core.act(if (playing) "play" else "pause", e.position()) }
    try {
        while (true) {
            val u = Core.ui.value
            val s = u.snap
            if (s == null || s.src?.id != srcId) return
            val t = SystemClock.elapsedRealtime()
            val now = Core.clock.now()
            val running = s.running && !u.offline
            val count = Sync.countdown(running, s.posAt, now)
            val dur = e.duration()
            var target = Sync.target(s.running, s.pos, s.posAt, now)
            if (s.src.kind == "reel" && dur > 1) target %= dur // reels loop
            else if (dur > 1) target = target.coerceAtMost(dur)
            onTick(target, count)
            if (e.title.isNotEmpty()) Core.titleSeen(srcId, e.title)

            val ready = e.phase == Phase.Ready || e.phase == Phase.Ended
            if (ready && !placed) {
                placed = true
                if (abs(e.position() - target) > 0.8) { e.seek(target); jumpAt = t; still = target }
            }

            // Tell the server when what it believes about us stops being true.
            val myWait = u.me?.wait
            if (ready) badSince = 0 else if (badSince == 0L) badSince = t
            if (t - saidAt > 1200) {
                if (ready && (myWait == "load" || myWait == "buffer")) { saidAt = t; Core.setWait(srcId, false) }
                if (!ready && e.phase != Phase.Failed && myWait == null && s.playing && t - badSince > 1500) { saidAt = t; Core.setWait(srcId, true) }
            }

            when {
                e.phase == Phase.Failed -> {}
                !ready && !(running && count == 0) -> e.warm()
                running && count == 0 -> {
                    if (e.phase == Phase.Ended && dur > 1 && target >= dur - 0.5) {
                        if (!endSaid) { endSaid = true; Core.act("pause", dur) }
                    } else {
                        endSaid = false
                        e.play()
                        if (e.phase == Phase.Ready && jumpFrom != 0L) { // the last jump has landed
                            jumpCost = (jumpCost + (t - jumpFrom) / 1000.0) / 2
                            jumpFrom = 0
                        }
                        if (ready && !e.byHand) when (val f = Sync.fix(e.position(), target, e.canSpeed, t - jumpAt, jumpCost)) {
                            is Sync.Fix.Jump -> { e.seek(f.to); jumpAt = t; jumpFrom = t }
                            is Sync.Fix.Speed -> e.speed(f.rate)
                            Sync.Fix.None -> {}
                        }
                    }
                }
                else -> {
                    e.pause()
                    e.speed(1f)
                    // Once per position: some players land a little off and would be moved forever.
                    if (ready && !e.byHand && target != still && abs(e.position() - target) > 0.4) { e.seek(target); jumpAt = t; still = target }
                }
            }
            delay(if (count > 0) 60 else 250)
        }
    } finally {
        e.onOutside = null
    }
}

fun engineFor(c: Context, src: Src, start: Double): Engine? = when (src.kind) {
    "youtube" -> YouTube(c, src.ref, start)
    "reel" -> Reel(c, src.ref)
    "link" -> FilePlayer(c, Uri.parse(src.ref))
    "film" -> Films.playable(src.ref)?.let { FilePlayer(c, it) }
    else -> null
}

// ---- films and direct links -----------------------------------------------

class FilePlayer(c: Context, uri: Uri) : Engine {
    private val surface = SurfaceView(c)
    private var ours = false // the last play/pause came from us
    private var failed = false
    private var gone = false
    private val exo = ExoPlayer.Builder(c)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .build()

    override var shape = 16f / 9f; private set
    override var onOutside: ((Boolean) -> Unit)? = null
    override val view: View get() = surface
    override val canSpeed = true

    init {
        exo.setVideoSurfaceView(surface)
        exo.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0)
                    shape = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val outside = reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                if (outside && !playWhenReady && ours) { ours = false; onOutside?.invoke(false) }
            }

            override fun onPlayerError(error: PlaybackException) {
                // A dropped connection is worth another try; anything else is a file this phone cannot play.
                if (error.errorCode in 2000..2999 && uri.scheme != "file") Handler(Looper.getMainLooper()).postDelayed({ if (!gone) exo.prepare() }, 2000)
                else failed = true
            }
        })
        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.prepare()
    }

    override val phase: Phase
        get() = when {
            failed -> Phase.Failed
            exo.playbackState == Player.STATE_READY -> Phase.Ready
            exo.playbackState == Player.STATE_ENDED -> Phase.Ended
            else -> Phase.Buffering
        }

    override fun position() = exo.currentPosition / 1000.0
    override fun duration() = if (exo.duration == C.TIME_UNSET) 0.0 else exo.duration / 1000.0
    override fun play() { if (!exo.playWhenReady) { ours = true; exo.playWhenReady = true } }
    override fun pause() { if (exo.playWhenReady) { ours = false; exo.playWhenReady = false } }
    override fun seek(to: Double) = exo.seekTo((to * 1000).toLong())
    override fun speed(rate: Float) { if (exo.playbackParameters.speed != rate) exo.setPlaybackSpeed(rate) }
    override fun release() { gone = true; exo.release() }
}

// ---- web players -----------------------------------------------------------

@SuppressLint("SetJavaScriptEnabled")
private fun webView(c: Context) = WebView(c).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    setBackgroundColor(Color.BLACK)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.mediaPlaybackRequiresUserGesture = false
    settings.allowFileAccess = false
    settings.allowContentAccess = false
}

/** YouTube's own player, used through its public API. */
class YouTube(c: Context, id: String, start: Double) : Engine {
    private val main = Handler(Looper.getMainLooper())
    private val web = webView(c)
    private var state = -1
    private var pos = start
    private var posAt = 0L
    private var dur = 0.0
    private var played = false  // has shown at least one frame
    private var wantPlay = false
    private var orderedAt = 0L
    private var error = 0
    private var sound = false

    override var title = ""; private set
    override var onOutside: ((Boolean) -> Unit)? = null
    override val view: View get() = web
    override val canSpeed = false

    init {
        web.addJavascriptInterface(object {
            @JavascriptInterface fun tick(p: Double, d: Double, s: Int, t: String?) {
                main.post {
                    pos = p; posAt = SystemClock.elapsedRealtime(); dur = d
                    if (!t.isNullOrEmpty()) title = t
                    changed(s)
                }
            }
            @JavascriptInterface fun failed(code: Int) { main.post { error = code } }
        }, "Ghunja")
        web.webViewClient = object : WebViewClient() {
            // Taps on the logo or title would leave the player; the session stays here instead.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame
        }
        // YouTube asks embedded players to identify the app by this address.
        val origin = "https://com.ghunja.app"
        web.loadDataWithBaseURL(origin, page(id, start.toInt(), origin), "text/html", "utf-8", null)
    }

    private fun changed(s: Int) {
        if (s == state) return
        val before = state
        state = s
        if (s == 1) played = true
        val settled = SystemClock.elapsedRealtime() - orderedAt > 1200
        if (settled && before == 1 && s == 2 && wantPlay) { wantPlay = false; onOutside?.invoke(false) }
        if (settled && before == 2 && s == 1 && !wantPlay) { wantPlay = true; onOutside?.invoke(true) }
    }

    override val phase: Phase
        get() = when {
            error != 0 -> Phase.Failed
            state == 0 -> Phase.Ended
            !played -> Phase.Loading
            state == 1 || state == 2 -> Phase.Ready
            else -> Phase.Buffering
        }

    override fun position(): Double =
        if (state == 1 && posAt != 0L) pos + (SystemClock.elapsedRealtime() - posAt) / 1000.0 else pos

    override fun duration() = dur

    private fun js(code: String) = web.evaluateJavascript("try{$code}catch(e){}", null)

    private fun order(play: Boolean) {
        val t = SystemClock.elapsedRealtime()
        if (wantPlay == play && (t - orderedAt < 1500 || (state == 1) == play)) return
        wantPlay = play
        orderedAt = t
        js(if (play) "p.playVideo()" else "p.pauseVideo()")
    }

    override fun play() {
        if (!sound) { sound = true; js("p.unMute();p.setVolume(100)") }
        order(true)
    }

    override fun pause() = order(false)
    override fun warm() = order(true) // first frames load muted; sound comes with the real start

    override fun seek(to: Double) {
        pos = to
        posAt = SystemClock.elapsedRealtime()
        orderedAt = posAt
        js("p.seekTo($to,true)")
    }

    override fun release() { web.loadUrl("about:blank"); (web.parent as? ViewGroup)?.removeView(web); web.destroy() }

    private companion object {
        fun page(id: String, start: Int, origin: String) = """
<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>html,body,#p{margin:0;width:100%;height:100%;background:#000;overflow:hidden;border:0}</style></head>
<body><div id="p"></div><script>
var p;
function onYouTubeIframeAPIReady(){
  p=new YT.Player('p',{width:'100%',height:'100%',videoId:'$id',
    playerVars:{autoplay:1,mute:1,controls:0,disablekb:1,fs:0,playsinline:1,rel:0,start:$start,origin:'$origin'},
    events:{onReady:function(){p.mute();p.playVideo();setInterval(tick,250)},onStateChange:tick,onError:function(e){Ghunja.failed(e.data||1)}}});
}
function tick(){try{var d=p.getVideoData();Ghunja.tick(p.getCurrentTime()||0,p.getDuration()||0,p.getPlayerState(),d?d.title:'')}catch(e){}}
</script><script src="https://www.youtube.com/iframe_api"></script></body></html>"""
    }
}

/** An Instagram reel, on Instagram's own page. We steer the page's video if we can find it. */
class Reel(c: Context, url: String) : Engine {
    private val main = Handler(Looper.getMainLooper())
    private val web = webView(c)
    private var pos = 0.0
    private var posAt = 0L
    private var dur = 0.0
    private var playing = false
    private var found = false
    private var loaded = false
    private var gone = false
    private val openedAt = SystemClock.elapsedRealtime()

    override var onOutside: ((Boolean) -> Unit)? = null
    override val view: View get() = web
    override val canSpeed = false
    override val shape = 9f / 16f

    // The page may ask for a login first, so give the person time before falling back to the countdown alone.
    override val byHand get() = !found && SystemClock.elapsedRealtime() - openedAt > 15_000

    override val phase: Phase
        get() = when {
            found && loaded -> Phase.Ready
            byHand -> Phase.Ready
            else -> Phase.Loading
        }

    private val poll = object : Runnable {
        override fun run() {
            if (gone) return
            web.evaluateJavascript(LOOK) { r ->
                val v = r?.trim('"')?.split('|')
                if (v != null && v.size == 4) {
                    found = true
                    pos = v[0].toDoubleOrNull() ?: 0.0
                    dur = v[1].toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
                    playing = v[2] == "1"
                    loaded = (v[3].toIntOrNull() ?: 0) >= 3
                    posAt = SystemClock.elapsedRealtime()
                } else found = false
            }
            main.postDelayed(this, 250)
        }
    }

    init {
        web.webViewClient = object : WebViewClient() {
            // Stay on web pages: Instagram's page tries to jump to its app.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme != "https"
        }
        web.loadUrl(url)
        main.postDelayed(poll, 800)
    }

    override fun position() = if (playing) pos + (SystemClock.elapsedRealtime() - posAt) / 1000.0 else pos
    override fun duration() = dur
    override fun play() { if (found && !playing) web.evaluateJavascript("window.__g&&(__g.muted=false,__g.play())", null) }
    override fun pause() { if (found && playing) web.evaluateJavascript("window.__g&&__g.pause()", null) }
    override fun seek(to: Double) { pos = to; web.evaluateJavascript("window.__g&&(__g.currentTime=$to)", null) }
    override fun release() { gone = true; web.loadUrl("about:blank"); (web.parent as? ViewGroup)?.removeView(web); web.destroy() }

    private companion object {
        /** Finds the page's video, fits it to the frame once, and reports time|length|playing|loaded. */
        const val LOOK = """(function(){var v=document.querySelector('video');if(!v)return '';
if(window.__g!==v){window.__g=v;v.loop=true;v.pause();v.preload='auto';
v.style.cssText+=';position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;object-fit:contain!important;background:#000!important;z-index:2147483647!important'}
return [v.currentTime,v.duration,v.paused?0:1,v.readyState].join('|')})()"""
    }
}
