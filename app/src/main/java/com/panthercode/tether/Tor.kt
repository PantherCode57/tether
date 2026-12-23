package com.panthercode.tether

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.Network
import android.os.IBinder
import android.util.Base64
import android.util.Log
import net.freehaven.tor.control.RawEventListener
import net.freehaven.tor.control.TorControlCommands
import net.freehaven.tor.control.TorControlConnection
import org.json.JSONObject
import org.torproject.jni.TorService
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object Tor {
    enum class State { OFF, STARTING, READY }
    const val PORT = 7117
    @Volatile var socks = 0
    @Volatile var control: TorControlConnection? = null

    private fun door(c: Context) = java.io.File(TorService.getTorrc(c).parentFile, "data/ControlSocket")

    /**
     * Habla con Tor por su puerta de control sin pasar por la librería, que a veces llama un
     * instante antes de que Tor escuche ("Connection refused") y ya no lo vuelve a intentar.
     */
    fun knock(c: Context): TorControlConnection? {
        if (!door(c).exists()) return null
        val s = LocalSocket()
        return try {
            s.connect(LocalSocketAddress(door(c).path, LocalSocketAddress.Namespace.FILESYSTEM))
            TorControlConnection(s.inputStream, s.outputStream).apply { launchThread(true); authenticate(ByteArray(0)) }
        } catch (e: IOException) { runCatching { s.close() }; null }
    }
    fun socksOf(c: TorControlConnection) = c.getInfo("net/listeners/socks").trim().trim('"').substringBefore('"').substringAfterLast(':').toInt()

    /** Manda una trama a una dirección .onion y espera la respuesta. */
    fun send(onion: String, j: JSONObject): JSONObject = open(onion, 45_000).use { it.ask(j) }

    fun open(onion: String, wait: Int = 180_000): Pipe {
        if (socks <= 0) throw IOException("Tor aún no está")
        val s = Socket()
        try {
            s.soTimeout = 90_000
            s.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), socks), 5_000)
            val o = DataOutputStream(s.getOutputStream().buffered()); val i = DataInputStream(s.getInputStream().buffered())
            o.write(byteArrayOf(5, 1, 0)); o.flush()
            if (i.readUnsignedByte() != 5 || i.readUnsignedByte() != 0) throw IOException("SOCKS")
            val host = "$onion.onion".toByteArray()
            o.write(byteArrayOf(5, 1, 0, 3, host.size.toByte())); o.write(host); o.writeShort(PORT); o.flush()
            i.readUnsignedByte(); val err = i.readUnsignedByte(); i.readUnsignedByte()
            if (err != 0) throw IOException("no se llega a la dirección ($err)")
            val skip = when (i.readUnsignedByte()) { 1 -> 4; 4 -> 16; 3 -> i.readUnsignedByte(); else -> throw IOException("SOCKS") } + 2
            i.readFully(ByteArray(skip))
            s.soTimeout = wait
            return object : Pipe { override val input = i; override val output = o; override fun close() = s.close() }
        } catch (e: IOException) { runCatching { s.close() }; throw e }
    }

    /** Atiende las visitas que Tor nos pasa. Solo escucha dentro del propio móvil. */
    class Server(private val handle: (DataInputStream, DataOutputStream) -> Unit) {
        private val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port get() = ss.localPort
        private val pool = ThreadPoolExecutor(0, 12, 20, TimeUnit.SECONDS, SynchronousQueue()) { r, _ -> closeOf(r) }
        private class Job(val s: Socket, val f: (Socket) -> Unit) : Runnable { override fun run() = f(s) }
        private fun closeOf(r: Runnable) { runCatching { (r as Job).s.close() } }
        init {
            thread(name = "visitas", isDaemon = true) {
                while (!ss.isClosed) try { pool.execute(Job(ss.accept(), ::talk)) } catch (e: IOException) { }
            }
        }
        private fun talk(s: Socket) {
            try {
                s.use {
                    it.soTimeout = 60_000
                    handle(DataInputStream(it.getInputStream().buffered()), DataOutputStream(it.getOutputStream().buffered()))
                }
            } catch (e: IOException) { }
        }
        fun stop() { runCatching { ss.close() }; pool.shutdown() }
    }
}

/** Mantiene Tor encendido, con el aviso fijo que pide Android. */
class Link : Service() {
    private val app get() = application as App
    private var server: Tor.Server? = null
    @Volatile private var alive = true
    @Volatile private var tor: TorService? = null
    @Volatile private var own: TorControlConnection? = null

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName, b: IBinder) {
            val t = (b as TorService.LocalBinder).service; tor = t
            thread(name = "arranque") { try { up(t) } catch (e: Exception) { Log.e(TAG, "Tor no arranca", e); if (alive) again() } }
        }
        override fun onServiceDisconnected(n: ComponentName) { tor = null; Tor.socks = 0; app.tor = Tor.State.OFF }
    }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) { app.kick(null) }
    }

    /** Si algo ha ido mal al arrancar, se apaga Tor y se empieza de nuevo al poco. */
    private fun again() {
        app.tor = Tor.State.OFF; server?.stop(); server = null; Tor.socks = 0
        runCatching { (Tor.control ?: Tor.knock(this))?.signal("SHUTDOWN") }; Tor.control = null
        app.ui.post {
            runCatching { unbindService(conn) }
            app.ui.postDelayed({ if (alive) { app.tor = Tor.State.STARTING; bindService(Intent(this, TorService::class.java), conn, Context.BIND_AUTO_CREATE) } }, 6000)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(7, app.builder("bg").setSmallIcon(R.drawable.ic_note).setColor(NAVY)
            .setContentTitle("Tether está conectado").setContentText("Así te llegan los mensajes").setOngoing(true)
            .setContentIntent(app.openIntent(null)).build())
        app.tor = Tor.State.STARTING
        // Menos gasto de datos y batería, y menos escrituras en la memoria del móvil.
        TorService.getTorrc(this).writeText("ClientOnly 1\nAvoidDiskWrites 1\nReducedConnectionPadding 1\nDormantCanceledByStartup 1\n")
        bindService(Intent(this, TorService::class.java), conn, Context.BIND_AUTO_CREATE)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
        Wake.plan(this)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    private fun up(t: TorService) {
        val end = System.currentTimeMillis() + 90_000
        val mine = System.currentTimeMillis() + 4_000
        var c: TorControlConnection? = null; var port = 0
        while (alive && c == null) {
            if (t.torControlConnection != null && t.socksPort > 0) { c = t.torControlConnection; port = t.socksPort }
            else if (System.currentTimeMillis() > end) throw IOException("Tor no responde")
            else {
                Thread.sleep(150)
                if (System.currentTimeMillis() > mine) { c = Tor.knock(this); if (c != null) { port = Tor.socksOf(c); own = c; Log.i(TAG, "tor: por la puerta propia") } else Thread.sleep(500) }
            }
        }
        if (!alive || c == null) return
        val srv = Tor.Server { i, o -> app.awake(20_000); app.node.serve(i, o) }
        server = srv
        Tor.socks = port

        val published = java.util.concurrent.CountDownLatch(1)
        c.addRawEventListener(RawEventListener { k, d -> if (k == "HS_DESC" && d != null && d.startsWith("UPLOADED")) published.countDown() })
        c.setEvents(listOf(TorControlCommands.EVENT_STATUS_CLIENT, "HS_DESC"))
        Tor.control = c
        val key = Seed.onionKey(app.db.get("seed")!!.unhex())
        val r = c.addOnion("ED25519-V3:" + Base64.encodeToString(key, Base64.NO_WRAP), mapOf(Tor.PORT to "127.0.0.1:${srv.port}"))
        app.db.set("onion", r.getValue(TorControlCommands.HS_ADDRESS)); app.changed()

        while (alive && !published.await(2, TimeUnit.SECONDS)) { }
        if (alive) app.tor = Tor.State.READY
    }

    override fun onDestroy() {
        alive = false
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network) }
        // Si la librería no llegó a conectar, tampoco sabría apagarlo.
        own?.let { c -> thread { runCatching { c.signal("SHUTDOWN") } } }
        server?.stop(); Tor.socks = 0; Tor.control = null
        runCatching { unbindService(conn) }
        app.tor = Tor.State.OFF
        super.onDestroy()
    }
}
