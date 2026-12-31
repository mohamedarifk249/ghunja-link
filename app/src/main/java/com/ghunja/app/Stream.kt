package com.ghunja.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.View
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.CandidatePairChangeEvent
import org.webrtc.CapturerObserver
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RendererCommon
import org.webrtc.RtpParameters
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.locks.LockSupport
import kotlin.coroutines.resume
import kotlin.math.abs

/** Where the sound we send comes from: the film being played, or everything this phone is playing. */
interface Feed {
    /** Writes 10 ms of 48 kHz stereo into [out]. False when there is nothing to send. */
    fun fill(out: ByteBuffer): Boolean

    /** True when [fill] itself waits for the 10 ms to pass. */
    val keepsTime: Boolean
}

/** The live-video engine, loaded the first time something is shared. */
object Rtc {
    val egl: EglBase by lazy { EglBase.create() }
    @Volatile var feed: Feed? = null
    private var due = 0L

    val factory: PeerConnectionFactory by lazy {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(Core.app).createInitializationOptions())
        val sound = JavaAudioDeviceModule.builder(Core.app)
            .setInputSampleRate(SoundLine.RATE).setOutputSampleRate(SoundLine.RATE)
            .setUseStereoInput(true).setUseStereoOutput(true)
            .setUseHardwareAcousticEchoCanceler(false).setUseHardwareNoiseSuppressor(false)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setAudioBufferCallback { buffer, _, _, _, _, _ -> next(buffer) }
            .createAudioDeviceModule()
        sound.setAudioRecordEnabled(false) // the microphone is never opened: only [feed] is sent
        PeerConnectionFactory.builder()
            // Keep half a second of picture in hand before showing it, so a short drop on the network passes unnoticed.
            .setFieldTrials("WebRTC-ForcePlayoutDelay/max_ms:4000,min_ms:500/")
            .setAudioDeviceModule(sound)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
    }

    /** Called in a loop on the sound thread. With the microphone off, nothing but us keeps it at one call per 10 ms. */
    private fun next(buffer: ByteBuffer): Long {
        buffer.clear()
        val f = feed
        val got = try { f != null && f.fill(buffer) } catch (_: Exception) { false }
        if (!got || f?.keepsTime != true) {
            val now = System.nanoTime()
            if (abs(now - due) > 100_000_000) due = now
            due += 10_000_000
            val wait = due - System.nanoTime()
            if (wait > 0) LockSupport.parkNanos(wait)
        }
        return System.nanoTime()
    }
}

/**
 * The direct line between the two phones: one sends picture and sound, the other shows them.
 * Ghunja's server only passes the few short notes they need to find each other. The watching phone does the calling,
 * and calls again whenever the line drops, so the sender never has to know why.
 */
object Line {
    enum class State { Off, Calling, On, Blocked }

    val state = MutableStateFlow(State.Off)

    private class Give(val video: VideoTrack, val sound: AudioTrack, val source: AudioSource)

    private var srcId = ""
    private var key = ""         // names one attempt, so late notes from an older one are ignored
    private var pc: PeerConnection? = null
    private var up = false
    private var answered = false // the other phone's description is in place
    private val early = ArrayList<IceCandidate>()
    private var loop: Job? = null
    private var give: Give? = null
    private var show: ((VideoTrack?) -> Unit)? = null
    private var helpers: List<PeerConnection.IceServer>? = null
    private val ways = LinkedHashMap<String, Int>() // which kinds of way each side offered, to tell afterwards why it failed
    private var began = 0L

    /** "mine host 2, mine relay 1, ..." */
    private fun seen() = "ms=${SystemClock.elapsedRealtime() - began} answered=$answered " + ways.entries.joinToString(", ") { "${it.key} ${it.value}" }
    private fun count(who: String, sdp: String) {
        val k = "$who ${sdp.substringAfter(" typ ", "?").substringBefore(' ')}"
        ways[k] = (ways[k] ?: 0) + 1
    }
    private var helpersFor = ""

    /** Sends [picture] and whatever [Rtc.feed] plays, each time the other phone asks. */
    fun serve(id: String, picture: VideoSource) {
        close()
        srcId = id
        val plain = MediaConstraints().apply { // a film is not a phone call: leave its sound alone
            for (k in listOf("googEchoCancellation", "googAutoGainControl", "googNoiseSuppression", "googHighpassFilter"))
                mandatory.add(MediaConstraints.KeyValuePair(k, "false"))
        }
        val f = Rtc.factory
        val s = f.createAudioSource(plain)
        give = Give(f.createVideoTrack("picture", picture), f.createAudioTrack("sound", s), s)
        state.value = State.Calling
        Core.scope.launch { helpers() }
    }

    /** Asks for the live source [id] and keeps asking. [show] gets the picture, and null when it is about to go away. */
    fun watch(id: String, film: Boolean, show: (VideoTrack?) -> Unit) {
        close()
        srcId = id
        this.show = show
        state.value = State.Calling
        loop = Core.scope.launch {
            helpers()
            var fails = 0
            while (true) { // one attempt per turn
                key = UUID.randomUUID().toString()
                var asked = 0L
                var good = SystemClock.elapsedRealtime()
                var wasUp = false
                while (true) {
                    val t = SystemClock.elapsedRealtime()
                    when {
                        pc == null -> {
                            good = t
                            if (t - asked >= 2000) { asked = t; note("want") }
                        }
                        up -> { good = t; wasUp = true; fails = 0; state.value = State.On }
                        t - good > (if (wasUp) 8000 else 15_000) -> break
                    }
                    delay(250)
                }
                if (!wasUp) {
                    fails++
                    Core.directFailed()
                    Core.trouble("line-fail", "try=$fails ${seen()}")
                }
                state.value = if (fails >= 1) State.Blocked else State.Calling
                hang()
                if (fails >= 1 && film) repeat(5) { Core.hint("blocked", id); delay(1500) } // the source changes under us once it is heard
            }
        }
    }

    /** Ends the line for [id]. Ignored when another source has already taken the line over. */
    fun close(id: String) { if (id == srcId) close() }

    private fun close() {
        loop?.cancel(); loop = null
        hang()
        show = null
        give?.let { it.video.dispose(); it.sound.dispose(); it.source.dispose() }
        give = null
        srcId = ""
        key = ""
        state.value = State.Off
    }

    private fun hang() {
        up = false
        answered = false
        early.clear()
        val p = pc ?: return
        pc = null
        show?.invoke(null)
        p.dispose()
    }

    private fun note(type: String, more: JSONObject = JSONObject()) =
        Core.note(more.put("s", srcId).put("k", key).put("t", type))

    /** A note from the other phone. */
    fun onNote(j: JSONObject) {
        if (srcId.isEmpty() || j.optString("s") != srcId) return
        val k = j.optString("k")
        when (j.optString("t")) {
            "want" -> if (give != null) Core.scope.launch { offer(k) }
            "offer" -> if (show != null && k == key && pc == null) Core.scope.launch { accept(k, j.optString("sdp")) }
            "answer" -> if (give != null && k == key && !answered) Core.scope.launch {
                val p = pc ?: return@launch
                if (p.put(false, SessionDescription(SessionDescription.Type.ANSWER, j.optString("sdp"))) && p === pc) met(p)
            }
            "way" -> if (k == key) {
                val c = IceCandidate(j.optString("m"), j.optInt("n"), j.optString("c"))
                count("their", c.sdp)
                val p = pc
                if (p != null && answered) p.addIceCandidate(c) else early.add(c)
            }
        }
    }

    /** Both descriptions are in place; the ways found meanwhile can be tried now. */
    private fun met(p: PeerConnection) {
        answered = true
        early.forEach { p.addIceCandidate(it) }
        early.clear()
    }

    private suspend fun offer(k: String) {
        if (k == key && pc != null) { // asked again: our first answer got lost on the way
            if (!answered) pc?.localDescription?.let { note("offer", JSONObject().put("sdp", it.description)) }
            return
        }
        val ice = helpers()
        val g = give ?: return
        if (k == key) return
        hang()
        key = k
        val p = connect(ice, k) ?: return
        pc = p
        p.setBitrate(100_000, 800_000, 2_600_000)
        val send = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf("ghunja"))
        val video = p.addTransceiver(g.video, send)
        val sound = p.addTransceiver(g.sound, send)
        // Phones with a chip for H.264 stay cool with it; the others fall back to VP8.
        val codecs = Rtc.factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs
        video.setCodecPreferences(codecs.sortedBy { when (it.name.uppercase()) { "H264" -> 0; "VP8" -> 1; else -> 2 } })
        val o = p.make(true) ?: return
        if (p !== pc || !p.put(true, o) || p !== pc) return
        video.sender.parameters.let {
            // On a weak network lose sharpness, not smoothness.
            it.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
            it.encodings.firstOrNull()?.maxBitrateBps = 2_400_000
            video.sender.setParameters(it)
        }
        sound.sender.parameters.let {
            it.encodings.firstOrNull()?.bitratePriority = 4.0
            sound.sender.setParameters(it)
        }
        note("offer", JSONObject().put("sdp", o.description))
    }

    private suspend fun accept(k: String, sdp: String) {
        val p = connect(helpers(), k) ?: return
        if (k != key || pc != null) { p.dispose(); return }
        pc = p
        if (!p.put(false, SessionDescription(SessionDescription.Type.OFFER, sdp)) || p !== pc) return
        met(p)
        val a = p.make(false) ?: return
        val mine = SessionDescription(a.type, askStereo(a.description))
        if (p !== pc || !p.put(true, mine) || p !== pc) return
        note("answer", JSONObject().put("sdp", mine.description))
    }

    private fun connect(ice: List<PeerConnection.IceServer>, k: String): PeerConnection? {
        val cfg = PeerConnection.RTCConfiguration(ice).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        fun here(what: () -> Unit) { Core.scope.launch { if (k == key && pc != null) what() } }
        ways.clear()
        began = SystemClock.elapsedRealtime()
        return Rtc.factory.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) = here {
                count("mine", candidate.sdp)
                note("way", JSONObject().put("m", candidate.sdpMid).put("n", candidate.sdpMLineIndex).put("c", candidate.sdp))
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) = here {
                up = newState == PeerConnection.PeerConnectionState.CONNECTED
                if (give != null) state.value = if (up) State.On else State.Calling
            }

            override fun onSelectedCandidatePairChanged(event: CandidatePairChangeEvent) = here {
                val relayed = " typ relay" in event.local.sdp || " typ relay" in event.remote.sdp
                Core.trouble("line-ok", "relayed=$relayed ${seen()} by ${event.local.serverUrl}")
                if (relayed && give != null) pc?.senders?.firstOrNull { it.track()?.kind() == "video" }?.let { v -> // the relay's monthly allowance is not endless
                    v.parameters = v.parameters.also { p -> p.encodings.firstOrNull()?.maxBitrateBps = 1_200_000 }
                }
            }

            override fun onTrack(transceiver: RtpTransceiver) = here { (transceiver.receiver.track() as? VideoTrack)?.let { show?.invoke(it) } }

            override fun onSignalingChange(newState: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: MediaStream) {}
            override fun onRemoveStream(stream: MediaStream) {}
            override fun onDataChannel(dataChannel: DataChannel) {}
            override fun onRenegotiationNeeded() {}
        })
    }

    /** Public servers that tell each phone how it looks from outside, and a relay if the server has one for us. */
    private suspend fun helpers(): List<PeerConnection.IceServer> {
        val token = Core.ui.value.sess?.token.orEmpty()
        helpers?.let { if (helpersFor == token) return it }
        val list = try {
            Net.rpc("ice_servers", JSONObject().put("p_token", token)).getJSONArray("servers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        } catch (_: Exception) {
            emptyList()
        }
        val out = list.map { s ->
            val urls = s.opt("urls").let { u -> if (u is JSONArray) (0 until u.length()).map { u.getString(it) } else listOf(u.toString()) }
            // Many relays use certificates this library does not know. Skipping that check gives nothing away:
            // the login is never sent in the open, and picture and sound are locked from phone to phone regardless.
            PeerConnection.IceServer.builder(urls).setUsername(s.optString("username")).setPassword(s.optString("credential"))
                .setTlsCertPolicy(PeerConnection.TlsCertPolicy.TLS_CERT_POLICY_INSECURE_NO_CHECK).createIceServer()
        }
        if (out.isEmpty()) return listOf(PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer())
        helpers = out
        helpersFor = token
        return out
    }

    private suspend fun PeerConnection.make(offer: Boolean): SessionDescription? = suspendCancellableCoroutine { c ->
        val o = object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription) { if (c.isActive) c.resume(sdp) }
            override fun onCreateFailure(error: String?) { if (c.isActive) c.resume(null) }
            override fun onSetSuccess() {}
            override fun onSetFailure(error: String?) {}
        }
        if (offer) createOffer(o, MediaConstraints()) else createAnswer(o, MediaConstraints())
    }

    private suspend fun PeerConnection.put(mine: Boolean, sdp: SessionDescription): Boolean = suspendCancellableCoroutine { c ->
        val o = object : SdpObserver {
            override fun onSetSuccess() { if (c.isActive) c.resume(true) }
            override fun onSetFailure(error: String?) { if (c.isActive) c.resume(false) }
            override fun onCreateSuccess(sdp: SessionDescription) {}
            override fun onCreateFailure(error: String?) {}
        }
        if (mine) setLocalDescription(o, sdp) else setRemoteDescription(o, sdp)
    }
}

/** A view that draws live frames, fitted inside whatever space it gets. */
private fun liveScreen(c: Context, onShape: (Float) -> Unit): SurfaceViewRenderer = SurfaceViewRenderer(c).apply {
    init(Rtc.egl.eglBaseContext, object : RendererCommon.RendererEvents {
        override fun onFirstFrameRendered() {}
        override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
            if (videoWidth > 0 && videoHeight > 0)
                onShape(if (rotation % 180 == 0) videoWidth.toFloat() / videoHeight else videoHeight.toFloat() / videoWidth)
        }
    })
    setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
    setEnableHardwareScaler(true)
}

/** Sends the last picture again while nothing moves: the other phone may just have joined, and must know we are still here. */
private class Repeat(private val helper: SurfaceTextureHelper) : Runnable {
    @Volatile var last = 0L
    private val main = Handler(Looper.getMainLooper())
    private var on = true

    init { main.postDelayed(this, 300) }

    override fun run() {
        if (!on) return
        if (last != 0L && System.nanoTime() - last > 400_000_000) helper.forceFrame()
        main.postDelayed(this, 300)
    }

    fun stop() { on = false; main.removeCallbacks(this) }
}

// ---- a film, on the phone that has it ---------------------------------------------

/** Takes the film's picture and sound out of the player, shows them here, and sends the same to the other phone. */
class FilmOut(c: Context, private val srcId: String) {
    private val sound = SoundLine()
    private val screen = liveScreen(c) {}
    private val helper = SurfaceTextureHelper.create("film", Rtc.egl.eglBaseContext)
    private val picture = Rtc.factory.createVideoSource(false)
    private val repeat = Repeat(helper)
    private val feed = object : Feed {
        override val keepsTime = false
        override fun fill(out: ByteBuffer) = sound.take(out, System.nanoTime())
    }

    val view: View get() = screen
    val surface = Surface(helper.surfaceTexture)
    val renderers = object : DefaultRenderersFactory(c) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            Tap(DefaultAudioSink.Builder(context).build(), sound)
    }.setEnableDecoderFallback(true)

    init {
        val any = VideoSource.AspectRatio.UNDEFINED
        picture.adaptOutputFormat(any, 1280 * 720, any, 1280 * 720, 30)
        val out = picture.capturerObserver
        out.onCapturerStarted(true)
        helper.startListening { f ->
            val now = System.nanoTime()
            repeat.last = now
            f.buffer.retain()
            val g = VideoFrame(f.buffer, f.rotation, now)
            screen.onFrame(g)
            out.onFrameCaptured(g)
            g.release()
        }
        Line.serve(srcId, picture)
        Rtc.feed = feed
    }

    fun size(w: Int, h: Int) = helper.setTextureSize(w, h)

    fun release() {
        repeat.stop()
        if (Rtc.feed === feed) Rtc.feed = null
        helper.stopListening()
        Line.close(srcId)
        picture.dispose()
        surface.release()
        helper.dispose()
        screen.release()
    }

    /** Listens in on the sound going to the speaker, and on where the speaker has got to. */
    private class Tap(inner: AudioSink, private val line: SoundLine) : ForwardingAudioSink(inner) {
        private var seen: ByteBuffer? = null // handed in again until the speaker has taken all of it

        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
            val pcm = inputFormat.sampleMimeType == MimeTypes.AUDIO_RAW
            val float = inputFormat.pcmEncoding == C.ENCODING_PCM_FLOAT
            line.format(inputFormat.sampleRate, inputFormat.channelCount, float, pcm && (float || inputFormat.pcmEncoding == C.ENCODING_PCM_16BIT))
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            if (buffer !== seen) { line.put(buffer, presentationTimeUs); seen = buffer }
            val done = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            if (done) seen = null
            return done
        }

        override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
            val at = super.getCurrentPositionUs(sourceEnded)
            if (at != AudioSink.CURRENT_POSITION_NOT_SET) line.clock(at, System.nanoTime())
            return at
        }

        override fun play() { super.play(); line.run(true) }
        override fun pause() { super.pause(); line.run(false) }
        override fun flush() { super.flush(); seen = null; line.drop() }
        override fun reset() { super.reset(); seen = null; line.drop() }
    }
}

// ---- the watching phone -------------------------------------------------------------

/** What the other phone is sending. The real player is over there: this side shows it, and steers it through the session. */
class LiveView(c: Context, private val src: Src) : Engine {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var last = 0L
    private var track: VideoTrack? = null
    private val length = src.live?.length ?: 0.0

    override var shape = 16f / 9f; private set
    private val screen = liveScreen(c) { s -> main.post { shape = s } }
    private val sink = VideoSink { f -> last = SystemClock.elapsedRealtime(); screen.onFrame(f) }

    override var onOutside: ((Boolean) -> Unit)? = null
    override val view: View get() = screen
    override val canSpeed = false

    init {
        Line.watch(src.id, src.live?.isFilm == true) { t ->
            track?.removeSink(sink)
            track = t
            t?.addSink(sink)
        }
    }

    override val phase: Phase
        get() = when {
            last == 0L -> Phase.Loading
            SystemClock.elapsedRealtime() - last < 5000 -> Phase.Ready
            else -> Phase.Buffering
        }

    override fun position() = Core.ui.value.snap?.let { Core.position(it) } ?: 0.0
    override fun duration() = length
    override fun play() {}
    override fun pause() {}
    override fun seek(to: Double) {}
    override fun release() { Line.close(src.id); track?.removeSink(sink); track = null; screen.release() }
}

// ---- this phone's screen ---------------------------------------------------------------

/** Everything this phone plays, except calls and apps that forbid it. Android asks for the microphone permission even for this. */
@RequiresApi(29)
class ScreenSound @SuppressLint("MissingPermission") constructor(p: MediaProjection) : Feed {
    private val rec = AudioRecord.Builder()
        .setAudioFormat(
            AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SoundLine.RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        )
        .setBufferSizeInBytes(SoundLine.FRAMES * 4 * 20)
        .setAudioPlaybackCaptureConfig(
            AudioPlaybackCaptureConfiguration.Builder(p).addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
        )
        .build()

    @Volatile private var over = false

    init { rec.startRecording() }

    override val keepsTime = true
    override fun fill(out: ByteBuffer) = synchronized(this) { !over && rec.read(out, SoundLine.FRAMES * 4) == SoundLine.FRAMES * 4 }

    fun release() {
        over = true
        runCatching { rec.stop() } // ends a read that is still waiting, so the lock comes free
        synchronized(this) { rec.release() }
    }
}

/** Forwards frames to [out] until told otherwise; [Screen] decides which part of the picture may leave. */
internal class Gate(private val out: CapturerObserver, private val pass: (VideoFrame) -> VideoFrame?) : CapturerObserver {
    override fun onCapturerStarted(success: Boolean) = out.onCapturerStarted(success)
    override fun onCapturerStopped() = out.onCapturerStopped()
    override fun onFrameCaptured(frame: VideoFrame) {
        val g = pass(frame) ?: return
        out.onFrameCaptured(g)
        g.release()
    }
}
