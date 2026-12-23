package com.panthercode.tether

import android.Manifest
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** La llamada en curso, si la hay. Todo ocurre en el hilo principal. */
class Calls(private val app: App) : Peer.Events {
    enum class S { IDLE, CALLING, RINGING, LINKING, LIVE, OVER }

    @Volatile var s = S.IDLE; private set
    var onion = ""; private set
    var name = ""; private set
    private var id = ""
    var video = false; private set       // si empezó como videollamada
    private var mine = false
    private var offer = ""
    var since = 0L; private set
    var status = ""; private set
    /** Por qué ha terminado mal (vacío si ha terminado bien). */
    var trouble = ""; private set
    var peer: Peer? = null; private set
    var mic = true; private set
    var cam = false; private set
    var screen = false; private set
    var loud = false; private set
    var theirMic = true; private set
    var theirView = "nada"; private set  // nada, camara, pantalla
    private var consent: Intent? = null
    val listeners = LinkedHashSet<() -> Unit>()
    val busy get() = s != S.IDLE && s != S.OVER

    private val net = Executors.newCachedThreadPool()
    private val timer = Runnable { late() }
    private var tone: ToneGenerator? = null
    private fun tell() { listeners.toList().forEach { it() }; if (busy) CallService.update(app) }
    private fun alarm(sec: Int) { app.ui.removeCallbacks(timer); if (sec > 0) app.ui.postDelayed(timer, sec * 1000L) }

    private fun begin(onion: String, name: String, id: String, video: Boolean, mine: Boolean, s: S, status: String) {
        app.ui.removeCallbacks(rest)
        this.onion = onion; this.name = name; this.id = id; this.video = video; this.mine = mine; this.s = s; this.status = status
        since = 0; trouble = ""; mic = true; cam = false; screen = false; loud = video; theirMic = true; theirView = "nada"; offer = ""; consent = null
    }

    // --- Llamar ---------------------------------------------------------------------------------

    fun call(c: Contact, video: Boolean) {
        if (busy) return
        begin(c.onion, c.name, UUID.randomUUID().toString(), video, true, S.CALLING, "Buscando a ${c.name}…")
        tell(); audio(true)
        if (!open()) return
        if (video) camera(true)
        val mineId = id
        peer!!.offer { sdp ->
            net.execute {
                val e = try { app.node.call(c.onion, "ring", mineId, video, sdp).let { if (it.optBoolean("ok")) "" else it.optString("e") } } catch (x: IOException) { "io" }
                app.ui.post {
                    if (id != mineId || s != S.CALLING) return@post
                    when (e) {
                        "" -> { status = "Sonando…"; ringback(); alarm(55); tell() }
                        "busy" -> over("${c.name} está en otra llamada")
                        "bad" -> over("${c.name} tiene que actualizar Tether para poder hablar")
                        else -> over("${c.name} no tiene conexión ahora")
                    }
                }
            }
        }
        alarm(110)
    }

    private fun open(): Boolean = try { peer = Peer(app, this); true } catch (e: Throwable) { Log.e(TAG, "llamada", e); over("Este móvil no puede hacer llamadas"); false }

    private fun late() = when (s) {
        S.CALLING -> { send("hang"); over("${name} no contesta") }
        S.RINGING -> over("")
        S.LINKING -> { send("hang"); over(NOLINK) }
        S.LIVE -> over("Se ha cortado la conexión")
        else -> {}
    }

    // --- Me llaman --------------------------------------------------------------------------------

    /** Llega por Tor, ya comprobado que es de quien dice ser. Devuelve el motivo si no se puede atender. */
    fun arrived(c: Contact, op: String, id: String, video: Boolean, sdp: String): String? {
        val t = FutureTask<String?> { handle(c, op, id, video, sdp) }
        app.ui.post(t)
        return try { t.get(8, TimeUnit.SECONDS) } catch (e: Exception) { "busy" }
    }

    private fun handle(c: Contact, op: String, id: String, video: Boolean, sdp: String): String? {
        if (op == "ring") {
            if (busy && this.id == id) return null
            if (s == S.CALLING && onion == c.onion) {          // nos llamamos a la vez
                if (app.node.me() < c.onion) return null       // vale la mía
                val v = this.video || video
                shut(); begin(c.onion, c.name, id, v, false, S.RINGING, "")
                offer = sdp; answer(this.video); return null
            }
            if (busy) { note(c, id, false, video, "perdida"); return "busy" }
            begin(c.onion, c.name, id, video, false, S.RINGING, if (video) "Videollamada entrante" else "Llamada entrante")
            offer = sdp; ring(c); alarm(50); tell()
            return null
        }
        if (id != this.id || c.onion != onion || !busy) return null
        if (op == "answer" && s == S.CALLING) { ringback(false); s = S.LINKING; status = "Conectando…"; alarm(30); peer?.accept(sdp); tell() }
        if (op == "no") over("${name} no puede hablar ahora")
        if (op == "hang") over("")
        return null
    }

    /** Hay que tener ya el permiso del micro (y el de la cámara, si es con vídeo). */
    fun answer(withVideo: Boolean) {
        if (s != S.RINGING) return
        s = S.LINKING; status = "Conectando…"; video = withVideo; loud = withVideo
        app.unring(); audio(true); tell(); alarm(60)
        if (!open()) return
        if (withVideo) camera(true)
        val mineId = id; val to = onion
        peer!!.answer(offer) { sdp ->
            net.execute {
                var done = false
                for (n in 1..3) { if (done || id != mineId || !busy) break; done = try { app.node.call(to, "answer", mineId, withVideo, sdp).optBoolean("ok") } catch (e: IOException) { false } }
                if (!done) app.ui.post { if (id == mineId && s == S.LINKING) over(NOLINK) }
            }
        }
    }

    fun decline() { if (s == S.RINGING) { send("no"); over("", "rechazada") } }

    fun hang() {
        when (s) {
            S.RINGING -> decline()
            S.CALLING, S.LINKING, S.LIVE -> { peer?.say(JSONObject().put("fin", true)); send("hang"); over("") }
            else -> close()
        }
    }

    private fun send(op: String) {
        val to = onion; val i = id
        net.execute { for (n in 1..2) try { app.node.call(to, op, i, false, ""); return@execute } catch (e: IOException) { } }
    }

    // --- Durante la llamada -------------------------------------------------------------------------

    override fun linked() {
        if (s != S.LINKING && s != S.LIVE) return
        if (since == 0L) since = System.currentTimeMillis()
        s = S.LIVE; status = ""; alarm(0); state(); tell()
    }
    override fun shaky() { if (s == S.LIVE) { status = "Reconectando…"; alarm(20); tell() } }
    override fun failed() { if (busy) { send("hang"); over(if (since == 0L) NOLINK else "Se ha cortado la conexión") } }
    override fun told(j: JSONObject) {
        if (j.optBoolean("fin")) { over(""); return }
        theirMic = j.optBoolean("mic", true); theirView = j.optString("ve", "nada"); tell()
    }
    private fun state() { peer?.say(JSONObject().put("mic", mic).put("ve", if (screen) "pantalla" else if (cam) "camara" else "nada")) }

    fun turnMic() { mic = !mic; peer?.mic(mic); state(); tell() }
    fun turnLoud() { loud = !loud; route(); tell() }
    fun flip() { peer?.flip() }

    fun camera(v: Boolean) {
        if (v && app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val p = peer ?: return
        screen = false; consent = null
        cam = v && try { p.camera() } catch (e: Exception) { Log.w(TAG, "cámara", e); false }
        if (!cam) p.nothing()
        if (cam && !loud) { loud = true; route() }
        state(); tell()
    }

    /** Android obliga a avisar primero con el servicio y solo después deja mirar la pantalla. */
    fun share(i: Intent) { if (s != S.LIVE) return; consent = i; screen = true; cam = false; tell() }
    internal fun serviceUp() {
        val i = consent ?: return; consent = null
        try { peer?.screen(i); state(); tell() } catch (e: Exception) { Log.w(TAG, "pantalla", e); screenStopped() }
    }
    fun unshare() { screen = false; consent = null; peer?.nothing(); state(); tell() }
    override fun screenStopped() { if (screen) unshare() }

    // --- Terminar -------------------------------------------------------------------------------------

    private val rest = Runnable { close() }
    private fun shut() { peer?.close(); peer = null; ringback(false); app.unring() }

    private fun over(why: String, how: String = "") {
        if (!busy) return
        val was = s; s = S.OVER; trouble = why; alarm(0); shut(); audio(false)
        val sec = if (since > 0) (System.currentTimeMillis() - since) / 1000 else -1
        status = if (why.isNotEmpty()) why else "Llamada terminada"
        val text = when {
            sec >= 0 -> if (sec < 60) "$sec s" else "${sec / 60} min"
            was == S.RINGING && how.isEmpty() -> "perdida"
            how.isNotEmpty() -> how
            else -> "sin respuesta"
        }
        app.db.contact(onion)?.let { note(it, id, mine, video, text) }
        screen = false; cam = false
        CallService.stop(app); tell()
        // Si ha ido bien se cierra sola; si no, se queda para poder leer el motivo.
        if (why.isEmpty()) app.ui.postDelayed(rest, 1300)
    }
    fun close() { app.ui.removeCallbacks(rest); if (s == S.OVER) { s = S.IDLE; tell() } }

    private fun note(c: Contact, id: String, mine: Boolean, video: Boolean, text: String) {
        val missed = text == "perdida"; val what = (if (video) "Videollamada" else "Llamada") + if (text.first().isDigit()) " · $text" else " $text"
        app.db.addMsg(Msg(c.onion, "tel-$id", mine, what, System.currentTimeMillis(), true, !missed, Msg.CALL))
        if (missed) app.missedCall(c, what); app.changed(c.onion)
    }

    private fun ring(c: Contact) { if (!c.muted && app.on("avisos")) app.ringing(c, video) }

    // --- Sonido ---------------------------------------------------------------------------------------

    private val am by lazy { app.getSystemService(AudioManager::class.java) }
    private var focus: AudioFocusRequest? = null
    private val near by lazy { app.getSystemService(PowerManager::class.java).run { if (isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "tether:oreja").apply { setReferenceCounted(false) } else null } }

    private fun ringback(v: Boolean = true) {
        try { if (v) { tone = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) } } else { tone?.stopTone(); tone?.release(); tone = null } } catch (e: RuntimeException) { tone = null }
    }

    private fun audio(v: Boolean) {
        if (v) {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 26) focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build().also { am.requestAudioFocus(it) }
            route()
        } else {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice() else @Suppress("DEPRECATION") run { am.isSpeakerphoneOn = false }
            if (Build.VERSION.SDK_INT >= 26) focus?.let { am.abandonAudioFocusRequest(it) }
            am.mode = AudioManager.MODE_NORMAL; near?.let { if (it.isHeld) it.release() }
        }
    }

    private val phones = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26 /* TYPE_BLE_HEADSET */)

    private fun route() {
        if (Build.VERSION.SDK_INT >= 31) {
            val l = am.availableCommunicationDevices; val head = l.firstOrNull { it.type in phones }
            val d = if (loud) (if (video || cam) head else null) ?: l.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } else head ?: l.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            if (d != null) am.setCommunicationDevice(d)
        } else @Suppress("DEPRECATION") {
            am.isSpeakerphoneOn = loud && !(video && am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in phones })
        }
        // Al acercarlo a la oreja se apaga la pantalla, para no tocar nada con la cara.
        near?.let { if (!loud) it.acquire(4 * 3600_000L) else if (it.isHeld) it.release() }
    }

    companion object { const val NOLINK = "No hemos podido conectar la llamada" }
}

/** Mantiene viva la llamada aunque se salga de la app, y enseña el aviso para colgar. */
class CallService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, sid: Int): Int {
        val app = application as App; val c = app.calls
        val b = app.builder("bg").setSmallIcon(R.drawable.ic_note).setColor(NAVY).setOngoing(true).setContentIntent(app.callIntent(false))
            .setContentTitle(c.name.ifEmpty { "Tether" }).setContentText(if (c.screen) "Está viendo tu pantalla" else if (c.s == Calls.S.LIVE) "Llamada en curso" else "Llamada")
            .addAction(Notification.Action.Builder(null, "Colgar", app.key("colgar")).build())
        if (c.screen) b.addAction(Notification.Action.Builder(null, "Parar de compartir", app.key("parar")).build())
        if (c.since > 0) b.setWhen(c.since).setUsesChronometer(true)
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                fun ok(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
                var t = 0
                if (ok(Manifest.permission.RECORD_AUDIO)) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                if (c.cam && ok(Manifest.permission.CAMERA)) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                if (c.screen) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                startForeground(8, b.build(), t)
            } else startForeground(8, b.build())
            if (c.busy) c.serviceUp()
        } catch (e: Exception) { Log.w(TAG, "servicio de llamada", e); if (c.screen) c.screenStopped() }
        if (!c.busy) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        /** Mientras solo suena no hace falta: aún no se usa el micro. */
        fun update(app: App) {
            if (app.calls.s == Calls.S.RINGING) return
            val i = Intent(app, CallService::class.java)
            try { if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i) } catch (e: Exception) { Log.w(TAG, "servicio de llamada", e) }
        }
        fun stop(app: App) { app.stopService(Intent(app, CallService::class.java)) }
    }
}

/** Los botones de los avisos. */
class Keys : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val calls = (c.applicationContext as App).calls
        when (i.action) { "colgar" -> calls.hang(); "rechazar" -> calls.decline(); "parar" -> calls.unshare() }
    }
}
