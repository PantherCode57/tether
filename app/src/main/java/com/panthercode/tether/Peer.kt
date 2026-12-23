package com.panthercode.tether

import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import org.webrtc.*
import java.nio.ByteBuffer

/** Pasa las imágenes a la pantalla que haya en cada momento, o a ninguna. */
class Relay : VideoSink {
    @Volatile var to: VideoSink? = null
    override fun onFrame(f: VideoFrame) { to?.onFrame(f) }
}

/**
 * Una llamada por dentro (WebRTC). Voz e imagen van cifradas y directas entre los dos móviles.
 * Desde el principio hay un hueco para la voz y otro para la imagen; encender la cámara o
 * compartir pantalla es solo cambiar lo que se mete en ese hueco, sin volver a negociar.
 */
class Peer(private val app: App, private val on: Events) {
    interface Events {
        fun linked()
        fun shaky()
        fun failed()
        fun told(j: JSONObject)
        fun screenStopped() {}
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    private fun ui(f: () -> Unit) { main.post { if (!closed) f() } }

    val theirs = Relay()
    val mine = Relay()
    private var ready: ((String) -> Unit)? = null
    private var channel: DataChannel? = null
    private val sound = factory(app).createAudioSource(MediaConstraints())
    private val voice = factory(app).createAudioTrack("voz", sound).apply { setEnabled(true) }
    private var slot: RtpSender? = null
    private var source: VideoSource? = null
    private var track: VideoTrack? = null
    private var taker: VideoCapturer? = null
    private var helper: SurfaceTextureHelper? = null

    private val pc: PeerConnection = factory(app).createPeerConnection(
        PeerConnection.RTCConfiguration(STUN.map { PeerConnection.IceServer.builder(it).createIceServer() }).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
        },
        object : PeerConnection.Observer {
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) { if (s == PeerConnection.IceGatheringState.COMPLETE) ui { flush() } }
            override fun onConnectionChange(s: PeerConnection.PeerConnectionState) {
                Log.i(TAG, "llamada: $s")
                ui { when (s) {
                    PeerConnection.PeerConnectionState.CONNECTED -> on.linked()
                    PeerConnection.PeerConnectionState.DISCONNECTED -> on.shaky()
                    PeerConnection.PeerConnectionState.FAILED -> on.failed()
                    else -> {}
                } }
            }
            override fun onTrack(t: RtpTransceiver) { (t.receiver.track() as? VideoTrack)?.addSink(theirs) }
            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceCandidate(c: IceCandidate?) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(s: MediaStream?) {}
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onDataChannel(d: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
        }) ?: throw IllegalStateException("no se puede crear la llamada")

    init {
        channel = pc.createDataChannel("estado", DataChannel.Init().apply { negotiated = true; id = 0 }).also { d ->
            d.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(n: Long) {}
                override fun onStateChange() { ui { if (d.state() == DataChannel.State.OPEN) say(state) } }
                override fun onMessage(b: DataChannel.Buffer) {
                    val x = ByteArray(b.data.remaining()); b.data.get(x)
                    if (x.size < 2000) try { val j = JSONObject(String(x)); ui { on.told(j) } } catch (e: Exception) { }
                }
            })
        }
    }

    // --- Negociar: todo de una vez, porque cada recado por Tor tarda ---------------------------

    private fun flush() { val f = ready ?: return; val d = pc.localDescription ?: return; ready = null; f(d.description) }
    private fun gather(f: (String) -> Unit) { ready = f; main.postDelayed({ if (!closed) flush() }, 5000) }

    private open inner class Sdp(val then: (SessionDescription?) -> Unit) : SdpObserver {
        override fun onCreateSuccess(d: SessionDescription) = ui { then(d) }
        override fun onSetSuccess() = ui { then(null) }
        override fun onCreateFailure(e: String?) { Log.w(TAG, "sdp: $e"); ui { on.failed() } }
        override fun onSetFailure(e: String?) { Log.w(TAG, "sdp: $e"); ui { on.failed() } }
    }

    fun offer(f: (String) -> Unit) {
        val i = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
        pc.addTransceiver(voice, i)
        slot = pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, i).sender.also { it.setTrack(track, false) }
        gather(f)
        pc.createOffer(Sdp { d -> pc.setLocalDescription(Sdp { }, d) }, MediaConstraints())
    }

    fun answer(sdp: String, f: (String) -> Unit) {
        pc.setRemoteDescription(Sdp {
            for (t in pc.transceivers) {
                t.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                if (t.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO) t.sender.setTrack(voice, false)
                else slot = t.sender.also { it.setTrack(track, false) }
            }
            gather(f)
            pc.createAnswer(Sdp { d -> pc.setLocalDescription(Sdp { }, d) }, MediaConstraints())
        }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    fun accept(sdp: String) = pc.setRemoteDescription(Sdp { }, SessionDescription(SessionDescription.Type.ANSWER, sdp))

    // --- Lo que se manda ----------------------------------------------------------------------

    private var state = JSONObject().put("mic", true).put("ve", "nada")
    /** Le cuenta al otro si tengo el micro puesto y qué imagen mando. */
    fun say(j: JSONObject) {
        if (!j.has("fin")) state = j
        val d = channel ?: return
        if (d.state() == DataChannel.State.OPEN) d.send(DataChannel.Buffer(ByteBuffer.wrap(j.toString().toByteArray()), false))
    }

    fun mic(v: Boolean) { voice.setEnabled(v) }

    private fun use(s: VideoSource?) {
        val t = s?.let { factory(app).createVideoTrack("imagen", it).apply { setEnabled(true); addSink(mine) } }
        slot?.setTrack(t, false)
        track?.let { it.removeSink(mine); it.dispose() }; source?.dispose()
        track = t; source = s
    }

    private fun stopTaking() {
        taker?.let { try { it.stopCapture() } catch (e: Exception) { }; it.dispose() }; taker = null
        helper?.dispose(); helper = null
    }

    fun nothing() { stopTaking(); use(null) }

    fun camera(): Boolean {
        val e: CameraEnumerator = if (Camera2Enumerator.isSupported(app)) Camera2Enumerator(app) else Camera1Enumerator(true)
        val name = e.deviceNames.firstOrNull { e.isFrontFacing(it) } ?: e.deviceNames.firstOrNull() ?: return false
        val c = e.createCapturer(name, null) ?: return false
        stopTaking()
        val s = factory(app).createVideoSource(false)
        helper = SurfaceTextureHelper.create("camara", egl.eglBaseContext)
        c.initialize(helper, app, s.capturerObserver)
        // En móviles justitos, menos imagen a cambio de que no se atasque.
        if (app.weak) c.startCapture(480, 360, 15) else c.startCapture(1280, 720, 24)
        taker = c; use(s)
        return true
    }
    fun flip() { (taker as? CameraVideoCapturer)?.switchCamera(null) }

    fun screen(consent: Intent) {
        stopTaking()
        val m = app.resources.displayMetrics; val z = minOf(1f, (if (app.weak) 960f else 1280f) / maxOf(m.widthPixels, m.heightPixels))
        val s = factory(app).createVideoSource(true)
        val c = ScreenCapturerAndroid(consent, object : MediaProjection.Callback() { override fun onStop() = ui { on.screenStopped() } })
        helper = SurfaceTextureHelper.create("pantalla", egl.eglBaseContext)
        c.initialize(helper, app, s.capturerObserver)
        c.startCapture((m.widthPixels * z).toInt() / 2 * 2, (m.heightPixels * z).toInt() / 2 * 2, if (app.weak) 10 else 15)
        taker = c; use(s)
    }

    /** Solo para las pruebas: una imagen inventada. */
    fun fake(): CapturerObserver { val s = factory(app).createVideoSource(false); use(s); return s.capturerObserver }

    fun close() {
        if (closed) return
        closed = true; ready = null; theirs.to = null; mine.to = null
        stopTaking(); channel?.unregisterObserver(); channel?.dispose(); channel = null
        slot?.setTrack(null, false)
        pc.dispose()
        track?.dispose(); source?.dispose(); voice.dispose(); sound.dispose(); track = null; source = null
    }

    companion object {
        /** Ayudan a cada móvil a saber su dirección en internet. No ven la llamada. */
        val STUN = listOf("stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302")
        val egl: EglBase by lazy { EglBase.create() }
        private var made: PeerConnectionFactory? = null
        /** Tarda y ocupa memoria: se crea en la primera llamada, no al abrir la app. */
        fun factory(app: App): PeerConnectionFactory = made ?: run {
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions())
            PeerConnectionFactory.builder()
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                .createPeerConnectionFactory().also { made = it }
        }
    }
}
