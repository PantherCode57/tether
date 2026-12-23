package com.panthercode.tether

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.*
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

const val TAG = "tether"

class App : Application() {
    lateinit var db: Db
    lateinit var node: Node
    val seed by lazy { Seed(resources.openRawResource(R.raw.palabras).bufferedReader().readLines().filter { it.isNotBlank() }) }
    val ui = Handler(Looper.getMainLooper())
    /** Todo lo que toca la base de datos desde las pantallas va aquí, para no parar el dibujado. */
    val io = Executors.newSingleThreadExecutor()
    private val net = Executors.newFixedThreadPool(4)
    private val post = Executors.newFixedThreadPool(2)       // envío de fotos y archivos
    val look = Executors.newFixedThreadPool(2)              // abrir miniaturas
    val disk = Executors.newSingleThreadExecutor()          // copiar y reducir
    private val clock = Executors.newSingleThreadScheduledExecutor()

    @Volatile var tor: Tor.State = Tor.State.OFF
        set(v) { if (field != v) { field = v; Log.i(TAG, "tor: $v"); changed(); if (v == Tor.State.READY) kick(null) } }

    /** Pantalla abierta: se entera de los cambios. */
    var screen: ((String?) -> Unit)? = null
    /** Conversación a la vista: de esa no hace falta avisar. */
    @Volatile var openChat: String? = null

    /** id del mensaje -> tanto por ciento que va. */
    val going = ConcurrentHashMap<String, Int>()
    /** contacto -> lo que nos está llegando, en palabras. */
    val coming = ConcurrentHashMap<String, String>()
    val stop: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var drawn = 0L
    private fun redraw(onion: String) { val t = SystemClock.elapsedRealtime(); if (t - drawn > 600) { drawn = t; changed(onion) } }

    private val wake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tether:red").apply { setReferenceCounted(false) } }
    fun awake(ms: Long) = wake.acquire(ms)

    val files by lazy { File(filesDir, "archivos").apply { mkdirs() } }
    val pics by lazy { Pics(this) }

    val weak by lazy { getSystemService(ActivityManager::class.java).isLowRamDevice }
    val calls by lazy { Calls(this) }
    /** La app está a la vista. */
    @Volatile var front: Main? = null

    val seen = ConcurrentHashMap<String, Long>()
    val missed = ConcurrentHashMap<String, Long>()

    override fun onCreate() {
        super.onCreate()
        db = Db(this)
        node = Node(db, { db.get("onion") ?: "" }, { to, j -> Tor.send(to, j) }, object : Node.Events {
            override fun changed(onion: String?) = this@App.changed(onion)
            override fun message(c: Contact, m: Msg) { if (openChat != c.onion && !c.muted && on("avisos")) note(c.onion, c.name, m.body, c.onion) }
            override fun request(r: Request) { if (on("avisos")) note("r" + r.onion, "${r.name} quiere hablar contigo", "Toca para aceptar o rechazar", null) }
            override fun friend(c: Contact) { if (openChat != c.onion && on("avisos")) note(c.onion, c.name, "Ya podéis escribiros", c.onion) }
            override fun seen(onion: String) {
                this@App.seen[onion] = System.currentTimeMillis(); missed.remove(onion)
                kick(onion)   // si está ahí, es buen momento para mandarle lo pendiente
            }
            override fun face(onion: String, jpeg: ByteArray?) = pics.setFace(onion, jpeg)
            override fun myFace() = pics.faceFile(ME).takeIf { it.exists() }?.readBytes()
            override fun call(c: Contact, op: String, id: String, video: Boolean, sdp: String) = calls.arrived(c, op, id, video, sdp)
            override fun arriving(onion: String, id: String, name: String, done: Long, size: Long) {
                if (done < 0) { coming.remove(onion); return }
                awake(60_000); coming[onion] = "Recibiendo $name… ${done * 100 / size} %"; redraw(onion)
            }
        }, { Tor.open(it) }, files)
        disk.execute { files.listFiles()?.forEach { if (it.name.startsWith("llega-") && it.lastModified() < System.currentTimeMillis() - 3 * 86_400_000L) it.delete() } }
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).run {
            createNotificationChannel(NotificationChannel("msg", "Mensajes", NotificationManager.IMPORTANCE_HIGH))
            createNotificationChannel(NotificationChannel("tel", "Llamadas", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
                enableVibration(true); vibrationPattern = longArrayOf(0, 900, 900); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
            createNotificationChannel(NotificationChannel("bg", "Conexión", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        }
        clock.scheduleWithFixedDelay({ runCatching { tick() } }, 5, 10, TimeUnit.SECONDS)
    }

    val ready get() = db.get("seed") != null && db.get("name") != null
    fun on(k: String) = db.get(k) != "0"          // los ajustes vienen encendidos
    fun turn(k: String, v: Boolean) = db.set(k, if (v) "1" else "0")

    fun changed(onion: String? = null) { ui.post { screen?.invoke(onion) } }

    fun startLink() {
        if (!ready) return
        try {
            val i = Intent(this, Link::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Exception) { Log.w(TAG, "no se pudo arrancar en segundo plano", e) }
    }

    // --- Entrega con reintentos -------------------------------------------------------------

    private class Try(val fails: Int, val at: Long)
    private val tries = ConcurrentHashMap<String, Try>()
    private val busy = ConcurrentHashMap.newKeySet<String>()
    private val waits = longArrayOf(5, 15, 30, 60, 120, 300, 600)

    /** Intenta ya la entrega (a uno, o a todos), sin esperar al siguiente turno. */
    fun kick(onion: String?) {
        if (onion == null) tries.clear() else { tries.remove(onion); tries.remove("$onion#") }
        clock.execute { runCatching { tick() } }
    }

    private fun tick() {
        if (tor != Tor.State.READY) return
        val now = SystemClock.elapsedRealtime()
        for (c in db.contacts()) {
            sendFiles(c, now)
            if (!node.hasWork(c) || (tries[c.onion]?.at ?: 0) > now || !busy.add(c.onion)) continue
            net.execute {
                try { node.deliver(c.onion); tries.remove(c.onion) }
                catch (e: Exception) {
                    val n = (tries[c.onion]?.fails ?: 0)
                    tries[c.onion] = Try(n + 1, SystemClock.elapsedRealtime() + waits[minOf(n, waits.size - 1)] * 1000)
                    missed[c.onion] = System.currentTimeMillis(); changed(c.onion)
                } finally { busy.remove(c.onion) }
            }
        }
    }

    private fun sendFiles(c: Contact, now: Long) {
        val lane = c.onion + "#"
        if (!node.hasFiles(c) || (tries[lane]?.at ?: 0) > now || !busy.add(lane)) return
        post.execute {
            try {
                node.deliverFiles(c.onion) { m, n ->
                    if (stop.remove(m.id)) throw java.io.IOException("cancelado")
                    awake(60_000); going[m.id] = (n * 100 / m.size).toInt(); redraw(c.onion)
                    if (n == m.size) changed(c.onion)
                }
                tries.remove(lane)
            } catch (e: Exception) {
                Log.i(TAG, "archivo: ${e.message}")
                val n = tries[lane]?.fails ?: 0
                tries[lane] = Try(n + 1, SystemClock.elapsedRealtime() + waits[minOf(n, waits.size - 1)] * 1000)
            } finally { going.clear2(c.onion); busy.remove(lane); changed(c.onion) }
        }
    }
    private fun ConcurrentHashMap<String, Int>.clear2(onion: String) { db.messages(onion).forEach { remove(it.id) } }

    fun sendFile(onion: String, kind: Int, name: String, f: File) {
        node.writeFile(onion, kind, name, f, f.inputStream().use(::hashOf)); kick(onion)
    }

    fun ping(onion: String) = net.execute {
        if (tor != Tor.State.READY) return@execute
        try { if (node.ping(onion)) { seen[onion] = System.currentTimeMillis(); missed.remove(onion) } else missed[onion] = System.currentTimeMillis() }
        catch (e: Exception) { missed[onion] = System.currentTimeMillis() }
        changed(onion)
    }

    fun presence(onion: String): String {
        val now = System.currentTimeMillis(); val s = seen[onion] ?: 0; val m = missed[onion] ?: 0
        return when {
            tor != Tor.State.READY -> "Conectando…"
            s > m && now - s < 90_000 -> "En línea"
            m > s -> "Sin conexión ahora"
            else -> "Buscando…"
        }
    }

    // --- Avisos -----------------------------------------------------------------------------

    fun builder(ch: String): Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, ch) else @Suppress("DEPRECATION") Notification.Builder(this)

    fun openIntent(chat: String?): PendingIntent = PendingIntent.getActivity(this, chat.hashCode(),
        Intent(this, Main::class.java).setAction("abrir").putExtra("chat", chat).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun note(id: String, title: String, text: String, chat: String?) {
        val b = builder("msg").setSmallIcon(R.drawable.ic_note).setColor(NAVY).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(openIntent(chat))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
        @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT < 26) b.setDefaults(Notification.DEFAULT_ALL).setPriority(Notification.PRIORITY_HIGH)
        getSystemService(NotificationManager::class.java).notify(id, 1, b.build())
    }

    fun missedCall(c: Contact, what: String) { if (on("avisos")) note(c.onion, c.name, what, c.onion) }

    fun key(action: String): PendingIntent = PendingIntent.getBroadcast(this, 0, Intent(this, Keys::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
    fun callIntent(answer: Boolean): PendingIntent = PendingIntent.getActivity(this, if (answer) 21 else 20,
        Intent(this, Main::class.java).setAction(if (answer) "contestar" else "llamada").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Suena como un teléfono, y con la pantalla apagada abre la llamada encima del bloqueo. */
    fun ringing(c: Contact, video: Boolean) {
        val m = front
        if (m != null) {   // con la app delante basta el tono: el aviso taparía la llamada
            tune = try { RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build(); if (Build.VERSION.SDK_INT >= 28) isLooping = true; play()
            } } catch (e: Exception) { null }
            m.ring(); return
        }
        val b = builder("tel").setSmallIcon(R.drawable.ic_note).setColor(NAVY).setOngoing(true).setCategory(Notification.CATEGORY_CALL).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentTitle(c.name).setContentText(if (video) "Videollamada entrante" else "Llamada entrante").setContentIntent(callIntent(false)).setFullScreenIntent(callIntent(false), true)
        if (Build.VERSION.SDK_INT >= 31) b.setStyle(Notification.CallStyle.forIncomingCall(Person.Builder().setName(c.name).setImportant(true).build(), key("rechazar"), callIntent(true)))
        else { b.addAction(Notification.Action.Builder(null, "Rechazar", key("rechazar")).build()); b.addAction(Notification.Action.Builder(null, "Contestar", callIntent(true)).build()) }
        @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_MAX).setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)).setVibrate(longArrayOf(0, 900, 900))
        try { getSystemService(NotificationManager::class.java).notify("tel", 9, b.build().apply { flags = flags or Notification.FLAG_INSISTENT }) } catch (e: Exception) { Log.w(TAG, "aviso de llamada", e) }
    }
    private var tune: android.media.Ringtone? = null
    fun unring() { try { tune?.stop() } catch (e: Exception) { }; tune = null; getSystemService(NotificationManager::class.java).cancel("tel", 9) }

    fun unnote(id: String) = getSystemService(NotificationManager::class.java).cancel(id, 1)
}

/** Al encender el móvil, y cada cuarto de hora aunque esté dormido. */
class Wake : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val a = c.applicationContext as App
        if (!a.on("fondo")) return
        a.startLink(); a.kick(null); plan(c)
    }
    companion object {
        fun plan(c: Context) {
            val p = PendingIntent.getBroadcast(c, 1, Intent(c, Wake::class.java).setAction("tic"), PendingIntent.FLAG_IMMUTABLE)
            c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 15 * 60_000, p)
        }
    }
}
